package com.hims.m2.fhir;

import ca.uhn.fhir.context.FhirContext;
import com.hims.m2.util.ClinicalReportPdfGenerator;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hl7.fhir.r4.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds the ABDM Prescription record bundle for one OPD prescription (patient_prescription_hd).
 *
 * Uses the same data as the "OPD Prescription Issue Slip" report. Issue details are shown the way the
 * slip shows them:
 *   - issued quantity missing  -> "Not issued"
 *   - batch number / expiry date missing -> "N/A"
 * They are written to the MedicationRequest note and narrative, because FHIR quantities and dates cannot hold text.
 */
@Service
public class OPDPrescriptionBundleBuilder {

    private static final FhirContext FHIR = FhirContext.forR4();
    private static final String PROFILE = "https://nrces.in/ndhm/fhir/r4/StructureDefinition/";
    private static final String SNOMED = "http://snomed.info/sct";
    private static final String UCUM = "http://unitsofmeasure.org";
    private static final DateTimeFormatter SLIP_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy hh:mm a", Locale.ENGLISH);

    private static final String NOT_ISSUED = "Not issued";
    private static final String NOT_AVAILABLE = "N/A";

    /**
     * The slip query. Three columns were added at the end for the bundle: gender_code (Patient.gender),
     * prescription_dt_id (to merge duplicate rows when a prescription was issued more than once) and
     * mas_frequency.feq (doses per day, joined on frequency_name).
     */
    private static final String SLIP_SQL = """
            SELECT
                sim.store_issue_m_id,
                sim.issue_no,
                TO_CHAR(sim.issue_date, 'DD/MM/YYYY HH12:MI AM') AS issue_date,
                pph.prescription_number,
                TO_CHAR(pph.prescription_date, 'DD/MM/YYYY HH12:MI AM') AS prescription_date,
                mh.hospital_name,
                CONCAT_WS(' ', p.p_fn, NULLIF(p.p_mn, ''), NULLIF(p.p_ln, '')) AS patient_name,
                p.uhid_no,
                CASE
                    WHEN p.p_age IS NOT NULL AND mg.gender_code IS NOT NULL
                        THEN SPLIT_PART(p.p_age, 'Y', 1) || ' / ' || mg.gender_code
                    WHEN p.p_age IS NOT NULL
                        THEN SPLIT_PART(p.p_age, 'Y', 1)
                    ELSE mg.gender_code
                END AS age_gender,
                p.p_mobile_number,
                pph.doctor_name,
                md.department_name,
                msi.nomenclature AS medicine_name,
                ppd.frequency,
                ppd.days,
                sit.batch_no,
                TO_CHAR(sit.expiry_date, 'Mon-YYYY') AS expiry_date,
                sit.issued_qty,
                ppd.dosage,
                msi.dosage_unit,
                ppd.instruction,
                sim.issued_by,
                mg.gender_code,
                ppd.prescription_dt_id,
                mf.feq,
                p.p_dob AS patient_dob
            FROM patient_prescription_hd pph
            INNER JOIN patient_prescription_dt ppd
                ON ppd.prescription_hd_id = pph.prescription_hd_id
            INNER JOIN patient p
                ON p.patient_id = pph.patient_id
            LEFT JOIN store_issue_m sim
                ON sim.prescription_hd_id = pph.prescription_hd_id
            LEFT JOIN store_issue_t sit
                ON sit.store_issue_m_id = sim.store_issue_m_id
                AND sit.prescription_dt_id = ppd.prescription_dt_id
            LEFT JOIN mas_hospital mh
                ON mh.hospital_id = sim.hospital_id
            LEFT JOIN mas_department md
                ON md.department_id = pph.department_id
            LEFT JOIN mas_gender mg
                ON mg.id = p.p_gender_id
            LEFT JOIN mas_store_item msi
                ON msi.item_id = ppd.item_id
            LEFT JOIN mas_frequency mf
                ON UPPER(TRIM(mf.frequency_name)) = UPPER(TRIM(ppd.frequency))
            WHERE pph.prescription_hd_id = :prescriptionId
              AND LOWER(pph.status) = 'y'
            ORDER BY ppd.prescription_dt_id, sim.store_issue_m_id
            """;
    // CHANGED 9: the query above now also returns p.p_dob (last column)

    // column positions in SLIP_SQL
    private static final int C_ISSUE_NO = 1, C_ISSUE_DATE = 2, C_RX_NO = 3, C_RX_DATE = 4, C_HOSPITAL = 5,
            C_PATIENT = 6, C_UHID = 7, C_MOBILE = 9, C_DOCTOR = 10, C_DEPT = 11, C_MEDICINE = 12,
            C_FREQ = 13, C_DAYS = 14, C_BATCH = 15, C_EXPIRY = 16, C_ISSUED_QTY = 17, C_DOSAGE = 18,
            C_DOSAGE_UNIT = 19, C_INSTRUCTION = 20, C_GENDER = 22, C_DT_ID = 23, C_FEQ = 24,
            C_DOB = 25;                                                           // CHANGED 9

    private static final Logger log = LoggerFactory.getLogger(OPDPrescriptionBundleBuilder.class);

    @PersistenceContext
    private EntityManager em;

    /** Generates the OPD prescription issue slip PDF (one per prescription); attached to the bundle as a Binary. */
    @Autowired
    private ClinicalReportPdfGenerator pdfGenerator;

    /**
     * @param prescriptionHdId patient_prescription_hd.prescription_hd_id
     * @return the bundle as JSON, or null when the prescription is not found, inactive or has no medicines.
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public String buildJson(Long prescriptionHdId) {

        List<Object[]> raw = em.createNativeQuery(SLIP_SQL)
                .setParameter("prescriptionId", prescriptionHdId)
                .getResultList();

        // one row per medicine: when a prescription was issued more than once, keep the row that has issue data
        Map<String, Object[]> byMedicine = new LinkedHashMap<>();
        for (Object[] row : raw) {
            if (!notBlank(str(row[C_MEDICINE]))) continue;
            String key = String.valueOf(row[C_DT_ID]);
            Object[] existing = byMedicine.get(key);
            if (existing == null || (existing[C_ISSUED_QTY] == null && row[C_ISSUED_QTY] != null)) {
                byMedicine.put(key, row);
            }
        }
        if (byMedicine.isEmpty()) return null;

        Object[] first = byMedicine.values().iterator().next();
        Date when = parseSlipDate(str(first[C_RX_DATE]));

        Bundle bundle = new Bundle();
        bundle.setId(UUID.randomUUID().toString());
        bundle.getMeta().addProfile(PROFILE + "DocumentBundle");
        bundle.getMeta().setVersionId("1");
        bundle.getMeta().setLastUpdated(new Date());
        bundle.setType(Bundle.BundleType.DOCUMENT);
        bundle.setTimestamp(new Date());
        bundle.getIdentifier().setSystem("https://hims.local/bundle").setValue("PRX-" + prescriptionHdId);

        Composition comp = new Composition();                 // must be the first entry
        add(bundle, comp);

        Reference patientRef = add(bundle, patient(first));
        Reference docRef = add(bundle, practitioner(str(first[C_DOCTOR])));
        Reference orgRef = notBlank(str(first[C_HOSPITAL]))
                ? add(bundle, organization(str(first[C_HOSPITAL])))
                : null;
        Reference encRef = add(bundle, encounter(patientRef, when));              // CHANGED 9

        // prescription slip PDF: one per prescription (header based), linked from every medicine; if it cannot be generated the bundle is sent without it
        Reference pdfRef = null;
        try {
            byte[] pdf = pdfGenerator.opdPrescriptionReportPdf(prescriptionHdId);
            if (pdf != null && pdf.length > 0) pdfRef = add(bundle, binary(pdf));
        } catch (Exception e) {
            log.warn("Prescription PDF could not be generated for prescription {}; sending bundle without it",
                    prescriptionHdId, e);
        }

        List<Reference> medRefs = new ArrayList<>();
        for (Object[] row : byMedicine.values()) {
            medRefs.add(add(bundle, medicationRequest(row, patientRef, docRef, when, pdfRef)));
        }

        comp.getMeta().addProfile(PROFILE + "PrescriptionRecord");
        comp.setStatus(Composition.CompositionStatus.FINAL);
        comp.setType(new CodeableConcept()
                .addCoding(new Coding(SNOMED, "440545006", "Prescription record"))
                .setText("Prescription record"));
        comp.setTitle("Prescription record");
        comp.setDate(when);
        comp.setSubject(patientRef);
        comp.setEncounter(encRef);                                                // CHANGED 9
        comp.addAuthor(docRef);
        if (orgRef != null) comp.setCustodian(orgRef);

        Composition.SectionComponent sec = comp.addSection();
        sec.setTitle("Prescription record");
        sec.setCode(new CodeableConcept().addCoding(new Coding(SNOMED, "440545006", "Prescription record")));
        medRefs.forEach(sec::addEntry);

        // the PDF gets its own section so the PHR card reads "Prescription slip (PDF) - (Binary)"
        if (pdfRef != null) {
            Composition.SectionComponent pdfSec = comp.addSection();
            pdfSec.setTitle("Prescription slip (PDF)");
            pdfSec.setCode(new CodeableConcept().setText("Prescription slip (PDF)"));
            pdfSec.addEntry(pdfRef);
        }

        setNarrative(comp, "Prescription record" + (notBlank(str(first[C_RX_NO])) ? " " + str(first[C_RX_NO]) : "")
                + ". Patient: " + orElse(str(first[C_PATIENT]), "") + ". Status: Final.");

        return FHIR.newJsonParser().setPrettyPrint(false).encodeResourceToString(bundle);
    }

    // ---------------- MedicationRequest ----------------

    private MedicationRequest medicationRequest(Object[] row, Reference patientRef, Reference docRef, Date when,
                                                Reference pdfRef) {

        MedicationRequest mr = new MedicationRequest();
        mr.getMeta().addProfile(PROFILE + "MedicationRequest");
        mr.setStatus(MedicationRequest.MedicationRequestStatus.ACTIVE);
        mr.setIntent(MedicationRequest.MedicationRequestIntent.ORDER);
        mr.setSubject(patientRef);
        mr.setAuthoredOn(when);
        mr.setRequester(docRef);

        // every medicine points to the prescription slip PDF (one Binary in the bundle, not repeated)
        if (pdfRef != null) mr.addSupportingInformation(pdfRef);

        if (notBlank(str(row[C_RX_NO]))) {
            mr.setGroupIdentifier(new Identifier()
                    .setSystem("https://hims.local/prescription")
                    .setValue(str(row[C_RX_NO])));
        }

        String medicine = str(row[C_MEDICINE]);
        mr.setMedication(new CodeableConcept().setText(medicine));

        // ---- dosage ----
        String dosage = str(row[C_DOSAGE]);
        String unit = str(row[C_DOSAGE_UNIT]);
        String freq = str(row[C_FREQ]);
        String days = str(row[C_DAYS]);
        String instruction = str(row[C_INSTRUCTION]);

        String doseText = Stream.of(
                        notBlank(dosage) ? dosage + (notBlank(unit) ? " " + unit : "") : null,
                        freq,
                        notBlank(days) ? "for " + days + " days" : null,
                        instruction)
                .filter(this::notBlank)
                .collect(Collectors.joining(", "));

        Dosage d = new Dosage();
        if (notBlank(doseText)) d.setText(doseText);
        if (notBlank(freq)) {
            d.getTiming().getCode().setText(freq);                              // e.g. 1-0-1
            applyFrequency(d.getTiming().getRepeat(), row[C_FEQ], freq);       // PHR apps show frequency / period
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
        BigDecimal doseNum = number(dosage);
        if (doseNum != null) {
            Quantity q = new Quantity();
            q.setValue(doseNum);
            if (notBlank(unit)) {
                q.setUnit(unit);
                if ("ml".equalsIgnoreCase(unit.trim())) q.setSystem(UCUM).setCode("mL");
            }
            d.addDoseAndRate().setDose(q);
        }
        if (notBlank(instruction)) d.setPatientInstruction(instruction);
        if (d.hasText() || d.hasTiming() || d.hasDoseAndRate()) mr.addDosageInstruction(d);

        // ---- issue details exactly like the slip ----
        String issuedRaw = str(row[C_ISSUED_QTY]);
        BigDecimal issuedNum = number(issuedRaw);
        String issued = issuedRaw == null ? NOT_ISSUED : plain(issuedNum, issuedRaw);
        String batch = orElse(str(row[C_BATCH]), NOT_AVAILABLE);
        String expiry = orElse(str(row[C_EXPIRY]), NOT_AVAILABLE);

        if (issuedNum != null) {
            Quantity q = new Quantity();
            q.setValue(issuedNum);
            mr.getDispenseRequest().setQuantity(q);
        }

        String issueLine = "Issued: " + issued + ", Batch No: " + batch + ", Expiry: " + expiry;
        mr.addNote().setText(issueLine);

        // PHR apps only show the dosage text line, so the issue details are added to it as well
        if (mr.hasDosageInstruction()) {
            Dosage first = mr.getDosageInstructionFirstRep();
            first.setText(notBlank(first.getText()) ? first.getText() + ". " + issueLine : issueLine);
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
        Date dob = toDate(row[C_DOB]);                                            // CHANGED 9
        if (dob != null) r.setBirthDate(dob);                                     // CHANGED 9
        if (notBlank(str(row[C_MOBILE]))) {
            r.addTelecom().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue(str(row[C_MOBILE]));
        }
        setNarrative(r, "Patient: " + r.getNameFirstRep().getText());
        return r;
    }

    /** The prescription slip as a base64 PDF document inside the bundle. */
    private Binary binary(byte[] pdf) {
        Binary b = new Binary();
        b.getMeta().addProfile(PROFILE + "Binary");
        b.setContentType("application/pdf");
        b.setData(pdf);
        return b;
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

    /**
     * Outpatient encounter. PHR apps show its class display under the hospital name.   // CHANGED 9
     * The standard display of the AMB code is "ambulatory"; "OPD" is used here so the header reads OPD
     * (the public FHIR validator reports that display as a mismatch).
     */
    private Encounter encounter(Reference patientRef, Date when) {               // CHANGED 9
        Encounter e = new Encounter();
        e.getMeta().addProfile(PROFILE + "Encounter");
        e.setStatus(Encounter.EncounterStatus.FINISHED);
        e.setClass_(new Coding("http://terminology.hl7.org/CodeSystem/v3-ActCode", "AMB", "OPD"));
        // standard display: new Coding("http://terminology.hl7.org/CodeSystem/v3-ActCode", "AMB", "ambulatory")
        e.setSubject(patientRef);
        e.getPeriod().setStart(when);
        setNarrative(e, "Outpatient prescription");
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

    /** "30/11/2026 03:58 PM" -> Date; falls back to now when the text cannot be read. */
    private Date parseSlipDate(String text) {
        if (notBlank(text)) {
            try {
                return Date.from(LocalDateTime.parse(text.trim(), SLIP_DATE)
                        .atZone(ZoneId.systemDefault()).toInstant());
            } catch (Exception ignored) { /* use now */ }
        }
        return new Date();
    }

    /** Date / Timestamp / LocalDate / LocalDateTime -> Date; null when empty (used for patient.p_dob). */   // CHANGED 9
    private Date toDate(Object o) {                                               // CHANGED 9
        if (o == null) return null;
        if (o instanceof Date d) return new Date(d.getTime());                   // java.util.Date, java.sql.Date, java.sql.Timestamp
        if (o instanceof java.time.LocalDate t)
            return Date.from(t.atStartOfDay(ZoneId.systemDefault()).toInstant());
        if (o instanceof LocalDateTime t) return Date.from(t.atZone(ZoneId.systemDefault()).toInstant());
        return null;
    }

    /**
     * mas_frequency.feq = doses per 1 day (e.g. 2 for 1-0-1). 3 -> frequency 3 per 1 day;
     * 0.5 -> 1 dose every 2 days. When the frequency is not in mas_frequency, the dash text (1-0-1) is used.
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