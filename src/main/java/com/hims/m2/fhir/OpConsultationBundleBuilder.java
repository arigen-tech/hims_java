package com.hims.m2.fhir;

import ca.uhn.fhir.context.FhirContext;
import com.hims.entity.*;
import com.hims.m2.util.ClinicalReportPdfGenerator;      // CHANGED 5
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hl7.fhir.r4.model.*;
import org.hl7.fhir.r4.model.Patient;
import org.slf4j.Logger;                                 // CHANGED 5
import org.slf4j.LoggerFactory;                          // CHANGED 5
import org.springframework.beans.factory.annotation.Autowired;   // CHANGED 5
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class OpConsultationBundleBuilder {

    private static final FhirContext FHIR = FhirContext.forR4();

    private static final String PROFILE =
            "https://nrces.in/ndhm/fhir/r4/StructureDefinition/";

    private static final String OBSERVATION_PROFILE =
            PROFILE + "Observation|6.5.0";

    private static final String SNOMED =
            "http://snomed.info/sct";

    private static final String LOINC =
            "http://loinc.org";

    private static final String ICD10 =
            "http://hl7.org/fhir/sid/icd-10";

    /**
     * One ICD item starts with a code like:
     * R85.1 - Abnormal level of hormones,A90 - Dengue fever
     *
     * Split only before a new ICD code.
     */
    private static final String ICD_SPLIT =
            ",\\s*(?=[A-Z]\\d{2}(?:\\.\\w+)?\\s+-\\s)";

    private static final Logger log =
            LoggerFactory.getLogger(OpConsultationBundleBuilder.class);   // CHANGED 5

    @Value("${abdm.m2.hip-id:}")
    private String hipId;

    @PersistenceContext
    private EntityManager em;

    /** Generates the OPD case sheet PDF of a visit; attached to the bundle as a DocumentReference. */
    @Autowired
    private ClinicalReportPdfGenerator pdfGenerator;                      // CHANGED 5


    // =========================================================
    // PUBLIC METHOD
    // =========================================================

    /**
     * @param opdPatientDetailsId opd_patient_details.opd_patient_details_id - the consultation to build the bundle for
     */
    @Transactional(readOnly = true)
    public String buildJson(Long opdPatientDetailsId) {

        OpdPatientDetail o = em.createQuery(
                        "select o from OpdPatientDetail o " +
                                "join fetch o.visit " +
                                "left join fetch o.patient p " +
                                "left join fetch p.patientGender " +
                                "left join fetch o.hospital " +
                                "left join fetch o.doctor d " +
                                "left join fetch d.employee " +
                                "where o.opdPatientDetailsId = :id",
                        OpdPatientDetail.class
                )
                .setParameter("id", opdPatientDetailsId)
                .getResultStream()
                .findFirst()
                .orElseThrow(() ->
                        new IllegalStateException(
                                "OPD consultation " + opdPatientDetailsId + " not found"
                        )
                );

        Visit v = o.getVisit();                                   // mandatory on opd_patient_details

        com.hims.entity.Patient pat = o.getPatient() != null ? o.getPatient() : v.getPatient();
        MasHospital hospital = o.getHospital() != null ? o.getHospital() : v.getHospital();
        User doctor = o.getDoctor() != null ? o.getDoctor() : v.getDoctor();

        // Medicines: prescriptions saved against the same visit.
        List<PatientPrescriptionDt> meds = em.createQuery(
                        "select d from PatientPrescriptionDt d " +
                                "join fetch d.storeItem " +
                                "where d.prescriptionHdId in " +
                                "(select h.prescriptionHdId " +
                                "from PatientPrescriptionHd h " +
                                "where h.visit.id = :id)",
                        PatientPrescriptionDt.class
                )
                .setParameter("id", v.getId())
                .getResultList();

        // Lab billing = 'N': the lab order is already in dg_orderhd under the same visit,
        // so its order number is attached to the lab ServiceRequests. With lab billing = 'Y'
        // there is no order yet and the investigations come only from lab_advised.
        String labOrderNo = null;
        if (isYes(o.getLabFlag())) {
            labOrderNo = em.createQuery(
                            "select x.orderNo from DgOrderHd x " +
                                    "where x.visitId.id = :id and x.orderNo is not null " +
                                    "order by x.id desc",
                            String.class
                    )
                    .setParameter("id", v.getId())
                    .setMaxResults(1)
                    .getResultStream()
                    .findFirst()
                    .orElse(null);
        }

        Bundle bundle = build(o, v, pat, hospital, doctor, meds, labOrderNo);

        return FHIR.newJsonParser()
                .setPrettyPrint(false)
                .encodeResourceToString(bundle);
    }


    // =========================================================
    // BUILD DOCUMENT BUNDLE
    // =========================================================

    private Bundle build(
            OpdPatientDetail o,
            Visit v,
            com.hims.entity.Patient pat,
            MasHospital hospital,
            User doctor,
            List<PatientPrescriptionDt> meds,
            String labOrderNo
    ) {

        Bundle bundle = new Bundle();

        bundle.setId(UUID.randomUUID().toString());

        bundle.getMeta().addProfile(
                PROFILE + "DocumentBundle"
        );

        bundle.getMeta().setVersionId("1");
        bundle.getMeta().setLastUpdated(new Date());

        bundle.setType(Bundle.BundleType.DOCUMENT);
        bundle.setTimestamp(new Date());

        bundle.getIdentifier()
                .setSystem("https://hims.local/bundle")
                .setValue("OPC-" + o.getOpdPatientDetailsId());

        // Composition must be the first entry.
        Composition comp = new Composition();
        add(bundle, comp);

        // ---- Patient ----
        Reference patientRef =
                add(bundle, patient(pat));

        // ---- Organization ----
        Reference orgRef =
                add(bundle, organization(hospital));

        // ---- Practitioner ----
        Reference docRef = doctor == null
                ? null
                : add(bundle, practitioner(doctor));

        // ---- Encounter ----
        Reference encRef =
                add(bundle, encounter(v, o, patientRef));

        Date when = toDate(o.getOpdDate() != null
                ? o.getOpdDate()
                : v.getVisitDate());


        // =====================================================
        // VITALS
        // =====================================================

        List<Reference> vitals = new ArrayList<>();

        if (o != null) {

            BigDecimal sys = num(o.getBpSystolic());
            BigDecimal dia = num(o.getBpDiastolic());

            // Blood pressure
            if (sys != null && dia != null) {

                Observation bp = obs(
                        patientRef,
                        docRef,
                        when,
                        "85354-9",
                        "Blood pressure panel with all children optional",
                        null,
                        null
                );

                bp.addComponent(
                        comp(
                                "8480-6",
                                "Systolic blood pressure",
                                sys,
                                "mm[Hg]"
                        )
                );

                bp.addComponent(
                        comp(
                                "8462-4",
                                "Diastolic blood pressure",
                                dia,
                                "mm[Hg]"
                        )
                );

                vitals.add(add(bundle, bp));
            }

            // Heart rate
            addVital(
                    bundle,
                    vitals,
                    patientRef,
                    docRef,
                    when,
                    "8867-4",
                    "Heart rate",
                    o.getPulse(),
                    "/min"
            );

            // Body temperature
            addVital(
                    bundle,
                    vitals,
                    patientRef,
                    docRef,
                    when,
                    "8310-5",
                    "Body temperature",
                    o.getTemperature(),
                    "[degF]"
            );

            // Oxygen saturation
            addOxygenVital(
                    bundle,
                    vitals,
                    patientRef,
                    docRef,
                    when,
                    o.getSpo2()
            );

            // Respiratory rate
            addVital(
                    bundle,
                    vitals,
                    patientRef,
                    docRef,
                    when,
                    "9279-1",
                    "Respiratory rate",
                    o.getRr(),
                    "/min"
            );

            // Body height
            addVital(
                    bundle,
                    vitals,
                    patientRef,
                    docRef,
                    when,
                    "8302-2",
                    "Body height",
                    o.getHeight(),
                    "cm"
            );

            // Body weight
            addVital(
                    bundle,
                    vitals,
                    patientRef,
                    docRef,
                    when,
                    "29463-7",
                    "Body weight",
                    o.getWeight(),
                    "kg"
            );

            // BMI
            addVital(
                    bundle,
                    vitals,
                    patientRef,
                    docRef,
                    when,
                    "39156-5",
                    "Body mass index (BMI) [Ratio]",
                    o.getBmi(),
                    "kg/m2"
            );
        }


        // =====================================================
        // DIAGNOSES
        // =====================================================

        List<Reference> diag = new ArrayList<>();

        if (o != null && notBlank(o.getIcdDiag())) {

            for (String item : o.getIcdDiag().split(ICD_SPLIT)) {

                if (!notBlank(item)) {
                    continue;
                }

                Condition condition = new Condition();

                condition.setClinicalStatus(
                        new CodeableConcept().addCoding(
                                new Coding(
                                        "http://terminology.hl7.org/CodeSystem/condition-clinical",
                                        "active",
                                        "Active"
                                )
                        )
                );

                condition.setSubject(patientRef);
                condition.setEncounter(encRef);
                condition.setRecordedDate(when);

                String[] parts = item.trim().split(
                        "\\s+-\\s+",
                        2
                );

                // Keep diagnosis as text to avoid incorrect ICD display
                // or unsupported code validation errors.
                CodeableConcept cc =
                        new CodeableConcept().setText(item.trim());

                condition.setCode(cc);

                diag.add(add(bundle, condition));
            }
        }


        // =====================================================
        // MEDICATION REQUESTS
        // =====================================================

        List<Reference> medRefs = new ArrayList<>();

        for (PatientPrescriptionDt d : meds) {

            MedicationRequest mr = new MedicationRequest();

            mr.setStatus(
                    MedicationRequest.MedicationRequestStatus.ACTIVE
            );

            mr.setIntent(
                    MedicationRequest.MedicationRequestIntent.ORDER
            );

            mr.setSubject(patientRef);
            mr.setEncounter(encRef);
            mr.setAuthoredOn(when);

            if (docRef != null) {
                mr.setRequester(docRef);
            }

            diag.forEach(mr::addReasonReference);

            mr.setMedication(
                    new CodeableConcept()
                            .setText(d.getStoreItem().getNomenclature())
            );

            String unit = d.getStoreItem().getDosageUnit();

            String amount = d.getDosage() == null
                    ? null
                    : d.getDosage()
                    + (notBlank(unit) ? " " + unit : "");

            String dose = Stream.of(
                            amount,
                            d.getFrequency(),
                            d.getDays() == null
                                    ? null
                                    : "for " + d.getDays() + " days",
                            d.getRoute(),
                            d.getInstruction()
                    )
                    .filter(this::notBlank)
                    .collect(Collectors.joining(", "));

            if (notBlank(dose)) {
                mr.addDosageInstruction(
                        new Dosage().setText(dose)
                );
            }

            medRefs.add(add(bundle, mr));
        }


        // =====================================================
        // INVESTIGATIONS
        // =====================================================

        List<Reference> orders = new ArrayList<>();

        // lab_flag / radio_flag = 'Y': the investigations are stored comma separated in
        // lab_advised / radio_advised. With 'N' (or no flag) the visit had no such tests.
        if (isYes(o.getLabFlag())) {

            addOrders(
                    bundle,
                    orders,
                    o.getLabAdvised(),
                    "108252007",
                    "Laboratory procedure",
                    labOrderNo,
                    patientRef,
                    encRef,
                    docRef,
                    when
            );
        }

        if (isYes(o.getRadioFlag())) {

            addOrders(
                    bundle,
                    orders,
                    o.getRadioAdvised(),
                    "363679005",
                    "Imaging",
                    null,
                    patientRef,
                    encRef,
                    docRef,
                    when
            );
        }


        // =====================================================
        // COMPOSITION
        // =====================================================

        comp.getMeta().addProfile(
                PROFILE + "OPConsultRecord"
        );

        comp.setStatus(
                Composition.CompositionStatus.FINAL
        );

        comp.setType(
                new CodeableConcept()
                        .addCoding(
                                new Coding(
                                        SNOMED,
                                        "371530004",
                                        "Clinical consultation report"
                                )
                        )
                        .setText("OP Consultation")
        );

        comp.setTitle("Consultation Report");
        comp.setDate(when);
        comp.setSubject(patientRef);
        comp.setEncounter(encRef);

        comp.addAuthor(
                docRef != null ? docRef : orgRef
        );

        comp.setCustodian(orgRef);


        // =====================================================
        // COMPOSITION SECTIONS
        // =====================================================

        if (o != null) {

            // Chief complaints -> one Condition per complaint
            String complaints = Stream.of(
                            o.getPresentComplaints(),
                            o.getPatientSignsSymptoms()
                    )
                    .filter(this::notBlank)
                    .collect(Collectors.joining("\n"));

            if (notBlank(complaints)) {

                List<Reference> complaintRefs = new ArrayList<>();
                for (String item : splitItems(complaints)) {
                    complaintRefs.add(add(bundle, textCondition(item, patientRef, encRef, when)));
                }

                section(
                        comp,
                        "422843007",
                        "Chief complaint section",
                        "Chief complaints",
                        complaints,
                        complaintRefs
                );
            }


            // Allergies -> one AllergyIntolerance per item
            if (notBlank(o.getAllergyHistory())) {

                List<Reference> allergyRefs = new ArrayList<>();
                for (String item : splitItems(o.getAllergyHistory())) {
                    allergyRefs.add(add(bundle, allergy(item, patientRef, encRef, when)));
                }

                section(
                        comp,
                        "722446000",
                        "Allergy record",
                        "Allergies",
                        o.getAllergyHistory(),
                        allergyRefs
                );
            }


            // Past medical history -> one Condition per item
            if (notBlank(o.getPastMedicalHistory())) {

                List<Reference> historyRefs = new ArrayList<>();
                for (String item : splitItems(o.getPastMedicalHistory())) {
                    historyRefs.add(add(bundle, textCondition(item, patientRef, encRef, when)));
                }

                section(
                        comp,
                        "371529009",
                        "History and physical report",
                        "Medical history",
                        o.getPastMedicalHistory(),
                        historyRefs
                );
            }


            // Present history of illness -> one Condition per item (opd_patient_details.present_history)
            if (notBlank(o.getPresentHistory())) {

                List<Reference> presentRefs = new ArrayList<>();
                for (String item : splitItems(o.getPresentHistory())) {
                    presentRefs.add(add(bundle, textCondition(item, patientRef, encRef, when)));
                }

                // SNOMED has no current concept for this section, so the standard LOINC section code is used
                section(
                        comp,
                        LOINC,
                        "10164-2",
                        "History of Present illness Narrative",
                        "Present history of illness",
                        o.getPresentHistory(),
                        presentRefs
                );
            }


            // Clinical notes -> Observation with the note as text
            if (notBlank(o.getClinicalExamination())) {

                List<Reference> noteRefs = List.of(
                        add(bundle, noteObservation(
                                "Clinical notes",
                                o.getClinicalExamination(),
                                patientRef,
                                docRef,
                                when
                        ))
                );

                section(
                        comp,
                        "404684003",
                        "Clinical finding",
                        "Clinical notes",
                        o.getClinicalExamination(),
                        noteRefs
                );
            }
        }


        // Physical examination
        if (!vitals.isEmpty()) {

            section(
                    comp,
                    "425044008",
                    "Physical exam section",
                    "Physical examination",
                    null,
                    vitals
            );
        }


        // Diagnosis
        if (!diag.isEmpty()) {

            section(
                    comp,
                    "439401001",
                    "Diagnosis",
                    "Diagnosis",
                    null,
                    diag
            );
        }


        // Investigation advice
        if (!orders.isEmpty()) {

            section(
                    comp,
                    "721963009",
                    "Order document",
                    "Investigation advice",
                    null,
                    orders
            );
        }


        // Medications
        if (!medRefs.isEmpty()) {

            section(
                    comp,
                    "721912009",
                    "Medication summary document",
                    "Medications",
                    null,
                    medRefs
            );
        }


        // Final medical advice -> Observation with the advice as text
        if (o != null && notBlank(o.getFinalMedicalAdvice())) {

            List<Reference> adviceRefs = List.of(
                    add(bundle, noteObservation(
                            "Advice",
                            o.getFinalMedicalAdvice(),
                            patientRef,
                            docRef,
                            when
                    ))
            );

            section(
                    comp,
                    "182836005",
                    "Review of medication",
                    "Advice",
                    o.getFinalMedicalAdvice(),
                    adviceRefs
            );
        }


        // Follow-up -> Appointment
        if (o != null &&
                (o.getFollowUpDays() != null ||
                        o.getFollowUpDate() != null)) {

            String fu = "Follow up"
                    + (o.getFollowUpDays() == null
                    ? ""
                    : " in " + o.getFollowUpDays() + " days")
                    + (o.getFollowUpDate() == null
                    ? ""
                    : " on " + LocalDate.ofInstant(
                    o.getFollowUpDate(),
                    ZoneId.systemDefault()
            ));

            // The ABDM Appointment profile requires a start date.
            // Use the stored follow-up date, otherwise visit date + follow-up days.
            Date followUpStart = null;

            if (o.getFollowUpDate() != null) {
                followUpStart = Date.from(o.getFollowUpDate());
            } else if (o.getFollowUpDays() != null) {
                try {
                    long days = Long.parseLong(String.valueOf(o.getFollowUpDays()).trim());
                    followUpStart = new Date(when.getTime() + days * 86_400_000L);
                } catch (NumberFormatException ignored) {
                    // no usable date: the section keeps its text only
                }
            }

            List<Reference> followUpRefs = followUpStart == null
                    ? List.of()
                    : List.of(add(bundle, followUpAppointment(fu, followUpStart, patientRef)));

            section(
                    comp,
                    "390906007",
                    "Follow-up encounter",
                    "Follow up",
                    fu,
                    followUpRefs
            );
        }


        // =====================================================
        // OPD CASE SHEET PDF                                   // CHANGED 5
        // =====================================================

        // The OPD case sheet of this visit, generated with the visit id. If it cannot be generated,
        // the bundle is still sent without it.
        byte[] caseSheetPdf = null;                              // CHANGED 5
        try {                                                    // CHANGED 5
            byte[] pdf = pdfGenerator.opdSlipPdf(Long.valueOf(String.valueOf(v.getId())));   // CHANGED 5
            if (pdf != null && pdf.length > 0) {                 // CHANGED 5
                caseSheetPdf = pdf;                              // CHANGED 5
            }                                                    // CHANGED 5
        } catch (Exception e) {                                  // CHANGED 5
            log.warn("OPD case sheet PDF could not be generated for visit {}; sending bundle without it",
                    v.getId(), e);                               // CHANGED 5
        }                                                        // CHANGED 5

        if (caseSheetPdf != null) {                              // CHANGED 5

            Reference caseSheetRef = add(                        // CHANGED 5
                    bundle,
                    caseSheetDocument(
                            caseSheetPdf,
                            patientRef,
                            docRef != null ? docRef : orgRef,
                            when
                    )
            );

            // IG section "DocumentReference": code 371530004, entries are DocumentReference resources
            section(                                             // CHANGED 5
                    comp,
                    "371530004",
                    "Clinical consultation report",
                    "OPD case sheet",
                    null,
                    List.of(caseSheetRef)
            );
        }


        // Default section when no section is available
        if (comp.getSection().isEmpty()) {

            section(
                    comp,
                    "422843007",
                    "Chief complaint section",
                    "Chief complaints",
                    "Not recorded",
                    List.of()
            );
        }


        // Composition narrative must be added after sections.
        setNarrative(
                comp,
                "OP Consultation Report. Patient: "
                        + pat.getPatientFn()
                        + ". Status: Final."
        );

        return bundle;
    }


    // =========================================================
    // PATIENT
    // =========================================================

    private Patient patient(com.hims.entity.Patient p) {

        Patient r = new Patient();

        r.getMeta().addProfile(
                PROFILE + "Patient"
        );

        r.addIdentifier()
                .setType(
                        new CodeableConcept().addCoding(
                                new Coding(
                                        "http://terminology.hl7.org/CodeSystem/v2-0203",
                                        "MR",
                                        "Medical record number"
                                )
                        )
                )
                .setSystem("https://hims.local/patient")
                .setValue(String.valueOf(p.getId()));

        if (notBlank(p.getPatientAbhaId())) {

            r.addIdentifier()
                    .setType(
                            new CodeableConcept()
                                    .addCoding(
                                            new Coding(
                                                    "http://terminology.hl7.org/CodeSystem/v2-0203",
                                                    "NI",
                                                    "National unique individual identifier"
                                            )
                                    )
                                    .setText("ABHA Number")
                    )
                    .setSystem(
                            "https://healthid.ndhm.gov.in"
                    )
                    .setValue(p.getPatientAbhaId());
        }

        r.addName()
                .setText(
                        Stream.of(
                                        p.getPatientFn(),
                                        p.getPatientMn(),
                                        p.getPatientLn()
                                )
                                .filter(this::notBlank)
                                .map(String::trim)
                                .collect(Collectors.joining(" "))
                );

        String g = p.getPatientGender() == null
                ? null
                : p.getPatientGender().getGenderCode();

        r.setGender(
                "M".equalsIgnoreCase(g)
                        ? Enumerations.AdministrativeGender.MALE
                        : "F".equalsIgnoreCase(g)
                        ? Enumerations.AdministrativeGender.FEMALE
                        : Enumerations.AdministrativeGender.OTHER
        );

        if (p.getPatientDob() != null) {

            r.setBirthDate(
                    Date.from(
                            p.getPatientDob()
                                    .atStartOfDay(ZoneId.systemDefault())
                                    .toInstant()
                    )
            );
        }

        if (notBlank(p.getPatientMobileNumber())) {

            r.addTelecom()
                    .setSystem(ContactPoint.ContactPointSystem.PHONE)
                    .setValue(p.getPatientMobileNumber());
        }

        setNarrative(
                r,
                "Patient: " + r.getNameFirstRep().getText()
        );

        return r;
    }


    // =========================================================
    // PRACTITIONER
    // =========================================================

    private Practitioner practitioner(User u) {

        Practitioner r = new Practitioner();

        r.getMeta().addProfile(
                PROFILE + "Practitioner"
        );

        MasEmployee e = u.getEmployee();

        String reg = e == null
                ? null
                : notBlank(e.getMedicalRegistrationNo())
                ? e.getMedicalRegistrationNo()
                : e.getRegistrationNo();

        if (notBlank(reg)) {

            r.addIdentifier()
                    .setType(
                            new CodeableConcept().addCoding(
                                    new Coding(
                                            "http://terminology.hl7.org/CodeSystem/v2-0203",
                                            "MD",
                                            "Medical License number"
                                    )
                            )
                    )
                    .setSystem("https://doctor.ndhm.gov.in")
                    .setValue(reg);
        }

        r.addName().setText(u.getFullName());

        setNarrative(
                r,
                "Practitioner: " + u.getFullName()
        );

        return r;
    }


    // =========================================================
    // ORGANIZATION
    // =========================================================

    private Organization organization(MasHospital h) {

        Organization r = new Organization();

        r.getMeta().addProfile(
                PROFILE + "Organization"
        );

        r.addIdentifier()
                .setType(
                        new CodeableConcept().addCoding(
                                new Coding(
                                        "http://terminology.hl7.org/CodeSystem/v2-0203",
                                        "PRN",
                                        "Provider number"
                                )
                        )
                )
                .setSystem("https://facility.ndhm.gov.in")
                .setValue(hipId);

        r.setName(h.getHospitalName());

        if (notBlank(h.getContactNumber())) {

            r.addTelecom()
                    .setSystem(ContactPoint.ContactPointSystem.PHONE)
                    .setValue(h.getContactNumber());
        }

        r.addAddress()
                .setText(
                        Stream.of(
                                        h.getAddress(),
                                        h.getCity(),
                                        h.getPinCode()
                                )
                                .filter(this::notBlank)
                                .collect(Collectors.joining(", "))
                );

        setNarrative(
                r,
                "Organization: " + h.getHospitalName()
        );

        return r;
    }


    // =========================================================
    // ENCOUNTER
    // =========================================================

    private Encounter encounter(
            Visit v,
            OpdPatientDetail o,
            Reference patientRef
    ) {

        Encounter r = new Encounter();

        r.getMeta().addProfile(
                PROFILE + "Encounter"
        );

        r.setStatus(
                Encounter.EncounterStatus.FINISHED
        );

        r.setClass_(
                new Coding(
                        "http://terminology.hl7.org/CodeSystem/v3-ActCode",
                        "AMB",
                        "ambulatory"
                )
        );

        r.setSubject(patientRef);

        r.getPeriod().setStart(
                toDate(
                        v.getStartTime() != null
                                ? v.getStartTime()
                                : v.getVisitDate()
                )
        );

        if (v.getEndTime() != null) {

            r.getPeriod().setEnd(
                    toDate(v.getEndTime())
            );
        }

        setNarrative(
                r,
                "Encounter: Outpatient consultation"
        );

        return r;
    }


    // =========================================================
    // ADD RESOURCE TO BUNDLE
    // =========================================================

    private Reference add(Bundle bundle, Resource resource) {

        String id = UUID.randomUUID().toString();
        resource.setId(id);

        // Add a narrative to DomainResource if it does not already have one.
        if (resource instanceof DomainResource domainResource
                && !domainResource.hasText()) {

            setNarrative(
                    domainResource,
                    getResourceNarrative(resource)
            );
        }

        bundle.addEntry()
                .setFullUrl("urn:uuid:" + id)
                .setResource(resource);

        return new Reference("urn:uuid:" + id);
    }

    private String getResourceNarrative(Resource resource) {

        if (resource instanceof Observation observation) {

            StringBuilder text = new StringBuilder("Observation");

            if (observation.hasCode()
                    && notBlank(observation.getCode().getText())) {
                text.append(": ").append(observation.getCode().getText());
            } else if (observation.hasCode()
                    && observation.getCode().hasCoding()) {
                text.append(": ")
                        .append(observation.getCode().getCodingFirstRep().getDisplay());
            }

            if (observation.hasValueQuantity()) {
                Quantity quantity = observation.getValueQuantity();

                text.append(". Value: ")
                        .append(quantity.getValue());

                if (notBlank(quantity.getUnit())) {
                    text.append(" ").append(quantity.getUnit());
                }
            }

            return text.toString();
        }

        if (resource instanceof Condition condition) {

            String description = condition.hasCode()
                    ? condition.getCode().getText()
                    : null;

            if (!notBlank(description)
                    && condition.hasCode()
                    && condition.getCode().hasCoding()) {
                description = condition.getCode()
                        .getCodingFirstRep()
                        .getDisplay();
            }

            return "Condition: "
                    + (notBlank(description)
                    ? description
                    : "Clinical condition");
        }

        if (resource instanceof MedicationRequest medicationRequest) {

            String medication = "Medication";

            Type medicationType = medicationRequest.getMedication();

            if (medicationType instanceof CodeableConcept concept) {

                if (notBlank(concept.getText())) {
                    medication = concept.getText();
                } else if (concept.hasCoding()) {
                    medication = concept.getCodingFirstRep().getDisplay();
                }
            }

            StringBuilder text = new StringBuilder(
                    "Medication request: " + medication
            );

            for (Dosage dosage : medicationRequest.getDosageInstruction()) {
                if (notBlank(dosage.getText())) {
                    text.append(". Dosage: ").append(dosage.getText());
                }
            }

            return text.toString();
        }

        if (resource instanceof ServiceRequest serviceRequest) {

            String description = serviceRequest.hasCode()
                    ? serviceRequest.getCode().getText()
                    : null;

            if (!notBlank(description)
                    && serviceRequest.hasCode()
                    && serviceRequest.getCode().hasCoding()) {
                description = serviceRequest.getCode()
                        .getCodingFirstRep()
                        .getDisplay();
            }

            return "Service request: "
                    + (notBlank(description)
                    ? description
                    : "Investigation");
        }

        return resource.fhirType() + " resource";
    }


    // =========================================================
    // COMPOSITION SECTION HELPER
    // =========================================================

    // =========================================================
    // TEXT-ONLY SECTIONS -> RESOURCES
    // =========================================================

    /**
     * "Fever,Headache" -> [Fever, Headache]. Short comma separated lists become one item per entry;
     * a long sentence (over 100 characters, or containing a full stop) is kept whole so it is not cut at its commas.
     */
    private List<String> splitItems(String text) {

        Set<String> out = new LinkedHashSet<>();

        if (!notBlank(text)) {
            return new ArrayList<>(out);
        }

        for (String line : text.split("\\r?\\n")) {

            if (!notBlank(line)) {
                continue;
            }

            String t = line.trim();

            if (t.length() <= 100 && t.indexOf('.') < 0) {
                for (String part : t.split("[,;]")) {
                    if (notBlank(part)) {
                        out.add(part.trim());
                    }
                }
            } else {
                out.add(t);
            }
        }

        return new ArrayList<>(out);
    }


    /** Chief complaint or past history item as a Condition that carries only text. */
    private Condition textCondition(
            String text,
            Reference patientRef,
            Reference encRef,
            Date when
    ) {

        Condition c = new Condition();

        c.setClinicalStatus(
                new CodeableConcept().addCoding(
                        new Coding(
                                "http://terminology.hl7.org/CodeSystem/condition-clinical",
                                "active",
                                "Active"
                        )
                )
        );

        c.setCode(new CodeableConcept().setText(text));
        c.setSubject(patientRef);
        c.setEncounter(encRef);
        c.setRecordedDate(when);

        return c;
    }


    private org.hl7.fhir.r4.model.AllergyIntolerance allergy(
            String text,
            Reference patientRef,
            Reference encRef,
            Date when
    ) {

        org.hl7.fhir.r4.model.AllergyIntolerance a = new org.hl7.fhir.r4.model.AllergyIntolerance();

        a.setClinicalStatus(
                new CodeableConcept().addCoding(
                        new Coding(
                                "http://terminology.hl7.org/CodeSystem/allergyintolerance-clinical",
                                "active",
                                "Active"
                        )
                )
        );

        a.setVerificationStatus(
                new CodeableConcept().addCoding(
                        new Coding(
                                "http://terminology.hl7.org/CodeSystem/allergyintolerance-verification",
                                "unconfirmed",
                                "Unconfirmed"
                        )
                )
        );

        a.setCode(new CodeableConcept().setText(text));
        a.setPatient(patientRef);
        a.setEncounter(encRef);
        a.setRecordedDate(when);

        return a;
    }


    /** Free-text note (clinical notes, advice) as an Observation with a string value. */
    private Observation noteObservation(
            String name,
            String text,
            Reference patientRef,
            Reference performer,
            Date when
    ) {

        Observation obs = new Observation();

        obs.setStatus(Observation.ObservationStatus.FINAL);
        obs.setCode(new CodeableConcept().setText(name));
        obs.setSubject(patientRef);

        if (performer != null) {
            obs.addPerformer(performer);
        }

        obs.setEffective(new DateTimeType(when));
        obs.setValue(new StringType(text));

        return obs;
    }


    private org.hl7.fhir.r4.model.Appointment followUpAppointment(
            String description,
            Date start,
            Reference patientRef
    ) {

        org.hl7.fhir.r4.model.Appointment a = new org.hl7.fhir.r4.model.Appointment();

        a.getMeta().addProfile(PROFILE + "Appointment");

        a.setStatus(org.hl7.fhir.r4.model.Appointment.AppointmentStatus.PROPOSED);
        a.setDescription(description);

        // The profile requires a start, and FHIR requires an end whenever a start is given.
        // No duration is recorded for a follow-up, so both are the same moment.
        a.setStart(start);
        a.setEnd(start);

        a.addParticipant()
                .setActor(patientRef)
                .setStatus(org.hl7.fhir.r4.model.Appointment.ParticipationStatus.ACCEPTED);

        return a;
    }


    /** The OPD case sheet PDF as a DocumentReference (section "Clinical consultation report"). */   // CHANGED 5
    private org.hl7.fhir.r4.model.DocumentReference caseSheetDocument(                                  // CHANGED 5
                                                                                                        byte[] pdf,
                                                                                                        Reference patientRef,
                                                                                                        Reference author,
                                                                                                        Date when
    ) {

        org.hl7.fhir.r4.model.DocumentReference d = new org.hl7.fhir.r4.model.DocumentReference();

        d.getMeta().addProfile(PROFILE + "DocumentReference");

        d.setStatus(Enumerations.DocumentReferenceStatus.CURRENT);

        d.setType(
                new CodeableConcept()
                        .addCoding(new Coding(SNOMED, "371530004", "Clinical consultation report"))
                        .setText("OPD case sheet")
        );

        d.setSubject(patientRef);
        d.setDate(when);
        d.addAuthor(author);
        d.setDescription("OPD case sheet");

        // base64 PDF inside the bundle (the profile requires the content type and the inline data)
        d.addContent().setAttachment(
                new Attachment()
                        .setContentType("application/pdf")
                        .setLanguage("en")
                        .setData(pdf)
                        .setSize(pdf.length)
                        .setTitle("OPD Case Sheet")
                        .setCreation(when)
        );

        setNarrative(d, "OPD case sheet (PDF)");

        return d;
    }


    private void section(
            Composition c,
            String code,
            String display,
            String title,
            String text,
            List<Reference> entries
    ) {

        section(c, SNOMED, code, display, title, text, entries);
    }


    private void section(
            Composition c,
            String system,
            String code,
            String display,
            String title,
            String text,
            List<Reference> entries
    ) {

        Composition.SectionComponent s =
                c.addSection();

        s.setTitle(title);

        s.setCode(
                new CodeableConcept().addCoding(
                        new Coding(
                                system,
                                code,
                                display
                        )
                )
        );

        if (notBlank(text)) {

            s.getText()
                    .setStatus(Narrative.NarrativeStatus.GENERATED)
                    .setDivAsString(
                            "<div xmlns=\"http://www.w3.org/1999/xhtml\">"
                                    + escape(text)
                                    + "</div>"
                    );
        }

        entries.forEach(s::addEntry);
    }


    // =========================================================
    // SERVICE REQUESTS
    // =========================================================

    private void addOrders(
            Bundle bundle,
            List<Reference> out,
            String csv,
            String catCode,
            String catName,
            String orderNo,
            Reference patientRef,
            Reference encRef,
            Reference docRef,
            Date when
    ) {

        if (!notBlank(csv)) {
            return;
        }

        for (String raw : csv.split(",")) {

            if (!notBlank(raw)) {
                continue;
            }

            ServiceRequest sr = new ServiceRequest();

            sr.setStatus(
                    ServiceRequest.ServiceRequestStatus.ACTIVE
            );

            sr.setIntent(
                    ServiceRequest.ServiceRequestIntent.ORDER
            );

            sr.addCategory(
                    new CodeableConcept().addCoding(
                            new Coding(
                                    SNOMED,
                                    catCode,
                                    catName
                            )
                    )
            );

            sr.setCode(
                    new CodeableConcept().setText(raw.trim())
            );

            if (notBlank(orderNo)) {
                sr.setRequisition(
                        new Identifier()
                                .setSystem("https://hims.local/lab-order")
                                .setValue(orderNo)
                );
            }

            sr.setSubject(patientRef);
            sr.setEncounter(encRef);
            sr.setAuthoredOn(when);

            if (docRef != null) {
                sr.setRequester(docRef);
            }

            out.add(add(bundle, sr));
        }
    }


    // =========================================================
    // OBSERVATION
    // =========================================================

    private Observation obs(
            Reference subject,
            Reference performer,
            Date when,
            String loinc,
            String name,
            BigDecimal val,
            String unit
    ) {

        Observation observation = new Observation();

        observation.getMeta().addProfile(
                OBSERVATION_PROFILE
        );

        observation.setStatus(
                Observation.ObservationStatus.FINAL
        );

        observation.addCategory(
                new CodeableConcept().addCoding(
                        new Coding(
                                "http://terminology.hl7.org/CodeSystem/observation-category",
                                "vital-signs",
                                "Vital Signs"
                        )
                )
        );

        observation.setCode(
                new CodeableConcept()
                        .addCoding(
                                new Coding(
                                        LOINC,
                                        loinc,
                                        name
                                )
                        )
                        .setText(name)
        );

        observation.setSubject(subject);

        // Who recorded the observation (clears the "should have a performer" warning).
        if (performer != null) {
            observation.addPerformer(performer);
        }

        observation.setEffective(
                new DateTimeType(when)
        );

        if (val != null) {

            observation.setValue(
                    new Quantity()
                            .setValue(val)
                            .setUnit(unit)
                            .setSystem("http://unitsofmeasure.org")
                            .setCode(unit)
            );
        }

        return observation;
    }


    // =========================================================
    // OXYGEN SATURATION
    // =========================================================

    private void addOxygenVital(
            Bundle bundle,
            List<Reference> out,
            Reference patientRef,
            Reference performer,
            Date when,
            String raw
    ) {

        BigDecimal value = num(raw);

        if (value == null) {
            return;
        }

        Observation observation = obs(
                patientRef,
                performer,
                when,
                "2708-6",
                "Oxygen saturation in Arterial blood",
                value,
                "%"
        );

        // Additional pulse oximetry coding.
        observation.getCode().addCoding(
                new Coding(
                        LOINC,
                        "59408-5",
                        "Oxygen saturation in Arterial blood by Pulse oximetry"
                )
        );

        out.add(add(bundle, observation));
    }


    // =========================================================
    // OBSERVATION COMPONENT
    // =========================================================

    private Observation.ObservationComponentComponent comp(
            String loinc,
            String name,
            BigDecimal v,
            String unit
    ) {

        return new Observation.ObservationComponentComponent()
                .setCode(
                        new CodeableConcept().addCoding(
                                new Coding(
                                        LOINC,
                                        loinc,
                                        name
                                )
                        )
                )
                .setValue(
                        new Quantity()
                                .setValue(v)
                                .setUnit(unit)
                                .setSystem("http://unitsofmeasure.org")
                                .setCode(unit)
                );
    }


    // =========================================================
    // GENERIC VITAL HELPER
    // =========================================================

    private void addVital(
            Bundle bundle,
            List<Reference> out,
            Reference patientRef,
            Reference performer,
            Date when,
            String loinc,
            String name,
            String raw,
            String unit
    ) {

        BigDecimal value = num(raw);

        if (value != null) {

            out.add(
                    add(
                            bundle,
                            obs(
                                    patientRef,
                                    performer,
                                    when,
                                    loinc,
                                    name,
                                    value,
                                    unit
                            )
                    )
            );
        }
    }


    // =========================================================
    // RESOURCE NARRATIVE
    // =========================================================

    private void setNarrative(
            DomainResource resource,
            String content
    ) {

        if (resource == null || !notBlank(content)) {
            return;
        }

        resource.getText()
                .setStatus(Narrative.NarrativeStatus.GENERATED)
                .setDivAsString(
                        "<div xmlns=\"http://www.w3.org/1999/xhtml\">"
                                + escape(content)
                                + "</div>"
                );
    }


    // =========================================================
    // NUMBER CONVERSION
    // =========================================================

    /**
     * Vitals are stored as Strings such as:
     * "98.6 F", "72", "98 %".
     */
    private BigDecimal num(String s) {

        if (s == null) {
            return null;
        }

        String t = s.replaceAll("[^0-9.]", "");

        if (t.isEmpty() || ".".equals(t)) {
            return null;
        }

        try {
            return new BigDecimal(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }


    // =========================================================
    // DATE CONVERSION
    // =========================================================

    private Date toDate(
            java.time.LocalDateTime t
    ) {

        return t == null
                ? new Date()
                : Date.from(
                t.atZone(ZoneId.systemDefault())
                        .toInstant()
        );
    }


    // =========================================================
    // STRING HELPERS
    // =========================================================

    /** 'Y' / 'y' flag columns. */
    private boolean isYes(String flag) {

        return flag != null && "y".equalsIgnoreCase(flag.trim());
    }


    private boolean notBlank(String s) {

        return s != null && !s.isBlank();
    }


    private String escape(String s) {

        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\n", "<br/>");
    }
}