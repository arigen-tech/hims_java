package com.hims.m2.fhir;

import ca.uhn.fhir.context.FhirContext;
import com.hims.entity.*;
import com.hims.m2.util.ClinicalReportPdfGenerator;      // CHANGED 5
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Tuple;
import jakarta.persistence.TupleElement;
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

        // Department of the consultation (shown in the PHR header after the clinic name).
        String department = departmentName(v.getId());

        // Speciality record of the visit. A visit has only one speciality, so OBG is looked up
        // only when there is no ENT record, and ophthalmology only when there is neither.
        // With none of them, it is a General Medicine visit.
        Map<String, String> ent = speciality(ENT_SQL, v.getId());
        Map<String, String> obg = ent == null ? speciality(OBG_SQL, v.getId()) : null;
        Map<String, String> opth =                                                      // CHANGED 11
                (ent == null && obg == null) ? speciality(OPTH_SQL, v.getId()) : null;  // CHANGED 11

        Bundle bundle = build(o, v, pat, hospital, doctor, meds, labOrderNo, department, ent, obg, opth);   // CHANGED 11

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
            String labOrderNo,
            String department,
            Map<String, String> ent,
            Map<String, String> obg,
            Map<String, String> opth                                // CHANGED 11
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
        // CHANGED 10: the department is appended to the clinic name ("Arigen Hospital - ENT"), because the PHR
        // header shows the Organization name in its "Clinic Name" row and does not show the department elsewhere.
        // Previous line: Reference orgRef = add(bundle, organization(hospital));
        Reference orgRef =
                add(bundle, organization(hospital, department));

        // ---- Practitioner ----
        Reference docRef = doctor == null
                ? null
                : add(bundle, practitioner(doctor));

        // ---- Department (after the practitioner and the clinic) ----
        Reference deptRef = notBlank(department)
                ? add(bundle, departmentOrganization(department, orgRef))
                : null;

        // ---- Encounter ----
        Reference encRef =
                add(bundle, encounter(v, o, patientRef, department, deptRef));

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


        // Speciality examination (ENT, Obstetrics & Gynaecology or Ophthalmology) of this visit
        if (ent != null) {
            addEntSections(bundle, comp, ent, patientRef, docRef, when);
        } else if (obg != null) {
            addObgSections(bundle, comp, obg, patientRef, docRef, when);
        } else if (opth != null) {                                                         // CHANGED 11
            addOphthalmologySections(bundle, comp, opth, patientRef, docRef, when);        // CHANGED 11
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

    /**
     * The clinic Organization with the department appended to its name, e.g. "Arigen Hospital - ENT".   // CHANGED 10
     * The PHR header's "Clinic Name" row shows this name. Without a department the name is unchanged.
     * To go back to the plain clinic name, call organization(hospital) in build().
     */
    private Organization organization(MasHospital h, String department) {              // CHANGED 10

        Organization r = organization(h);                                               // CHANGED 10

        if (notBlank(department)) {                                                     // CHANGED 10
            r.setName(h.getHospitalName() + " - " + department.trim());                 // CHANGED 10
            setNarrative(r, "Organization: " + r.getName());                            // CHANGED 10
        }                                                                               // CHANGED 10

        return r;                                                                       // CHANGED 10
    }


    // =========================================================
    // ENCOUNTER
    // =========================================================

    private Encounter encounter(
            Visit v,
            OpdPatientDetail o,
            Reference patientRef,
            String department,
            Reference deptRef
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

        // department name (General Medicine, ENT, Obstetrics & Gynaecology ...)
        if (notBlank(department)) {
            r.setServiceType(new CodeableConcept().setText(department));
        }

        // makes the department Organization reachable from the Composition (through the Encounter)
        if (deptRef != null) {
            r.setServiceProvider(deptRef);
        }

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
    // DEPARTMENT AND SPECIALITY (ENT / OBG / OPHTHALMOLOGY)
    // =========================================================

    /** ENT examination of a visit (opd_ent_details). */
    private static final String ENT_SQL = """
            SELECT
                ent_id, patient_id, visit_id, opd_date,
                right_pinna, left_pinna, right_ear_canal, left_ear_canal, right_tm_status, left_tm_status,
                rinne_test, weber_test, abc_test, audiometry_findings,
                external_nose, nasal_mucosa, septum, turbinates, nasal_polyp, nasal_discharge,
                maxillary_tenderness, frontal_tenderness,
                oral_cavity, tonsil_grade, tonsil_congestion, tonsil_follicles, tonsil_membrane,
                peritonsillar_abscess, pharynx, uvula, voice_quality,
                thyroid_enlargement, neck_mass, cervical_nodes, neck_other_findings
            FROM public.opd_ent_details
            WHERE visit_id = :visitId
            """;

    /** Obstetrics and gynaecology examination of a visit (opd_obg_details). */
    private static final String OBG_SQL = """
            SELECT
                v.visit_id,
                p.patient_id,
                obg.obg_id,
                obg.opd_date,
                COALESCE(obg.obstetric_history_notes, '') AS obstetric_history_notes,
                COALESCE(obg.gravida, '') AS gravida,
                COALESCE(obg.para, '') AS para,
                COALESCE(obg.abortions, '') AS abortions,
                COALESCE(obg.living_children, '') AS living_children,
                COALESCE(obg.conception_type, '') AS conception_type,
                COALESCE(obg.married_life_years, '') AS married_life_years,
                COALESCE(obg.consanguinity, '') AS consanguinity,
                COALESCE(obg.booked_status, '') AS booked_status,
                COALESCE(obg.immunised_status, '') AS immunised_status,
                COALESCE(obg.trimester, '') AS trimester,
                COALESCE(obg.gc, '') AS gc,
                COALESCE(obg.pallor, '') AS pallor,
                COALESCE(obg.pedal_edema, '') AS pedal_edema,
                COALESCE(obg.respiratory_system, '') AS respiratory_system,
                COALESCE(obg.breath_sounds, '') AS breath_sounds,
                COALESCE(obg.cardiovascular_s1, '') AS cardiovascular_s1,
                COALESCE(obg.cardiovascular_s2, '') AS cardiovascular_s2,
                COALESCE(obg.cardiovascular_murmurs, '') AS cardiovascular_murmurs,
                COALESCE(obg.tt_status, '') AS tt_status,
                COALESCE(obg.fhr, '') AS fhr,
                COALESCE(obg.presentation, '') AS presentation,
                COALESCE(obg.palpation_notes, '') AS palpation_notes,
                COALESCE(obg.pv_done, '') AS pv_done,
                COALESCE(obg.uterus_height, '') AS uterus_height,
                COALESCE(obg.uterus_height_specify, '') AS uterus_height_specify,
                COALESCE(obg.antenatal_remarks, '') AS antenatal_remarks,
                COALESCE(obg.menarche_age, '') AS menarche_age,
                COALESCE(obg.cycles, '') AS cycles,
                COALESCE(obg.range_days, '') AS range_days,
                COALESCE(obg.interval_days, '') AS interval_days,
                COALESCE(obg.menstrual_flow, '') AS menstrual_flow,
                COALESCE(obg.menstrual_pause, '') AS menstrual_pause,
                COALESCE(obg.pv_os_dilatation, '') AS pv_os_dilatation,
                COALESCE(obg.pv_effacement, '') AS pv_effacement,
                COALESCE(obg.pv_membrane, '') AS pv_membrane,
                COALESCE(obg.pv_liquor, '') AS pv_liquor,
                COALESCE(obg.cervix_consistency, '') AS cervix_consistency,
                COALESCE(obg.cervix_position, '') AS cervix_position,
                COALESCE(obg.cervix_length, '') AS cervix_length,
                COALESCE(obg.station_presenting, '') AS station_presenting,
                COALESCE(obg.fetal_head, '') AS fetal_head,
                COALESCE(obg.pelvis, '') AS pelvis,
                COALESCE(obg.gyn_flow, '') AS gyn_flow,
                COALESCE(obg.gyn_menarche_age, '') AS gyn_menarche_age,
                obg.gyn_last_menstrual_period,
                COALESCE(obg.gyn_menstrual_pattern, '') AS gyn_menstrual_pattern,
                COALESCE(obg.gyn_cycle_type, '') AS gyn_cycle_type,
                COALESCE(obg.sterilisation, '') AS sterilisation,
                COALESCE(obg.abdomen_inspection, '') AS abdomen_inspection,
                COALESCE(obg.abdomen_palpation, '') AS abdomen_palpation,
                COALESCE(obg.pap_smear_result, '') AS pap_smear_result,
                COALESCE(obg.local_examination_notes, '') AS local_examination_notes,
                COALESCE(obg.per_speculum, '') AS per_speculum,
                COALESCE(obg.bimanual_examination, '') AS bimanual_examination,
                COALESCE(obg.gyn_obstetric_history, '') AS gyn_obstetric_history
            FROM opd_obg_details obg
            LEFT JOIN patient p ON p.patient_id = obg.patient_id
            LEFT JOIN visit v ON v.visit_id = obg.visit_id
                AND obg.patient_id = p.patient_id
            WHERE obg.visit_id = :visitId
            """;

    /**
     * Ophthalmology examination of a visit (opd_opth_details).                              // CHANGED 11
     * Same columns as the OPD slip's ophthalmology subreport; the Jasper parameter           // CHANGED 11
     * $P{visit_id} is :visitId here.                                                         // CHANGED 11
     */
    private static final String OPTH_SQL = """
            SELECT
                opd_id,
                patient_id,
                visit_id,
                opd_date,
                re_distance_unaided,
                re_distance_pinhole,
                re_distance_best_corrected,
                re_near_unaided,
                re_near_pinhole,
                re_near_best_corrected,
                le_distance_unaided,
                le_distance_pinhole,
                le_distance_best_corrected,
                le_near_unaided,
                le_near_pinhole,
                le_near_best_corrected,
                re_sph_dist,
                re_cyl_dist,
                re_axis_dist,
                le_sph_dist,
                le_cyl_dist,
                le_axis_dist,
                re_sph_near,
                re_cyl_near,
                re_axis_near,
                le_sph_near,
                le_cyl_near,
                le_axis_near,
                ipd_value,
                spectacle_use,
                lens_type
            FROM public.opd_opth_details
            WHERE visit_id = :visitId
            """;

    /** Department name of the visit, the same one the OPD slip prints (opd_patient_details.department_id). */
    @SuppressWarnings("unchecked")
    private String departmentName(Long visitId) {

        List<Object> rows = em.createNativeQuery(
                        "SELECT md.department_name FROM opd_patient_details opd "
                                + "JOIN mas_department md ON md.department_id = opd.department_id "
                                + "WHERE opd.visit_id = :visitId")
                .setParameter("visitId", visitId)
                .setMaxResults(1)
                .getResultList();

        return rows.isEmpty() || rows.get(0) == null || !notBlank(rows.get(0).toString())
                ? null
                : rows.get(0).toString().trim();
    }

    /** One speciality row as column name (lower case) -> text; null when the visit has no such record. */
    @SuppressWarnings("unchecked")
    private Map<String, String> speciality(String sql, Long visitId) {

        List<Tuple> rows = em.createNativeQuery(sql, Tuple.class)
                .setParameter("visitId", visitId)
                .setMaxResults(1)
                .getResultList();

        if (rows.isEmpty()) {
            return null;
        }

        Tuple t = rows.get(0);
        Map<String, String> m = new LinkedHashMap<>();

        for (TupleElement<?> e : t.getElements()) {

            Object value = t.get(e);
            m.put(
                    e.getAlias().toLowerCase(),
                    value == null ? null : value.toString().trim()
            );
        }

        return m;
    }

    /** The department as an Organization that is part of the clinic. */
    private Organization departmentOrganization(String name, Reference clinicRef) {

        Organization r = new Organization();

        r.getMeta().addProfile(PROFILE + "Organization");

        r.addType(
                new CodeableConcept().addCoding(
                        new Coding(
                                "http://terminology.hl7.org/CodeSystem/organization-type",
                                "dept",
                                "Hospital Department"
                        )
                )
        );

        // the Organization profile requires an identifier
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
                .setSystem("https://hims.local/department")
                .setValue(name);

        r.setName(name);

        if (clinicRef != null) {
            r.setPartOf(clinicRef);
        }

        setNarrative(r, "Department: " + name);

        return r;
    }


    // ---------------- ENT ----------------

    private void addEntSections(
            Bundle bundle,
            Composition comp,
            Map<String, String> m,
            Reference patientRef,
            Reference docRef,
            Date when
    ) {

        List<Reference> refs = new ArrayList<>();

        // Ear
        List<String[]> ear = new ArrayList<>();
        finding(ear, "Pinna", rightLeft(m.get("right_pinna"), m.get("left_pinna")));
        finding(ear, "Ear canal", rightLeft(m.get("right_ear_canal"), m.get("left_ear_canal")));
        finding(ear, "Tympanic membrane (TM) status", rightLeft(m.get("right_tm_status"), m.get("left_tm_status")));
        findings(bundle, refs, "ENT examination - Ear", ear, patientRef, docRef, when);

        // Hearing tests
        List<String[]> hearing = new ArrayList<>();
        finding(hearing, "Rinne test", m.get("rinne_test"));
        finding(hearing, "Weber test", m.get("weber_test"));
        finding(hearing, "ABC test", m.get("abc_test"));
        finding(hearing, "Audiometry findings", m.get("audiometry_findings"));
        findings(bundle, refs, "Hearing tests", hearing, patientRef, docRef, when);

        // Nose and sinuses
        List<String[]> nose = new ArrayList<>();
        finding(nose, "External nose", m.get("external_nose"));
        finding(nose, "Mucosa", m.get("nasal_mucosa"));
        finding(nose, "Septum", m.get("septum"));
        finding(nose, "Turbinates", m.get("turbinates"));
        finding(nose, "Nasal polyp", m.get("nasal_polyp"));
        finding(nose, "Discharge", m.get("nasal_discharge"));
        finding(nose, "Maxillary", m.get("maxillary_tenderness"));
        finding(nose, "Frontal", m.get("frontal_tenderness"));
        findings(bundle, refs, "Nose and sinuses (PNS)", nose, patientRef, docRef, when);

        // Throat / oropharynx
        List<String[]> throat = new ArrayList<>();
        finding(throat, "Oral cavity", m.get("oral_cavity"));
        finding(throat, "Tonsil size (grade)", m.get("tonsil_grade"));
        finding(throat, "Congestion", m.get("tonsil_congestion"));
        finding(throat, "Follicles", m.get("tonsil_follicles"));
        finding(throat, "Membrane", m.get("tonsil_membrane"));
        finding(throat, "Peritonsillar abscess", m.get("peritonsillar_abscess"));
        finding(throat, "Pharynx", m.get("pharynx"));
        finding(throat, "Uvula", m.get("uvula"));
        finding(throat, "Voice assessment", m.get("voice_quality"));
        findings(bundle, refs, "Throat / Oropharynx", throat, patientRef, docRef, when);

        // Neck
        List<String[]> neck = new ArrayList<>();
        finding(neck, "Thyroid enlargement", m.get("thyroid_enlargement"));
        finding(neck, "Neck mass", m.get("neck_mass"));
        finding(neck, "Cervical nodes", m.get("cervical_nodes"));
        finding(neck, "Other findings", m.get("neck_other_findings"));
        findings(bundle, refs, "Neck", neck, patientRef, docRef, when);

        if (!refs.isEmpty()) {
            // LOINC "Physical findings note"
            section(comp, LOINC, "29545-1", "Physical findings note", "ENT examination", null, refs);
        }
    }


    // ---------------- Obstetrics and gynaecology ----------------

    private void addObgSections(
            Bundle bundle,
            Composition comp,
            Map<String, String> m,
            Reference patientRef,
            Reference docRef,
            Date when
    ) {

        List<Reference> refs = new ArrayList<>();

        // Details
        List<String[]> details = new ArrayList<>();
        finding(details, "Obstetric history", m.get("obstetric_history_notes"));
        finding(details, "Gravida", m.get("gravida"));
        finding(details, "Para", m.get("para"));
        finding(details, "Abortion", m.get("abortions"));
        finding(details, "Living children", m.get("living_children"));
        finding(details, "Conception", m.get("conception_type"));
        finding(details, "Married life", m.get("married_life_years"));
        finding(details, "Consanguinity", m.get("consanguinity"));
        finding(details, "Booked", m.get("booked_status"));
        finding(details, "Immunised", m.get("immunised_status"));
        finding(details, "I, II, III trimesters", m.get("trimester"));
        finding(details, "GC (gestational calculation)", m.get("gc"));
        finding(details, "Pallor", m.get("pallor"));
        finding(details, "Pedal edema", m.get("pedal_edema"));
        finding(details, "TT (tetanus toxoid)", m.get("tt_status"));
        finding(details, "FHR (fetal heart rate)", m.get("fhr"));
        finding(details, "Presentation", m.get("presentation"));
        finding(details, "Palpation", m.get("palpation_notes"));
        finding(details, "PV (per vaginal examination)", m.get("pv_done"));
        finding(details, "Inspection - height of uterus", m.get("uterus_height"));
        finding(details, "Specify", m.get("uterus_height_specify"));
        finding(details, "Remarks", m.get("antenatal_remarks"));
        findings(bundle, refs, "Obstetrics and Gynaecology - Details", details, patientRef, docRef, when);

        // Menstrual history
        List<String[]> menstrual = new ArrayList<>();
        finding(menstrual, "Age of menarche", m.get("menarche_age"));
        finding(menstrual, "Cycles", m.get("cycles"));
        finding(menstrual, "Range no of days", m.get("range_days"));
        finding(menstrual, "Interval", m.get("interval_days"));
        finding(menstrual, "Flow", m.get("menstrual_flow"));
        finding(menstrual, "Menstrual pause", m.get("menstrual_pause"));
        findings(bundle, refs, "Menstrual history", menstrual, patientRef, docRef, when);

        // Systemic examination
        List<String[]> systemic = new ArrayList<>();
        finding(systemic, "Respiratory system", m.get("respiratory_system"));
        finding(systemic, "Breath sounds", m.get("breath_sounds"));
        finding(systemic, "Cardiovascular S1", m.get("cardiovascular_s1"));
        finding(systemic, "Cardiovascular S2", m.get("cardiovascular_s2"));
        finding(systemic, "Murmurs", m.get("cardiovascular_murmurs"));
        findings(bundle, refs, "Systemic examination", systemic, patientRef, docRef, when);

        // Per vaginal examination
        List<String[]> pv = new ArrayList<>();
        finding(pv, "OS dilatation of cervix", m.get("pv_os_dilatation"));
        finding(pv, "Effacement of cervix", m.get("pv_effacement"));
        finding(pv, "Membrane", m.get("pv_membrane"));
        finding(pv, "Liquor", m.get("pv_liquor"));
        finding(pv, "Consistency of cervix", m.get("cervix_consistency"));
        finding(pv, "Position of cervix", m.get("cervix_position"));
        finding(pv, "Length of cervix", m.get("cervix_length"));
        finding(pv, "Station of presenting part", m.get("station_presenting"));
        finding(pv, "Head", m.get("fetal_head"));
        finding(pv, "Pelvis", m.get("pelvis"));
        findings(bundle, refs, "Per vaginal examination", pv, patientRef, docRef, when);

        // Gynaecology
        List<String[]> gyn = new ArrayList<>();
        finding(gyn, "Flow", m.get("gyn_flow"));
        finding(gyn, "Age of menarche", m.get("gyn_menarche_age"));
        finding(gyn, "Last menstrual period", m.get("gyn_last_menstrual_period"));
        finding(gyn, "Menstrual pattern", m.get("gyn_menstrual_pattern"));
        finding(gyn, "Cycle type", m.get("gyn_cycle_type"));
        finding(gyn, "Sterilisation", m.get("sterilisation"));
        finding(gyn, "Abdomen inspection", m.get("abdomen_inspection"));
        finding(gyn, "Abdomen palpation", m.get("abdomen_palpation"));
        finding(gyn, "Pap smear result", m.get("pap_smear_result"));
        finding(gyn, "Local examination notes", m.get("local_examination_notes"));
        finding(gyn, "Per speculum", m.get("per_speculum"));
        finding(gyn, "Bimanual examination", m.get("bimanual_examination"));
        finding(gyn, "Obstetric history (gynaecology)", m.get("gyn_obstetric_history"));
        findings(bundle, refs, "Gynaecology", gyn, patientRef, docRef, when);

        if (!refs.isEmpty()) {
            // LOINC "Physical findings note"
            section(comp, LOINC, "29545-1", "Physical findings note",
                    "Obstetrics and Gynaecology examination", null, refs);
        }
    }


    // ---------------- Ophthalmology ----------------                                    // CHANGED 11

    /**                                                                                  // CHANGED 11
     * Ophthalmology examination: visual acuity and spectacle prescription, as printed on the OPD slip.   // CHANGED 11
     * Right and left eye share one line ("R: 6/9; L: 6/12").                             // CHANGED 11
     */                                                                                  // CHANGED 11
    private void addOphthalmologySections(                                               // CHANGED 11
                                                                                         Bundle bundle,
                                                                                         Composition comp,
                                                                                         Map<String, String> m,
                                                                                         Reference patientRef,
                                                                                         Reference docRef,
                                                                                         Date when
    ) {

        List<Reference> refs = new ArrayList<>();

        // Vision / Visual Acuity
        List<String[]> acuity = new ArrayList<>();
        finding(acuity, "Distance - Uncorrected",
                rightLeft(m.get("re_distance_unaided"), m.get("le_distance_unaided")));
        finding(acuity, "Distance - Pinhole",
                rightLeft(m.get("re_distance_pinhole"), m.get("le_distance_pinhole")));
        finding(acuity, "Distance - Best corrected",
                rightLeft(m.get("re_distance_best_corrected"), m.get("le_distance_best_corrected")));
        finding(acuity, "Near - Uncorrected",
                rightLeft(m.get("re_near_unaided"), m.get("le_near_unaided")));
        finding(acuity, "Near - Pinhole",
                rightLeft(m.get("re_near_pinhole"), m.get("le_near_pinhole")));
        finding(acuity, "Near - Best corrected",
                rightLeft(m.get("re_near_best_corrected"), m.get("le_near_best_corrected")));
        findings(bundle, refs, "Vision / Visual Acuity", acuity, patientRef, docRef, when);

        // Spectacle prescription - Distance
        List<String[]> distance = new ArrayList<>();
        finding(distance, "SPH", rightLeft(m.get("re_sph_dist"), m.get("le_sph_dist")));
        finding(distance, "CYL", rightLeft(m.get("re_cyl_dist"), m.get("le_cyl_dist")));
        finding(distance, "AXIS", rightLeft(m.get("re_axis_dist"), m.get("le_axis_dist")));
        findings(bundle, refs, "Spectacle prescription - Distance", distance, patientRef, docRef, when);

        // Spectacle prescription - Near
        List<String[]> near = new ArrayList<>();
        finding(near, "SPH", rightLeft(m.get("re_sph_near"), m.get("le_sph_near")));
        finding(near, "CYL", rightLeft(m.get("re_cyl_near"), m.get("le_cyl_near")));
        finding(near, "AXIS", rightLeft(m.get("re_axis_near"), m.get("le_axis_near")));
        findings(bundle, refs, "Spectacle prescription - Near", near, patientRef, docRef, when);

        // Spectacle details
        List<String[]> details = new ArrayList<>();
        finding(details, "IPD/PD", m.get("ipd_value"));
        finding(details, "Use", m.get("spectacle_use"));
        finding(details, "Type of lenses", m.get("lens_type"));
        findings(bundle, refs, "Spectacle details", details, patientRef, docRef, when);

        if (!refs.isEmpty()) {
            // LOINC "Physical findings note"
            section(comp, LOINC, "29545-1", "Physical findings note", "Ophthalmology examination", null, refs);
        }
    }


    // ---------------- speciality helpers ----------------

    /** Adds "label: value" when the value is filled. */
    private void finding(List<String[]> list, String label, String value) {

        if (notBlank(value)) {
            list.add(new String[]{label, value.trim()});
        }
    }

    /** "R: right; L: left", leaving out the side that is empty. */
    private String rightLeft(String right, String left) {

        return Stream.of(
                        notBlank(right) ? "R: " + right.trim() : null,
                        notBlank(left) ? "L: " + left.trim() : null
                )
                .filter(this::notBlank)
                .collect(Collectors.joining("; "));
    }

    /**
     * One group of findings becomes one Observation: the string value lists every "label: value" line
     * (this is what PHR apps show). The per-finding components are no longer added (see CHANGED 10 below).
     */
    private void findings(
            Bundle bundle,
            List<Reference> refs,
            String title,
            List<String[]> list,
            Reference patientRef,
            Reference docRef,
            Date when
    ) {

        if (list.isEmpty()) {
            return;
        }

        String text = list.stream()
                .map(f -> f[0] + ": " + f[1])
                .collect(Collectors.joining("\n"));

        Observation obs = noteObservation(title, text, patientRef, docRef, when);

        obs.addCategory(
                new CodeableConcept().addCoding(
                        new Coding(
                                "http://terminology.hl7.org/CodeSystem/observation-category",
                                "exam",
                                "Exam"
                        )
                )
        );

        // CHANGED 10: every finding is already listed line by line in the string value above. PHR apps read a
        // component's value as number + unit, so string components were shown as "Value: NA / Value Unit: NA".
        // for (String[] f : list) {
        //     obs.addComponent()
        //             .setCode(new CodeableConcept().setText(f[0]))
        //             .setValue(new StringType(f[1]));
        // }

        refs.add(add(bundle, obs));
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