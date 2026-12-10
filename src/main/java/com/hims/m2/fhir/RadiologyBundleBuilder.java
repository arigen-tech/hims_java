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

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Builds the ABDM Diagnostic report bundle for the radiology reports of one radiology order (rad_orderhd).
 *
 * Every investigation of the order whose report is final (rad_orderdt.report_status = 'y') becomes one
 * DiagnosticReport, and all of them are merged into a single bundle. The report text is stored as HTML in
 * rad_study_report.report_desc; it is sent as readable plain text (headings, paragraphs and bullet lines).
 */
@Service
public class RadiologyBundleBuilder {

    private static final FhirContext FHIR = FhirContext.forR4();
    private static final String PROFILE = "https://nrces.in/ndhm/fhir/r4/StructureDefinition/";
    private static final String SNOMED = "http://snomed.info/sct";
    private static final String LOINC = "http://loinc.org";
    private static final Pattern LOINC_CODE = Pattern.compile("^\\d{1,8}-\\d$");
    private static final DateTimeFormatter SLIP_DATE = new DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("dd/MM/yyyy hh:mm a")
            .toFormatter(Locale.ENGLISH);

    /**
     * Your single-report query, run for every report of the order. Added columns (at the end): gender_code,
     * order_accession_no, rad_orderdt_id and loinc_code.
     */
    private static final String RAD_SQL = """
            SELECT
                mh.hospital_name,
                p.uhid_no AS patient_id,
                CONCAT(p.p_fn, ' ', p.p_ln) AS patient_name,
                CONCAT(p.p_age, '/', mg.gender_name) AS age_gender,
                TO_CHAR(hd.order_time, 'dd/MM/yyyy hh12:mi am') AS order_date_time,
                TO_CHAR(dt.study_date, 'dd/MM/yyyy hh12:mi am') AS study_date_time,
                TO_CHAR(dt.report_date, 'dd/MM/yyyy hh12:mi am') AS report_date_time,
                dmi.investigation_name,
                rsr.report_desc AS description,
                CONCAT(me.emp_fn, ' ', COALESCE(me.emp_mn, ''), ' ', me.emp_ln) AS doc_name,
                me.qualification,
                me.medical_registration_no,
                mg.gender_code,
                dt.order_accession_no,
                dt.rad_orderdt_id,
                dmi.loinc_code
            FROM rad_orderdt dt
            LEFT JOIN rad_study_report rsr ON dt.rad_orderdt_id = rsr.rad_orderdt_id
            LEFT JOIN users u ON rsr.createdby = u.user_id
            LEFT JOIN mas_employee me ON u.employee_id = me.emp_id
            LEFT JOIN rad_orderhd hd ON dt.rad_orderhd_id = hd.rad_orderhd_id
            LEFT JOIN dg_mas_investigation dmi ON dt.investigation_id = dmi.investigation_id
            LEFT JOIN patient p ON hd.patient_id = p.patient_id
            LEFT JOIN mas_gender mg ON p.p_gender_id = mg.id
            LEFT JOIN mas_hospital mh ON hd.hospital_id = mh.hospital_id
            WHERE hd.rad_orderhd_id = :orderHdId
              AND LOWER(hd.report_status) = 'y'
              AND LOWER(dt.report_status) = 'y'
            ORDER BY dt.rad_orderdt_id
            """;

    // column positions in RAD_SQL
    private static final int C_HOSPITAL = 0, C_UHID = 1, C_PATIENT = 2, C_ORDER_DT = 4, C_STUDY_DT = 5,
            C_REPORT_DT = 6, C_INVESTIGATION = 7, C_DESC = 8, C_DOCTOR = 9, C_QUALIFICATION = 10,
            C_REG_NO = 11, C_GENDER = 12, C_ACCESSION = 13, C_DT_ID = 14, C_LOINC = 15;

    private static final Logger log = LoggerFactory.getLogger(RadiologyBundleBuilder.class);

    @PersistenceContext
    private EntityManager em;

    /** Generates the radiology report PDF of one investigation (rad_orderdt); attached to its DiagnosticReport. */
    @Autowired
    private ClinicalReportPdfGenerator pdfGenerator;

    /**
     * @param radOrderHdId rad_orderhd.rad_orderhd_id
     * @return the bundle as JSON, or null when the order has no final report.
     */
    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    public String buildJson(Long radOrderHdId) {

        List<Object[]> raw = em.createNativeQuery(RAD_SQL)
                .setParameter("orderHdId", radOrderHdId)
                .getResultList();

        // one row per investigation
        Map<String, Object[]> byInvestigation = new LinkedHashMap<>();
        for (Object[] row : raw) byInvestigation.putIfAbsent(String.valueOf(row[C_DT_ID]), row);
        if (byInvestigation.isEmpty()) return null;

        Object[] first = byInvestigation.values().iterator().next();

        Bundle bundle = new Bundle();
        bundle.setId(UUID.randomUUID().toString());
        bundle.getMeta().addProfile(PROFILE + "DocumentBundle");
        bundle.getMeta().setVersionId("1");
        bundle.getMeta().setLastUpdated(new Date());
        bundle.setType(Bundle.BundleType.DOCUMENT);
        bundle.setTimestamp(new Date());
        bundle.getIdentifier().setSystem("https://hims.local/bundle").setValue("RAD-" + radOrderHdId);

        Composition comp = new Composition();                 // must be the first entry
        add(bundle, comp);

        Reference patientRef = add(bundle, patient(first));
        Reference orgRef = add(bundle, organization(orElse(str(first[C_HOSPITAL]), "Hospital")));

        // practitioners are shared when the same doctor wrote several reports
        Map<String, Reference> doctors = new LinkedHashMap<>();
        List<Reference> reportRefs = new ArrayList<>();
        Date latest = null;

        for (Object[] row : byInvestigation.values()) {

            Reference docRef = null;
            String docName = clean(str(row[C_DOCTOR]));
            if (notBlank(docName)) {
                String key = docName + "|" + orElse(str(row[C_REG_NO]), "");
                docRef = doctors.get(key);
                if (docRef == null) {
                    docRef = add(bundle, practitioner(docName, str(row[C_QUALIFICATION]), str(row[C_REG_NO])));
                    doctors.put(key, docRef);
                }
            }

            // PDF of this investigation's report, generated with its rad_orderdt_id;
            // if it cannot be generated the report is still sent without it
            byte[] reportPdf = null;
            try {
                byte[] pdf = pdfGenerator.radiologyReportPdf(Long.valueOf(String.valueOf(row[C_DT_ID])));
                if (pdf != null && pdf.length > 0) reportPdf = pdf;
            } catch (Exception e) {
                log.warn("Radiology report PDF could not be generated for rad_orderdt {}; sending without it",
                        row[C_DT_ID], e);
            }

            org.hl7.fhir.r4.model.DiagnosticReport r = report(row, patientRef, orgRef, docRef, reportPdf);
            Date issued = r.getIssued();
            if (issued != null && (latest == null || issued.after(latest))) latest = issued;
            reportRefs.add(add(bundle, r));
        }

        comp.getMeta().addProfile(PROFILE + "DiagnosticReportRecord");
        comp.setStatus(Composition.CompositionStatus.FINAL);
        comp.setType(new CodeableConcept()
                .addCoding(new Coding(SNOMED, "721981007", "Diagnostic studies report"))
                .setText("Radiology Report"));
        comp.setTitle("Radiology Report");
        comp.setDate(latest != null ? latest : new Date());
        comp.setSubject(patientRef);
        comp.addAuthor(orgRef);
        comp.setCustodian(orgRef);

        Composition.SectionComponent sec = comp.addSection();
        sec.setTitle("Radiology reports");
        sec.setCode(new CodeableConcept().addCoding(new Coding(SNOMED, "721981007", "Diagnostic studies report")));
        reportRefs.forEach(sec::addEntry);

        setNarrative(comp, "Radiology Report. Patient: " + orElse(str(first[C_PATIENT]), "") + ". Status: Final.");

        return FHIR.newJsonParser().setPrettyPrint(false).encodeResourceToString(bundle);
    }

    // ---------------- DiagnosticReport ----------------

    private org.hl7.fhir.r4.model.DiagnosticReport report(
            Object[] row, Reference patientRef, Reference orgRef, Reference docRef, byte[] reportPdf) {

        org.hl7.fhir.r4.model.DiagnosticReport r = new org.hl7.fhir.r4.model.DiagnosticReport();
        r.getMeta().addProfile(PROFILE + "DiagnosticReportImaging");
        r.setStatus(org.hl7.fhir.r4.model.DiagnosticReport.DiagnosticReportStatus.FINAL);
        r.addCategory(new CodeableConcept().addCoding(new Coding(
                "http://terminology.hl7.org/CodeSystem/v2-0074", "RAD", "Radiology")));

        String name = orElse(str(row[C_INVESTIGATION]), "Radiology report");
        CodeableConcept code = new CodeableConcept().setText(name);
        String loinc = str(row[C_LOINC]);
        if (loinc != null && LOINC_CODE.matcher(loinc).matches()) code.addCoding(new Coding(LOINC, loinc, name));
        r.setCode(code);

        if (notBlank(str(row[C_ACCESSION]))) {
            r.addIdentifier()
                    .setSystem("https://hims.local/accession-no")
                    .setValue(str(row[C_ACCESSION]));
        }

        r.setSubject(patientRef);

        Date reportDate = parse(str(row[C_REPORT_DT]));
        Date studyDate = parse(str(row[C_STUDY_DT]));
        Date orderDate = parse(str(row[C_ORDER_DT]));
        Date effective = studyDate != null ? studyDate : reportDate != null ? reportDate
                : orderDate != null ? orderDate : new Date();
        r.setEffective(new DateTimeType(effective));
        r.setIssued(reportDate != null ? reportDate : effective);

        r.addPerformer(orgRef);
        if (docRef != null) {
            r.addPerformer(docRef);
            r.addResultsInterpreter(docRef);
        }

        // the report PDF, sent along with the structured data (base64 in DiagnosticReport.presentedForm)
        if (reportPdf != null) {
            r.addPresentedForm(new Attachment()
                    .setContentType("application/pdf")
                    .setLanguage("en")
                    .setData(reportPdf)
                    .setSize(reportPdf.length)
                    // .setTitle("Radiology Report")      // CHANGED 3: was a fixed title for every PDF
                    .setTitle(name)                       // CHANGED 3: the investigation name, e.g. "USG Abdomen"
                    .setCreation(r.getIssued()));
        }

        // the report is HTML (CKEditor); sent as readable plain text
        String text = notBlank(str(row[C_DESC])) ? htmlToText(str(row[C_DESC])) : null;
        if (notBlank(text)) r.setConclusion(text);

        StringBuilder sb = new StringBuilder("<div xmlns=\"http://www.w3.org/1999/xhtml\">");
        sb.append("<p><b>").append(escape(name)).append("</b></p>");
        if (notBlank(text)) {
            for (String line : text.split("\n")) if (!line.isBlank()) sb.append("<p>").append(escape(line)).append("</p>");
        }
        sb.append("</div>");
        r.getText().setStatus(Narrative.NarrativeStatus.GENERATED).setDivAsString(sb.toString());
        return r;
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
        r.addName().setText(orElse(clean(str(row[C_PATIENT])), "Patient"));
        String g = str(row[C_GENDER]);
        r.setGender("M".equalsIgnoreCase(g) ? Enumerations.AdministrativeGender.MALE
                : "F".equalsIgnoreCase(g) ? Enumerations.AdministrativeGender.FEMALE
                : g == null ? Enumerations.AdministrativeGender.UNKNOWN
                : Enumerations.AdministrativeGender.OTHER);
        setNarrative(r, "Patient: " + r.getNameFirstRep().getText());
        return r;
    }

    private Practitioner practitioner(String name, String qualification, String regNo) {
        Practitioner r = new Practitioner();
        r.getMeta().addProfile(PROFILE + "Practitioner");
        if (notBlank(regNo)) {
            r.addIdentifier()
                    .setType(new CodeableConcept().addCoding(new Coding(
                            "http://terminology.hl7.org/CodeSystem/v2-0203", "MD", "Medical License number")))
                    .setSystem("https://doctor.ndhm.gov.in")
                    .setValue(regNo.trim());
        }
        r.addName().setText(name);
        if (notBlank(qualification)) {
            r.addQualification().setCode(new CodeableConcept().setText(qualification.trim()));
        }
        setNarrative(r, "Practitioner: " + name + (notBlank(qualification) ? ", " + qualification.trim() : ""));
        return r;
    }

    private Organization organization(String name) {
        Organization r = new Organization();
        r.getMeta().addProfile(PROFILE + "Organization");
        r.setName(name);
        setNarrative(r, "Organization: " + name);
        return r;
    }

    // ---------------- helpers ----------------

    /** HTML from the report editor -> readable plain text (headings become "Heading:", paragraphs become lines). */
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

    /** "01/12/2026 03:26 pm" -> Date; null when the text is empty or cannot be read. */
    private Date parse(String text) {
        if (!notBlank(text)) return null;
        try {
            return Date.from(LocalDateTime.parse(text.trim(), SLIP_DATE).atZone(ZoneId.systemDefault()).toInstant());
        } catch (Exception e) {
            return null;
        }
    }

    private String str(Object o) {
        if (o == null) return null;
        String s = o.toString().trim();
        return s.isEmpty() ? null : s;
    }

    /** collapses the double spaces left by CONCAT with an empty middle name */
    private String clean(String s) { return s == null ? null : s.replaceAll("\\s+", " ").trim(); }

    private String orElse(String s, String fallback) { return notBlank(s) ? s : fallback; }

    private boolean notBlank(String s) { return s != null && !s.isBlank(); }

    private String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br/>");
    }
}