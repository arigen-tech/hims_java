package com.hims.m2.fhir;
import ca.uhn.fhir.context.FhirContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hl7.fhir.r4.model.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds the ABDM Prescription record bundle for the in-patient pharmacy prescriptions of one inpatient
 * (ip_medicine_prescription, with its ip_medicine_issue).
 *
 * One MedicationRequest per prescription row. The details of the OPD issue slip are carried the same way:
 * dosage unit (mas_store_unit through mas_store_item.unit_au), dosage, frequency (mas_frequency name + feq =
 * doses per day), days, batch no, expiry date, issued quantity and who issued it (full name).
 *   - issued quantity missing            -> "Not issued"
 *   - batch number / expiry date missing -> "N/A"
 */
@Service
public class IPDPrescriptionsBundleBuilder {

    private static final FhirContext FHIR = FhirContext.forR4();
    private static final String PROFILE = "https://nrces.in/ndhm/fhir/r4/StructureDefinition/";
    private static final String SNOMED = "http://snomed.info/sct";
    private static final String UCUM = "http://unitsofmeasure.org";

    private static final String NOT_ISSUED = "Not issued";
    private static final String NOT_AVAILABLE = "N/A";

    /**
     * One row per prescription of the inpatient.
     * The hospital comes from inpatient -> patient -> hospital (patient.hospital_id).
     */
    private static final String IP_PRESCRIPTION_SQL = """
            SELECT
                p.prescription_id,
                ip.admission_no,
                ip.admission_date + ip.admission_time AS admit_date_time,
                CONCAT_WS(' ', NULLIF(TRIM(pt.p_fn), ''), NULLIF(TRIM(pt.p_mn), ''), NULLIF(TRIM(pt.p_ln), '')) AS patient_name,
                pt.uhid_no,
                mg.gender_code,
                pt.p_mobile_number,
                mh.hospital_name,
                COALESCE(
                    NULLIF(TRIM(ip.doctor_name), ''),
                    NULLIF(CONCAT_WS(' ', NULLIF(TRIM(du.first_name), ''), NULLIF(TRIM(du.middle_name), ''), NULLIF(TRIM(du.last_name), '')), '')
                ) AS doctor_name,
                CONCAT_WS(' / ', NULLIF(TRIM(mw.ward_name), ''), NULLIF(TRIM(mb.bed_number), '')) AS ward_bed,
                COALESCE(NULLIF(TRIM(p.item_name), ''), msi.nomenclature) AS medicine_name,
                COALESCE(NULLIF(TRIM(msu.unit_name), ''), NULLIF(TRIM(msi.dosage_unit), '')) AS dosage_unit,
                p.dose,
                mf.frequency_name,
                mf.feq,
                p.total_days,
                mr.route_name,
                p.start_date,
                p.stop_date,
                p.stop_reason,
                p.order_reference,
                ipi.batch_no,
                TO_CHAR(ipi.expiry_date, 'Mon-YYYY') AS expiry_date,
                ipi.issue_qty,
                ipi.issue_datetime,
                NULLIF(CONCAT_WS(' ', NULLIF(TRIM(iu.first_name), ''), NULLIF(TRIM(iu.middle_name), ''), NULLIF(TRIM(iu.last_name), '')), '') AS issued_by,
                pt.p_dob AS patient_dob
            FROM ip_medicine_prescription p
            INNER JOIN inpatient ip ON ip.inpatient_id = p.inpatient_id
            LEFT JOIN patient pt ON pt.patient_id = ip.patient
            LEFT JOIN mas_gender mg ON mg.id = pt.p_gender_id
            LEFT JOIN users du ON du.user_id = ip.doctor_id
            LEFT JOIN mas_hospital mh ON mh.hospital_id = pt.p_hospital_id
            LEFT JOIN mas_ward mw ON mw.ward_id = ip.admitting_ward_id
            LEFT JOIN mas_bed mb ON mb.bed_id = ip.bed_id
            LEFT JOIN mas_store_item msi ON msi.item_id = p.item_id
            LEFT JOIN mas_store_unit msu ON msu.unit_id = msi.unit_au
            LEFT JOIN mas_frequency mf ON mf.frequency_id = p.frequency_id
            LEFT JOIN mas_route mr ON mr.route_id = p.route_id
            LEFT JOIN ip_medicine_issue ipi ON ipi.prescription_id = p.prescription_id
            LEFT JOIN users iu ON iu.user_id = ipi.issued_by
            WHERE p.inpatient_id = :inpatientId
            ORDER BY p.start_date, p.prescription_id
            """;

    // column positions in IP_PRESCRIPTION_SQL
    private static final int C_ID = 0, C_ADMISSION_NO = 1, C_ADMIT_DT = 2, C_PATIENT = 3, C_UHID = 4,
            C_GENDER = 5, C_MOBILE = 6, C_HOSPITAL = 7, C_DOCTOR = 8, C_WARD_BED = 9, C_MEDICINE = 10,
            C_UNIT = 11, C_DOSE = 12, C_FREQ = 13, C_FEQ = 14, C_DAYS = 15, C_ROUTE = 16, C_START = 17,
            C_STOP = 18, C_STOP_REASON = 19, C_ORDER_REF = 20, C_BATCH = 21, C_EXPIRY = 22, C_ISSUED_QTY = 23,
            C_ISSUE_DT = 24, C_ISSUED_BY = 25,
            C_DOB = 26;                                                       // CHANGED 7: patient.p_dob

    @PersistenceContext
    private EntityManager em;

    /**
     * @param inpatientId inpatient.inpatient_id
     * @return the bundle as JSON, or null when the inpatient has no pharmacy prescription.
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public String buildJson(Long inpatientId) {

        List<Object[]> raw = em.createNativeQuery(IP_PRESCRIPTION_SQL)
                .setParameter("inpatientId", inpatientId)
                .getResultList();

        // one row per prescription (keeps the row that has issue data if a prescription has several issue rows)
        Map<String, Object[]> byPrescription = new LinkedHashMap<>();
        for (Object[] row : raw) {
            if (!notBlank(str(row[C_MEDICINE]))) continue;
            String key = String.valueOf(row[C_ID]);
            Object[] existing = byPrescription.get(key);
            if (existing == null || (existing[C_ISSUED_QTY] == null && row[C_ISSUED_QTY] != null)) {
                byPrescription.put(key, row);
            }
        }
        if (byPrescription.isEmpty()) return null;

        Object[] first = byPrescription.values().iterator().next();

        Bundle bundle = new Bundle();
        bundle.setId(UUID.randomUUID().toString());
        bundle.getMeta().addProfile(PROFILE + "DocumentBundle");
        bundle.getMeta().setVersionId("1");
        bundle.getMeta().setLastUpdated(new Date());
        bundle.setType(Bundle.BundleType.DOCUMENT);
        bundle.setTimestamp(new Date());
        bundle.getIdentifier().setSystem("https://hims.local/bundle").setValue("IPRX-" + inpatientId);

        Composition comp = new Composition();                 // must be the first entry
        add(bundle, comp);

        Reference patientRef = add(bundle, patient(first));
        Reference docRef = add(bundle, practitioner(str(first[C_DOCTOR])));
        Reference orgRef = notBlank(str(first[C_HOSPITAL]))
                ? add(bundle, organization(str(first[C_HOSPITAL])))
                : null;
        Reference encRef = add(bundle, encounter(first, patientRef));

        List<Reference> medRefs = new ArrayList<>();
        Date latest = null;
        for (Object[] row : byPrescription.values()) {
            MedicationRequest mr = medicationRequest(row, patientRef, docRef, encRef);
            if (mr.getAuthoredOn() != null && (latest == null || mr.getAuthoredOn().after(latest))) {
                latest = mr.getAuthoredOn();
            }
            medRefs.add(add(bundle, mr));
        }

        comp.getMeta().addProfile(PROFILE + "PrescriptionRecord");
        comp.setStatus(Composition.CompositionStatus.FINAL);
        comp.setType(new CodeableConcept()
                .addCoding(new Coding(SNOMED, "440545006", "Prescription record"))
                .setText("Prescription record"));
        comp.setTitle("Prescription record");
        comp.setDate(latest != null ? latest : new Date());
        comp.setSubject(patientRef);
        comp.setEncounter(encRef);
        comp.addAuthor(docRef);
        if (orgRef != null) comp.setCustodian(orgRef);

        Composition.SectionComponent sec = comp.addSection();
        sec.setTitle("Prescription record");
        sec.setCode(new CodeableConcept().addCoding(new Coding(SNOMED, "440545006", "Prescription record")));
        medRefs.forEach(sec::addEntry);

        setNarrative(comp, "In-patient prescription record. Patient: " + orElse(str(first[C_PATIENT]), "")
                + (notBlank(str(first[C_ADMISSION_NO])) ? ". IP No: " + str(first[C_ADMISSION_NO]) : "")
                + ". Status: Final.");

        return FHIR.newJsonParser().setPrettyPrint(false).encodeResourceToString(bundle);
    }

    // ---------------- MedicationRequest ----------------

    private MedicationRequest medicationRequest(Object[] row, Reference patientRef, Reference docRef, Reference encRef) {

        MedicationRequest mr = new MedicationRequest();
        mr.getMeta().addProfile(PROFILE + "MedicationRequest");

        Date start = toDate(row[C_START]);
        Date stop = toDate(row[C_STOP]);
        if (stop != null && stop.before(new Date())) {
            mr.setStatus(MedicationRequest.MedicationRequestStatus.STOPPED);
            if (notBlank(str(row[C_STOP_REASON]))) {
                mr.setStatusReason(new CodeableConcept().setText(str(row[C_STOP_REASON])));
            }
        } else {
            mr.setStatus(MedicationRequest.MedicationRequestStatus.ACTIVE);
        }
        mr.setIntent(MedicationRequest.MedicationRequestIntent.ORDER);
        mr.setSubject(patientRef);
        mr.setEncounter(encRef);
        mr.setAuthoredOn(start != null ? start : new Date());
        mr.setRequester(docRef);

        if (notBlank(str(row[C_ORDER_REF]))) {
            mr.setGroupIdentifier(new Identifier()
                    .setSystem("https://hims.local/ip-order-reference")
                    .setValue(str(row[C_ORDER_REF])));
        }

        String medicine = str(row[C_MEDICINE]);
        mr.setMedication(new CodeableConcept().setText(medicine));

        // ---- dosage ----
        String dose = str(row[C_DOSE]);
        String unit = str(row[C_UNIT]);
        String freq = str(row[C_FREQ]);
        String days = str(row[C_DAYS]);
        String route = str(row[C_ROUTE]);

        String doseText = Stream.of(
                        notBlank(dose) ? dose + (notBlank(unit) ? " " + unit : "") : null,
                        freq,
                        notBlank(days) ? "for " + days + " days" : null,
                        route)
                .filter(this::notBlank)
                .collect(Collectors.joining(", "));

        Dosage d = new Dosage();
        if (notBlank(doseText)) d.setText(doseText);
        if (notBlank(freq)) {
            d.getTiming().getCode().setText(freq);                              // e.g. 1-0-1
            applyFrequency(d.getTiming().getRepeat(), row[C_FEQ], freq);       // feq = doses per 1 day
        }
        BigDecimal daysNum = number(days);
        if (daysNum != null) {
            Duration dur = new Duration();
            dur.setValue(daysNum);
            dur.setUnit("d");
            dur.setSystem(UCUM);
            dur.setCode("d");
            d.getTiming().getRepeat().setBounds(dur);
        }
        if (notBlank(route)) d.setRoute(new CodeableConcept().setText(route));
        BigDecimal doseNum = number(dose);
        if (doseNum != null) {
            Quantity q = new Quantity();
            q.setValue(doseNum);
            if (notBlank(unit)) {
                q.setUnit(unit);
                if ("ml".equalsIgnoreCase(unit.trim())) q.setSystem(UCUM).setCode("mL");
            }
            d.addDoseAndRate().setDose(q);
        }
        if (d.hasText() || d.hasTiming() || d.hasDoseAndRate() || d.hasRoute()) mr.addDosageInstruction(d);

        // ---- issue details, same fallbacks as the OPD issue slip ----
        String issuedRaw = str(row[C_ISSUED_QTY]);
        BigDecimal issuedNum = number(issuedRaw);
        String issued = issuedRaw == null ? NOT_ISSUED : plain(issuedNum, issuedRaw);
        String batch = orElse(str(row[C_BATCH]), NOT_AVAILABLE);
        String expiry = orElse(str(row[C_EXPIRY]), NOT_AVAILABLE);
        String issuedBy = orElse(str(row[C_ISSUED_BY]), NOT_AVAILABLE);

        if (issuedNum != null) {
            Quantity q = new Quantity();
            q.setValue(issuedNum);
            mr.getDispenseRequest().setQuantity(q);
        }

        String issueLine = "Issued: " + issued + ", Batch No: " + batch + ", Expiry: " + expiry
                + ", Issued By: " + issuedBy;
        mr.addNote().setText(issueLine);

        // PHR apps only show the dosage text line, so the issue details are added to it as well
        if (mr.hasDosageInstruction()) {
            Dosage firstDose = mr.getDosageInstructionFirstRep();
            firstDose.setText(notBlank(firstDose.getText()) ? firstDose.getText() + ". " + issueLine : issueLine);
        } else {
            mr.addDosageInstruction(new Dosage().setText(issueLine));
        }

        setNarrative(mr, "Medication request: " + medicine
                + (notBlank(doseText) ? ". Dosage: " + doseText : "")
                + ". " + issueLine);
        return mr;
    }

    // ---------------- shared resources ----------------

    private Patient patient(Object[] row) {
        Patient r = new Patient();
        r.getMeta().addProfile(PROFILE + "Patient");
        if (notBlank(str(row[C_UHID]))) {
            r.addIdentifier()
                    .setType(new CodeableConcept().addCoding(new Coding(
                            "http://terminology.hl7.org/CodeSystem/v2-0203", "MR", "Medical record number")))
                    .setSystem("https://hims.local/uhid")
                    .setValue(str(row[C_UHID]));
        }
        r.addName().setText(orElse(str(row[C_PATIENT]), "Patient"));
        String g = str(row[C_GENDER]);
        r.setGender("M".equalsIgnoreCase(g) ? Enumerations.AdministrativeGender.MALE
                : "F".equalsIgnoreCase(g) ? Enumerations.AdministrativeGender.FEMALE
                : g == null ? Enumerations.AdministrativeGender.UNKNOWN
                : Enumerations.AdministrativeGender.OTHER);
        Date dob = toDate(row[C_DOB]);                                           // CHANGED 7
        if (dob != null) r.setBirthDate(dob);                                    // CHANGED 7
        if (notBlank(str(row[C_MOBILE]))) {
            r.addTelecom().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue(str(row[C_MOBILE]));
        }
        setNarrative(r, "Patient: " + r.getNameFirstRep().getText());
        return r;
    }

    private Practitioner practitioner(String name) {
        Practitioner r = new Practitioner();
        r.getMeta().addProfile(PROFILE + "Practitioner");
        r.addName().setText(orElse(name, "Doctor"));
        setNarrative(r, "Practitioner: " + r.getNameFirstRep().getText());
        return r;
    }

    private Organization organization(String name) {
        Organization r = new Organization();
        r.getMeta().addProfile(PROFILE + "Organization");
        r.setName(name);
        setNarrative(r, "Organization: " + name);
        return r;
    }

    private Encounter encounter(Object[] row, Reference patientRef) {
        Encounter e = new Encounter();
        e.getMeta().addProfile(PROFILE + "Encounter");
        e.setStatus(Encounter.EncounterStatus.FINISHED);
        e.setClass_(new Coding("http://terminology.hl7.org/CodeSystem/v3-ActCode", "IMP", "inpatient encounter"));
        e.setSubject(patientRef);
        if (notBlank(str(row[C_ADMISSION_NO]))) {
            e.addIdentifier().setSystem("https://hims.local/ip-no").setValue(str(row[C_ADMISSION_NO]));
        }
        Date admitted = toDate(row[C_ADMIT_DT]);
        if (admitted != null) e.getPeriod().setStart(admitted);
        String wardBed = str(row[C_WARD_BED]);
        setNarrative(e, "Inpatient encounter" + (notBlank(wardBed) ? ". Ward / Bed: " + wardBed : ""));
        return e;
    }

    // ---------------- helpers ----------------

    private Reference add(Bundle bundle, Resource resource) {
        String id = UUID.randomUUID().toString();
        resource.setId(id);
        if (resource instanceof DomainResource dr && !dr.hasText()) {
            setNarrative(dr, resource.fhirType() + " resource");
        }
        bundle.addEntry().setFullUrl("urn:uuid:" + id).setResource(resource);
        return new Reference("urn:uuid:" + id);
    }

    private void setNarrative(DomainResource resource, String content) {
        if (!notBlank(content)) return;
        resource.getText().setStatus(Narrative.NarrativeStatus.GENERATED)
                .setDivAsString("<div xmlns=\"http://www.w3.org/1999/xhtml\">" + escape(content) + "</div>");
    }

    /**
     * mas_frequency.feq = doses per 1 day (e.g. 2 for 1-0-1). 3 -> frequency 3 per 1 day;
     * 0.5 -> 1 dose every 2 days. When the frequency has no feq, the dash text (1-0-1) is used.
     */
    private void applyFrequency(Timing.TimingRepeatComponent repeat, Object feqValue, String freq) {
        BigDecimal feq = feqValue == null ? null : number(feqValue.toString());
        if (feq == null || feq.signum() <= 0) {
            int perDay = dosesPerDay(freq);
            if (perDay <= 0) return;
            feq = BigDecimal.valueOf(perDay);
        }
        if (feq.stripTrailingZeros().scale() <= 0) {                // whole number of doses per day
            repeat.setFrequency(feq.intValue());
            repeat.setPeriod(BigDecimal.ONE);
        } else {                                                    // fewer than one dose a day, e.g. 0.5 -> every 2 days
            repeat.setFrequency(1);
            repeat.setPeriod(BigDecimal.ONE.divide(feq, 2, java.math.RoundingMode.HALF_UP));
        }
        repeat.setPeriodUnit(Timing.UnitsOfTime.D);
    }

    /** "1-0-1" -> 2, "1-1-1" -> 3, "0-0-1" -> 1; -1 when the frequency is not in that dash format. */
    private int dosesPerDay(String freq) {
        if (!freq.trim().matches("^\\d+(\\s*-\\s*\\d+)+$")) return -1;
        int sum = 0;
        for (String part : freq.split("-")) {
            try { sum += Integer.parseInt(part.trim()); } catch (NumberFormatException e) { return -1; }
        }
        return sum;
    }

    /** Timestamp / LocalDateTime / OffsetDateTime / Instant / LocalDate / Date -> Date; null when empty. */
    private Date toDate(Object o) {
        if (o == null) return null;
        if (o instanceof Date d) return new Date(d.getTime());               // java.util.Date, java.sql.Date and java.sql.Timestamp
        if (o instanceof LocalDateTime t) return Date.from(t.atZone(ZoneId.systemDefault()).toInstant());
        if (o instanceof OffsetDateTime t) return Date.from(t.toInstant());
        if (o instanceof java.time.Instant t) return Date.from(t);
        if (o instanceof java.time.LocalDate t)                              // CHANGED 7: date-only columns such as p_dob
            return Date.from(t.atStartOfDay(ZoneId.systemDefault()).toInstant());
        return null;
    }

    private String str(Object o) {
        if (o == null) return null;
        String s = o.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private BigDecimal number(String s) {
        if (!notBlank(s)) return null;
        try { return new BigDecimal(s.trim()); } catch (NumberFormatException e) { return null; }
    }

    private String plain(BigDecimal n, String fallback) {
        return n == null ? fallback : n.stripTrailingZeros().toPlainString();
    }

    private String orElse(String s, String fallback) { return notBlank(s) ? s : fallback; }

    private boolean notBlank(String s) { return s != null && !s.isBlank(); }

    private String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br/>");
    }
}