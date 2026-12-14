package com.hims.m2.fhir;

import ca.uhn.fhir.context.FhirContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Builds the ABDM Discharge summary bundle for one inpatient (ip_discharge_summary).
 *
 * Same sections as the printed "Discharge Summary": final diagnosis, present complaints, history of present
 * illness, personal / past history, on examination, procedure details, course of hospital stay,
 * condition on discharge, medication on discharge, advice on discharge and follow up advice
 * (plus investigation and treatment summary when they are filled).
 * Text fields may contain editor HTML; it is converted to readable plain text.
 */
@Service
public class IPDischargeSummaryBundleBuilder {

    private static final FhirContext FHIR = FhirContext.forR4();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROFILE = "https://nrces.in/ndhm/fhir/r4/StructureDefinition/";
    private static final String SNOMED = "http://snomed.info/sct";
    private static final String LOINC = "http://loinc.org";
    private static final String UCUM = "http://unitsofmeasure.org";

    private static final Logger log = LoggerFactory.getLogger(IPDischargeSummaryBundleBuilder.class);

    /**
     * Your discharge summary query. Changes: $P{inPatientId} -> :inPatientId, ::TEXT -> CAST(... AS TEXT),
     * E'\n' written as E'\\n' for the Java text block, gender_code, patient date of birth and hospital name added as the last columns,
     * and the summary is found by discharge_id (one row).
     */
    private static final String DISCHARGE_SQL = """
            SELECT
                ds.discharge_id,
                ip.inpatient_id,
                COALESCE(ip.admission_no, CAST(ip.inpatient_id AS TEXT)) AS ip_no,
                CONCAT_WS(' ', NULLIF(TRIM(p.p_fn), ''), NULLIF(TRIM(p.p_mn), ''), NULLIF(TRIM(p.p_ln), '')) AS patient_name,
                p.uhid_no AS patient_id,
                CONCAT_WS(' / ', NULLIF(TRIM(p.p_age), ''), NULLIF(TRIM(mg.gender_code), '')) AS age_gender,
                ip.admission_date + ip.admission_time AS admit_date_time,
                COALESCE(
                    ds.discharge_date,
                    CASE
                        WHEN ip.discharge_date IS NOT NULL
                        THEN ip.discharge_date + COALESCE(ip.discharge_time, TIME '00:00:00')
                    END
                ) AS discharge_date_time,
                ds.consultant_name AS consultant,
                CONCAT_WS(' / ', NULLIF(TRIM(mw.ward_name), ''), NULLIF(TRIM(mb.bed_number), '')) AS ward_bed,
                CONCAT_WS(
                    E'\\n',
                    CASE WHEN NULLIF(TRIM(ds.primary_diagnosis), '') IS NOT NULL
                         THEN 'Primary Diagnosis: ' || ds.primary_diagnosis END,
                    CASE WHEN NULLIF(TRIM(ds.secondary_diagnosis), '') IS NOT NULL
                         THEN 'Secondary Diagnosis: ' || ds.secondary_diagnosis END
                ) AS final_diagnosis,
                ds.presenting_complaints AS present_complaints,
                ds.history_of_illness AS history_of_present_illness,
                ds.past_history AS personal_past_history,
                ds.examination_findings AS on_examination,
                ds.procedure_details AS procedure_details,
                ds.hospital_course AS course_of_hospital_stay,
                mpdc.condition_name AS condition_on_discharge,
                ds.discharge_medications AS medication_on_discharge,
                ds.discharge_advice AS advice_on_discharge,
                ds.follow_up_advice AS follow_up_advice,
                ds.investigation_summary,
                ds.treatment_summary,
                ds.discharged_to,
                ds.referred_hospital_name,
                mdr.reason_name AS discharge_reason,
                mg.gender_code,
                p.p_dob AS patient_dob,
                mh.hospital_name
            FROM ip_discharge_summary ds
            INNER JOIN inpatient ip ON ip.inpatient_id = ds.inpatient_id
            LEFT JOIN patient p ON p.patient_id = ip.patient
            LEFT JOIN mas_gender mg ON mg.id = p.p_gender_id
            LEFT JOIN mas_patient_discharge_condition mpdc ON mpdc.condition_id = ds.condition_id
            LEFT JOIN mas_discharge_reason mdr ON mdr.discharge_reason_id = ds.discharge_reason_id
            LEFT JOIN mas_ward mw ON mw.ward_id = ip.admitting_ward_id
            LEFT JOIN mas_bed mb ON mb.bed_id = ip.bed_id
            LEFT JOIN mas_hospital mh ON mh.hospital_id = p.p_hospital_id
            WHERE ds.discharge_id = :dischargeId
            """;

    /** The "Medication on Discharge" subreport query (ip_discharge_medication). */
    private static final String MEDICATION_SQL = """
            SELECT
                idm.medicine_name,
                idm.dosage,
                idm.frequency,
                CASE WHEN idm.duration_days IS NOT NULL THEN idm.duration_days || ' Days' END AS duration_days,
                idm.total_doses,
                idm.route,
                idm.instruction
            FROM ip_discharge_medication idm
            WHERE idm.inpatient_id = :inPatientId
            """;

    // column positions in DISCHARGE_SQL
    private static final int C_INPATIENT_ID = 1, C_IP_NO = 2, C_PATIENT = 3, C_UHID = 4, C_ADMIT = 6, C_DISCHARGE = 7,
            C_CONSULTANT = 8, C_WARD_BED = 9, C_DIAGNOSIS = 10, C_COMPLAINTS = 11, C_HPI = 12, C_PAST = 13,
            C_EXAM = 14, C_PROCEDURE = 15, C_COURSE = 16, C_CONDITION = 17, C_MEDS = 18, C_ADVICE = 19,
            C_FOLLOW_UP = 20, C_INVESTIGATION = 21, C_TREATMENT = 22, C_DISCHARGED_TO = 23,
            C_REFERRED = 24, C_REASON = 25, C_GENDER = 26,
            C_DOB = 27, C_HOSPITAL = 28;

    @PersistenceContext
    private EntityManager em;

    /** Generates the same discharge summary PDF that the HIMS prints; attached to the bundle as a DocumentReference. */
    @Autowired
    private ClinicalReportPdfGenerator pdfGenerator;

    /**
     * @param dischargeId ip_discharge_summary.discharge_id
     * @return the bundle as JSON, or null when the discharge summary does not exist.
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public String buildJson(Long dischargeId) {

        List<Object[]> rows = em.createNativeQuery(DISCHARGE_SQL)
                .setParameter("dischargeId", dischargeId)
                .getResultList();
        if (rows.isEmpty()) return null;
        Object[] r = rows.get(0);

        // the medicines and the PDF belong to the inpatient of this discharge summary
        Long inpatientId = ((Number) r[C_INPATIENT_ID]).longValue();

        Date admitted = toDate(r[C_ADMIT]);
        Date discharged = toDate(r[C_DISCHARGE]);
        Date when = discharged != null ? discharged : new Date();

        Bundle bundle = new Bundle();
        bundle.setId(UUID.randomUUID().toString());
        bundle.getMeta().addProfile(PROFILE + "DocumentBundle");
        bundle.getMeta().setVersionId("1");
        bundle.getMeta().setLastUpdated(new Date());
        bundle.setType(Bundle.BundleType.DOCUMENT);
        bundle.setTimestamp(new Date());
        bundle.getIdentifier().setSystem("https://hims.local/bundle").setValue("IPD-" + dischargeId);

        Composition comp = new Composition();                 // must be the first entry
        add(bundle, comp);

        Reference patientRef = add(bundle, patient(r));
        Reference docRef = add(bundle, practitioner(text(r[C_CONSULTANT])));
        Reference orgRef = has(r[C_HOSPITAL])
                ? add(bundle, organization(text(r[C_HOSPITAL])))
                : null;
        Reference encRef = add(bundle, encounter(r, patientRef, admitted, discharged));

        comp.getMeta().addProfile(PROFILE + "DischargeSummaryRecord");
        comp.setStatus(Composition.CompositionStatus.FINAL);
        comp.setType(new CodeableConcept()
                .addCoding(new Coding(SNOMED, "373942005", "Discharge summary"))
                .setText("Discharge summary"));
        comp.setTitle("Discharge Summary");
        comp.setDate(when);
        comp.setSubject(patientRef);
        comp.setEncounter(encRef);
        comp.addAuthor(docRef);
        if (orgRef != null) comp.setCustodian(orgRef);

        // ---- sections, in the order of the printed report ----

        // Final diagnosis: "Primary Diagnosis: x" / "Secondary Diagnosis: y" -> one Condition per line
        if (has(r[C_DIAGNOSIS])) {
            List<Reference> refs = new ArrayList<>();
            for (String line : lines(text(r[C_DIAGNOSIS]))) {
                refs.add(add(bundle, condition(line, patientRef, encRef, when)));
            }
            section(comp, LOINC, "11535-2", "Hospital discharge Dx Narrative", "Final Diagnosis", refs);
        }

        singleCondition(bundle, comp, r[C_COMPLAINTS], SNOMED, "422843007", "Chief complaint section",
                "Present Complaints", patientRef, encRef, when);
        singleCondition(bundle, comp, r[C_HPI], LOINC, "10164-2", "History of Present illness Narrative",
                "History of present illness", patientRef, encRef, when);
        singleCondition(bundle, comp, r[C_PAST], SNOMED, "371529009", "History and physical report",
                "Personal / Past History", patientRef, encRef, when);

        note(bundle, comp, r[C_EXAM], SNOMED, "425044008", "Physical exam section",
                "On Examination", patientRef, encRef, when);

        if (has(r[C_PROCEDURE])) {
            Procedure p = new Procedure();
            p.getMeta().addProfile(PROFILE + "Procedure");
            p.setStatus(Procedure.ProcedureStatus.COMPLETED);
            p.setCode(new CodeableConcept().setText(text(r[C_PROCEDURE])));
            p.setSubject(patientRef);
            p.setEncounter(encRef);
            p.setPerformed(new DateTimeType(when));
            setNarrative(p, "Procedure: " + text(r[C_PROCEDURE]));
            section(comp, SNOMED, "371525003", "Clinical procedure report", "Procedure Detail / Operative Notes",
                    List.of(add(bundle, p)));
        }

        note(bundle, comp, r[C_COURSE], LOINC, "8648-8", "Hospital course Narrative",
                "Course of Hospital Stay", patientRef, encRef, when);
        note(bundle, comp, r[C_INVESTIGATION], null, null, null,
                "Investigation Summary", patientRef, encRef, when);
        note(bundle, comp, r[C_TREATMENT], null, null, null,
                "Treatment Summary", patientRef, encRef, when);
        note(bundle, comp, r[C_CONDITION], null, null, null,
                "Condition on Discharge", patientRef, encRef, when);

        // Medication on discharge
        List<Reference> medRefs = new ArrayList<>();
        List<Map<String, String>> meds = dischargeMedicines(inpatientId);
        if (meds.isEmpty()) meds = medicines(text(r[C_MEDS]));      // old column, only as a fallback
        for (Map<String, String> m : meds) {
            medRefs.add(add(bundle, medicationRequest(m, patientRef, docRef, when)));
        }
        if (!medRefs.isEmpty()) {
            section(comp, SNOMED, "721912009", "Medication summary document", "Medication on Discharge", medRefs);
        }

        note(bundle, comp, r[C_ADVICE], LOINC, "8653-8", "Hospital Discharge instructions Narrative",
                "Advice on Discharge", patientRef, encRef, when);
        note(bundle, comp, r[C_FOLLOW_UP], SNOMED, "390906007", "Follow-up encounter",
                "Follow up Advice", patientRef, encRef, when);

        // ---- discharge summary PDF, sent along with the structured data ----
        // Generated with the inpatient id. If it cannot be generated, the bundle is still sent without it.
        byte[] summaryPdf = null;
        try {
            byte[] pdf = pdfGenerator.ipDischargeSummaryPdf(inpatientId);
            if (pdf != null && pdf.length > 0) summaryPdf = pdf;
        } catch (Exception e) {
            log.warn("Discharge summary PDF could not be generated for inpatient {}; sending bundle without it",
                    inpatientId, e);
        }
        if (summaryPdf != null) {
            Reference pdfRef = add(bundle, dischargeSummaryDocument(summaryPdf, patientRef, docRef, when));
            // IG section "DocumentReference": code 373942005 "Discharge summary", entries are DocumentReference
            section(comp, SNOMED, "373942005", "Discharge summary", "Discharge summary document",
                    List.of(pdfRef));
        }

        setNarrative(comp, "Discharge Summary. Patient: " + orElse(text(r[C_PATIENT]), "")
                + ". IP No: " + orElse(text(r[C_IP_NO]), "") + ". Status: Final.");

        return FHIR.newJsonParser().setPrettyPrint(false).encodeResourceToString(bundle);
    }

    // ---------------- sections ----------------

    /** A text field that becomes one Condition (complaints, history). */
    private void singleCondition(Bundle bundle, Composition comp, Object value, String system, String code,
                                 String display, String title, Reference patientRef, Reference encRef, Date when) {
        if (!has(value)) return;
        Reference ref = add(bundle, condition(text(value), patientRef, encRef, when));
        section(comp, system, code, display, title, List.of(ref));
    }

    /** A text field that becomes one Observation with a string value (findings, course, advice ...). */
    private void note(Bundle bundle, Composition comp, Object value, String system, String code, String display,
                      String title, Reference patientRef, Reference encRef, Date when) {
        if (!has(value)) return;
        String body = text(value);

        Observation o = new Observation();
        o.getMeta().addProfile(PROFILE + "Observation");
        o.setStatus(Observation.ObservationStatus.FINAL);
        o.setCode(new CodeableConcept().setText(title));
        o.setSubject(patientRef);
        o.setEncounter(encRef);
        o.setEffective(new DateTimeType(when));
        o.setValue(new StringType(body));
        setNarrative(o, title + ": " + body);

        section(comp, system, code, display, title, List.of(add(bundle, o)));
    }

    private void section(Composition comp, String system, String code, String display, String title,
                         List<Reference> entries) {
        Composition.SectionComponent s = comp.addSection();
        s.setTitle(title);
        CodeableConcept cc = new CodeableConcept().setText(title);
        if (system != null) cc.addCoding(new Coding(system, code, display));
        s.setCode(cc);
        entries.forEach(s::addEntry);
    }

    private Condition condition(String body, Reference patientRef, Reference encRef, Date when) {
        Condition c = new Condition();
        c.getMeta().addProfile(PROFILE + "Condition");
        c.setCode(new CodeableConcept().setText(body));
        c.setSubject(patientRef);
        c.setEncounter(encRef);
        c.setRecordedDate(when);
        setNarrative(c, "Condition: " + body);
        return c;
    }

    /** The discharge summary PDF as a DocumentReference (section "Discharge summary"). */
    private DocumentReference dischargeSummaryDocument(
            byte[] pdf, Reference patientRef, Reference author, Date when) {

        DocumentReference d = new DocumentReference();
        d.getMeta().addProfile(PROFILE + "DocumentReference");
        d.setStatus(Enumerations.DocumentReferenceStatus.CURRENT);
        d.setType(new CodeableConcept()
                .addCoding(new Coding(SNOMED, "373942005", "Discharge summary"))
                .setText("Discharge summary"));
        d.setSubject(patientRef);
        d.setDate(when);
        d.addAuthor(author);
        d.setDescription("Discharge summary");

        // base64 PDF inside the bundle (the profile requires the content type and the inline data)
        d.addContent().setAttachment(new Attachment()
                .setContentType("application/pdf")
                .setLanguage("en")
                .setData(pdf)
                .setSize(pdf.length)
                .setTitle("Discharge Summary")
                .setCreation(when));

        setNarrative(d, "Discharge summary (PDF)");
        return d;
    }

    // ---------------- medication on discharge ----------------

    /** Medicines of the discharge, from ip_discharge_medication; same keys that medicationRequest() reads. */
    @SuppressWarnings("unchecked")
    private List<Map<String, String>> dischargeMedicines(Long inpatientId) {
        List<Object[]> rows = em.createNativeQuery(MEDICATION_SQL)
                .setParameter("inPatientId", inpatientId)
                .getResultList();

        List<Map<String, String>> list = new ArrayList<>();
        for (Object[] m : rows) {
            Map<String, String> x = new HashMap<>();
            x.put("name", cell(m[0]));
            x.put("dosage", cell(m[1]));
            x.put("frequency", cell(m[2]));
            x.put("duration", cell(m[3]));
            x.put("total", cell(m[4]));
            x.put("route", cell(m[5]));
            x.put("instruction", cell(m[6]));
            if (notBlank(x.get("name"))) list.add(x);
        }
        return list;
    }

    /** Numbers without trailing zeros (1.00 -> 1), everything else as plain text. */
    private String cell(Object o) {
        if (o instanceof BigDecimal b) return b.stripTrailingZeros().toPlainString();
        return text(o);
    }

    /**
     * ip_discharge_summary.discharge_medications is read as a JSON array of medicines
     * (name, dosage, frequency, duration, total, route, instruction - key names are matched loosely).
     * When it is plain text, every line becomes one medicine.
     */
    private List<Map<String, String>> medicines(String raw) {
        List<Map<String, String>> list = new ArrayList<>();
        if (!notBlank(raw)) return list;

        String t = raw.trim();
        if (t.startsWith("[")) {
            try {
                JsonNode arr = JSON.readTree(t);
                for (JsonNode n : arr) {
                    if (!n.isObject()) continue;
                    Map<String, String> m = new HashMap<>();
                    m.put("name", pick(n, "medicinename", "name", "itemname", "medicine", "nomenclature", "drugname"));
                    m.put("dosage", pick(n, "dosage", "dose"));
                    m.put("frequency", pick(n, "frequency", "frequencyname", "freq"));
                    m.put("duration", pick(n, "duration", "days", "noofdays"));
                    m.put("total", pick(n, "total", "totalqty", "totalquantity", "quantity", "qty"));
                    m.put("route", pick(n, "route", "routename"));
                    m.put("instruction", pick(n, "instruction", "instructions", "remarks"));
                    if (notBlank(m.get("name"))) list.add(m);
                }
                return list;
            } catch (Exception ignored) { /* not JSON: fall through to plain text */ }
        }
        for (String line : lines(htmlToText(raw))) {
            Map<String, String> m = new HashMap<>();
            m.put("name", line);
            list.add(m);
        }
        return list;
    }

    private String pick(JsonNode n, String... keys) {
        Set<String> wanted = new HashSet<>(Arrays.asList(keys));
        Iterator<Map.Entry<String, JsonNode>> it = n.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            if (wanted.contains(e.getKey().toLowerCase().replace("_", "")) && !e.getValue().isNull()) {
                String v = e.getValue().asText().trim();
                if (!v.isEmpty()) return v;
            }
        }
        return null;
    }

    private MedicationRequest medicationRequest(Map<String, String> m, Reference patientRef, Reference docRef, Date when) {
        MedicationRequest mr = new MedicationRequest();
        mr.getMeta().addProfile(PROFILE + "MedicationRequest");
        mr.setStatus(MedicationRequest.MedicationRequestStatus.ACTIVE);
        mr.setIntent(MedicationRequest.MedicationRequestIntent.ORDER);
        mr.setSubject(patientRef);
        mr.setAuthoredOn(when);
        mr.setRequester(docRef);
        mr.setMedication(new CodeableConcept().setText(m.get("name")));

        String dosage = m.get("dosage"), freq = m.get("frequency"), duration = m.get("duration"),
                total = m.get("total"), route = m.get("route"), instruction = m.get("instruction");

        String doseText = java.util.stream.Stream.of(dosage, freq, duration,
                        notBlank(total) ? "Total: " + total : null, route, instruction)
                .filter(this::notBlank).collect(Collectors.joining(", "));

        Dosage d = new Dosage();
        if (notBlank(doseText)) d.setText(doseText);
        if (notBlank(freq)) {
            d.getTiming().getCode().setText(freq);                          // e.g. 1-0-1
            int perDay = dosesPerDay(freq);
            if (perDay > 0) {
                d.getTiming().getRepeat().setFrequency(perDay);
                d.getTiming().getRepeat().setPeriod(BigDecimal.ONE);
                d.getTiming().getRepeat().setPeriodUnit(Timing.UnitsOfTime.D);
            }
        }
        Duration dur = duration(duration);
        if (dur != null) d.getTiming().getRepeat().setBounds(dur);
        if (notBlank(route)) d.setRoute(new CodeableConcept().setText(route));
        BigDecimal doseNum = number(dosage);
        if (doseNum != null) d.addDoseAndRate().setDose(new Quantity().setValue(doseNum));
        if (notBlank(instruction)) d.setPatientInstruction(instruction);
        if (d.hasText() || d.hasTiming() || d.hasRoute()) mr.addDosageInstruction(d);

        BigDecimal totalNum = number(total);
        if (totalNum != null) mr.getDispenseRequest().setQuantity(new Quantity().setValue(totalNum));

        setNarrative(mr, "Medication on discharge: " + m.get("name") + (notBlank(doseText) ? ". " + doseText : ""));
        return mr;
    }

    /** "5 Days" -> 5 d, "2 Weeks" -> 2 wk, "1 Month" -> 1 mo; a bare number is taken as days. */
    private Duration duration(String text) {
        if (!notBlank(text)) return null;
        Matcher m = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*([a-zA-Z]*)").matcher(text.trim());
        if (!m.find()) return null;
        String u = m.group(2).toLowerCase();
        String code = u.startsWith("w") ? "wk" : u.startsWith("m") ? "mo" : "d";
        Duration d = new Duration();
        d.setValue(new BigDecimal(m.group(1)));
        d.setUnit(code.equals("wk") ? "week" : code.equals("mo") ? "month" : "day");
        d.setSystem(UCUM);
        d.setCode(code);
        return d;
    }

    /** "1-0-1" -> 2, "1-1-1" -> 3; -1 when the frequency is not in that dash format. */
    private int dosesPerDay(String freq) {
        if (!freq.trim().matches("^\\d+(\\s*-\\s*\\d+)+$")) return -1;
        int sum = 0;
        for (String part : freq.split("-")) sum += Integer.parseInt(part.trim());
        return sum;
    }

    // ---------------- shared resources ----------------

    private Patient patient(Object[] r) {
        Patient p = new Patient();
        p.getMeta().addProfile(PROFILE + "Patient");
        if (has(r[C_UHID])) {
            p.addIdentifier()
                    .setType(new CodeableConcept().addCoding(new Coding(
                            "http://terminology.hl7.org/CodeSystem/v2-0203", "MR", "Medical record number")))
                    .setSystem("https://hims.local/uhid")
                    .setValue(text(r[C_UHID]));
        }
        p.addName().setText(orElse(text(r[C_PATIENT]), "Patient"));
        String g = text(r[C_GENDER]);
        p.setGender("M".equalsIgnoreCase(g) ? Enumerations.AdministrativeGender.MALE
                : "F".equalsIgnoreCase(g) ? Enumerations.AdministrativeGender.FEMALE
                : g == null ? Enumerations.AdministrativeGender.UNKNOWN
                : Enumerations.AdministrativeGender.OTHER);
        Date dob = toDate(r[C_DOB]);
        if (dob != null) p.setBirthDate(dob);
        setNarrative(p, "Patient: " + p.getNameFirstRep().getText());
        return p;
    }

    private Practitioner practitioner(String name) {
        Practitioner p = new Practitioner();
        p.getMeta().addProfile(PROFILE + "Practitioner");
        p.addName().setText(orElse(name, "Consultant"));
        setNarrative(p, "Practitioner: " + p.getNameFirstRep().getText());
        return p;
    }

    /** The hospital (shown as the clinic name in PHR apps); set as the Composition custodian. */
    private Organization organization(String name) {
        Organization o = new Organization();
        o.getMeta().addProfile(PROFILE + "Organization");
        o.setName(name);
        setNarrative(o, "Organization: " + name);
        return o;
    }

    private Encounter encounter(Object[] r, Reference patientRef, Date admitted, Date discharged) {
        Encounter e = new Encounter();
        e.getMeta().addProfile(PROFILE + "Encounter");
        e.setStatus(Encounter.EncounterStatus.FINISHED);
        e.setClass_(new Coding("http://terminology.hl7.org/CodeSystem/v3-ActCode", "IMP", "inpatient encounter"));
        e.setSubject(patientRef);
        if (has(r[C_IP_NO])) {
            e.addIdentifier().setSystem("https://hims.local/ip-no").setValue(text(r[C_IP_NO]));
        }
        if (admitted != null) e.getPeriod().setStart(admitted);
        if (discharged != null) e.getPeriod().setEnd(discharged);

        // discharge reason / destination
        String disposition = java.util.stream.Stream.of(
                        has(r[C_REASON]) ? "Reason: " + text(r[C_REASON]) : null,
                        has(r[C_DISCHARGED_TO]) ? "Discharged to: " + text(r[C_DISCHARGED_TO]) : null,
                        has(r[C_REFERRED]) ? "Referred hospital: " + text(r[C_REFERRED]) : null)
                .filter(this::notBlank).collect(Collectors.joining("; "));
        if (notBlank(disposition)) {
            e.getHospitalization().setDischargeDisposition(new CodeableConcept().setText(disposition));
        }
        String ward = text(r[C_WARD_BED]);
        setNarrative(e, "Inpatient encounter" + (notBlank(ward) ? ". Ward / Bed: " + ward : "")
                + (notBlank(disposition) ? ". " + disposition : ""));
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

    /** Timestamp / LocalDateTime / Instant / OffsetDateTime / Date -> Date; null when empty. */
    private Date toDate(Object o) {
        if (o == null) return null;
        if (o instanceof Date d) return new Date(d.getTime());               // java.util.Date, java.sql.Date and java.sql.Timestamp
        if (o instanceof LocalDateTime t) return Date.from(t.atZone(ZoneId.systemDefault()).toInstant());
        if (o instanceof OffsetDateTime t) return Date.from(t.toInstant());
        if (o instanceof java.time.Instant t) return Date.from(t);
        if (o instanceof java.time.LocalDate t)                              // date-only columns such as p_dob
            return Date.from(t.atStartOfDay(ZoneId.systemDefault()).toInstant());
        return null;
    }

    /** Field text with editor HTML converted to plain text; null when empty. */
    private String text(Object o) {
        if (o == null) return null;
        String s = o.toString().trim();
        if (s.isEmpty()) return null;
        if (Pattern.compile("<\\s*/?\\s*[a-zA-Z][^>]*>").matcher(s).find()) s = htmlToText(s);
        return s.isEmpty() ? null : s;
    }

    private boolean has(Object o) { return text(o) != null; }

    private List<String> lines(String s) {
        if (s == null) return List.of();
        return Arrays.stream(s.split("\\R")).map(String::trim).filter(x -> !x.isEmpty()).collect(Collectors.toList());
    }

    /** HTML from the editor -> readable plain text (headings become "Heading:", paragraphs become lines). */
    private String htmlToText(String html) {
        String t = html;
        t = t.replaceAll("(?is)<(h[1-6])[^>]*>(.*?)</\\1>", "\n$2:\n");
        t = t.replaceAll("(?is)<p[^>]*>\\s*<(?:strong|b)>(.*?)</(?:strong|b)>\\s*</p>", "\n$1:\n");
        t = t.replaceAll("(?i)<br\\s*/?>", "\n");
        t = t.replaceAll("(?i)<li[^>]*>", "\n- ");
        t = t.replaceAll("(?i)</(p|div|li|tr|ul|ol|table)>", "\n");
        t = t.replaceAll("(?s)<[^>]+>", "");
        t = t.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
        t = Arrays.stream(t.split("\n")).map(String::strip).collect(Collectors.joining("\n"));
        t = t.replaceAll("\n{3,}", "\n\n").replaceAll(":\\s*:", ":");
        return t.strip();
    }

    private BigDecimal number(String s) {
        if (!notBlank(s)) return null;
        try { return new BigDecimal(s.trim()); } catch (NumberFormatException e) { return null; }
    }

    private String orElse(String s, String fallback) { return notBlank(s) ? s : fallback; }

    private boolean notBlank(String s) { return s != null && !s.isBlank(); }

    private String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br/>");
    }
}