package com.hims.m2.fhir;

import ca.uhn.fhir.context.FhirContext;
import com.hims.entity.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hl7.fhir.r4.model.*;
import org.hl7.fhir.r4.model.Patient;
import com.hims.m2.util.ClinicalReportPdfGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds the ABDM DiagnosticReport document bundle (verified lab results) for one lab order (dg_orderhd).
 * Results are found through dg_result_entry_header.orderhd_id, so it works for any order,
 * whether it belongs to the OPD visit or to a separate lab-only visit.
 *
 * Each Observation carries: LOINC code (sub-investigation first, else investigation), numeric value + unit
 * (UCUM when known), structured reference range (low/high + text), HL7 interpretation flag, remarks, and a
 * narrative that shows "name value unit (Ref: range) flag" so PHR apps that render the narrative show everything.
 * Each DiagnosticReport carries a narrative table of all its results and the lab interpretation as conclusion.
 */
@Service
public class DiagnosticReportBundleBuilder {

    private static final FhirContext FHIR = FhirContext.forR4();
    private static final String PROFILE = "https://nrces.in/ndhm/fhir/r4/StructureDefinition/";
    private static final String SNOMED = "http://snomed.info/sct";
    private static final String LOINC = "http://loinc.org";
    private static final String UCUM_SYSTEM = "http://unitsofmeasure.org";
    private static final String INTERP_SYSTEM = "http://terminology.hl7.org/CodeSystem/v3-ObservationInterpretation";

    private static final String NUM = "(-?(?:\\d+(?:\\.\\d+)?|\\.\\d+))";
    /** "5", ".5", "-1.2", ">=90", "<0.5" (a leading comparator is allowed). */
    private static final Pattern NUMBER = Pattern.compile("^(<=|>=|<|>)?\\s*" + NUM + "$");
    /** "15 - 40", ".6 - 1.2". */
    private static final Pattern RANGE = Pattern.compile("^" + NUM + "\\s*(?:-|to)\\s*" + NUM + "$",
            Pattern.CASE_INSENSITIVE);
    /** ">=90", "<5", "≥ 3". */
    private static final Pattern OPEN_RANGE = Pattern.compile("^(>=|<=|>|<|\u2265|\u2264)\\s*" + NUM + "$");
    /** Valid LOINC code shape, e.g. 789-8, 24362-6. Anything else is not sent. */
    private static final Pattern HTML_TAG = Pattern.compile("<\\s*/?\\s*[a-zA-Z][^>]*>");
    private static final Pattern LOINC_CODE = Pattern.compile("^\\d{1,8}-\\d$");

    /** Lab unit text (lower case) -> valid UCUM code. Units not listed keep their text only, so no invalid UCUM is sent. */
    private static final Map<String, String> UCUM = Map.ofEntries(
            Map.entry("mg/dl", "mg/dL"), Map.entry("g/dl", "g/dL"), Map.entry("%", "%"),
            Map.entry("mmol/l", "mmol/L"), Map.entry("u/l", "U/L"), Map.entry("iu/l", "[IU]/L"),
            Map.entry("fl", "fL"), Map.entry("pg", "pg"), Map.entry("mm/hr", "mm/h"), Map.entry("mm/h", "mm/h"),
            Map.entry("meq/l", "meq/L"), Map.entry("ng/ml", "ng/mL"), Map.entry("mg/l", "mg/L"),
            Map.entry("g/l", "g/L"), Map.entry("umol/l", "umol/L"), Map.entry("/ul", "/uL"),
            Map.entry("ml/min/1.73m\u00b2", "mL/min/{1.73_m2}"), Map.entry("ml/min/1.73m2", "mL/min/{1.73_m2}"),
            Map.entry("ml/min/1.73 m2", "mL/min/{1.73_m2}"));

    /** HL7 v3 ObservationInterpretation code -> display. */
    private static final Map<String, String> FLAG_DISPLAY = Map.of(
            "H", "High", "L", "Low", "N", "Normal", "HH", "Critical high",
            "LL", "Critical low", "A", "Abnormal", "AA", "Critical abnormal");

    /** Free-text flags that labs sometimes store -> HL7 code. */
    private static final Map<String, String> FLAG_ALIAS = Map.ofEntries(
            Map.entry("HIGH", "H"), Map.entry("LOW", "L"), Map.entry("NORMAL", "N"),
            Map.entry("ABNORMAL", "A"), Map.entry("CRITICAL HIGH", "HH"), Map.entry("CRITICAL LOW", "LL"),
            Map.entry("CRITICAL", "AA"), Map.entry("HI", "H"), Map.entry("LO", "L"));

    @Value("${abdm.m2.hip-id:}")
    private String hipId;

    private static final Logger log = LoggerFactory.getLogger(DiagnosticReportBundleBuilder.class);

    @PersistenceContext
    private EntityManager em;

    /** Generates the same lab report PDF that the HIMS prints; it is attached to the DiagnosticReports. */
    @Autowired
    private ClinicalReportPdfGenerator pdfGenerator;

    /**
     * @param orderHdId dg_orderhd.orderhd_id - the lab order to build the bundle for
     * @return the bundle as JSON, or null when the order has no verified result in the date range.
     */
    @Transactional(readOnly = true)
    public String buildJson(Long orderHdId, Instant from, Instant to) {

        DgOrderHd order = em.createQuery(
                        "select o from DgOrderHd o left join fetch o.visitId vi " +
                                "left join fetch o.patientId p left join fetch p.patientGender " +
                                "where o.id = :id", DgOrderHd.class)
                .setParameter("id", orderHdId)
                .getResultStream().findFirst()
                .orElseThrow(() -> new IllegalStateException("Lab order " + orderHdId + " not found"));

        Visit v = order.getVisitId();                         // may be null for orders without a visit
        com.hims.entity.Patient pat = order.getPatientId() != null ? order.getPatientId()
                : v != null ? v.getPatient() : null;
        if (pat == null) throw new IllegalStateException("Lab order " + orderHdId + " has no patient");

        MasHospital hospital = v != null && v.getHospital() != null ? v.getHospital()
                : order.getHospitalId() != null ? em.find(MasHospital.class, order.getHospitalId()) : null;
        if (hospital == null) throw new IllegalStateException("Lab order " + orderHdId + " has no hospital");

        List<DgResultEntryHeader> headers = em.createQuery(
                        "select h from DgResultEntryHeader h left join fetch h.subChargeCodeId " +
                                "where h.orderHd.id = :id " +
                                "and lower(h.resultStatus) = 'y' order by h.resultDate, h.resultEntryId",
                        DgResultEntryHeader.class)
                .setParameter("id", orderHdId)
                .getResultList();

        ZoneId zone = ZoneId.systemDefault();
        LocalDate fromDate = from == null ? null : from.atZone(zone).toLocalDate();
        LocalDate toDate = to == null ? null : to.atZone(zone).toLocalDate();
        headers = headers.stream()
                .filter(h -> h.getResultDate() == null
                        || ((fromDate == null || !h.getResultDate().isBefore(fromDate))
                        && (toDate == null || !h.getResultDate().isAfter(toDate))))
                .collect(Collectors.toList());

        if (headers.isEmpty()) return null;

        Bundle bundle = new Bundle();
        bundle.setId(UUID.randomUUID().toString());
        bundle.getMeta().addProfile(PROFILE + "DocumentBundle");
        bundle.getMeta().setVersionId("1");
        bundle.getMeta().setLastUpdated(new Date());
        bundle.setType(Bundle.BundleType.DOCUMENT);
        bundle.setTimestamp(new Date());
        bundle.getIdentifier().setSystem("https://hims.local/bundle").setValue("DGR-" + order.getId());

        Composition comp = new Composition();      // must be the first entry
        add(bundle, comp);

        Reference patientRef = add(bundle, patient(pat));
        Reference orgRef = add(bundle, organization(hospital));
        Reference encRef = add(bundle, encounter(v, order, patientRef));

        // lab report PDF for this order; if it cannot be generated the bundle is still sent without it
        byte[] reportPdf = null;
        try {
            byte[] pdf = pdfGenerator.labInvestigationPdf(Math.toIntExact(orderHdId));
            if (pdf != null && pdf.length > 0) reportPdf = pdf;
        } catch (Exception e) {
            log.warn("Lab report PDF could not be generated for order {}; sending bundle without it", orderHdId, e);
        }

        // CHANGED 4: the PDF belongs to the whole order, so the order gets ONE DiagnosticReport carrying it once.
        // Each result-entry header is built exactly as before (without the PDF), then they are merged into one.
        List<org.hl7.fhir.r4.model.DiagnosticReport> parts = new ArrayList<>();
        for (DgResultEntryHeader h : headers) {
            org.hl7.fhir.r4.model.DiagnosticReport rep =
                    report(bundle, h, patientRef, encRef, orgRef, null);
            if (rep != null) parts.add(rep);
        }
        List<Reference> reportRefs = new ArrayList<>();
        if (!parts.isEmpty()) reportRefs.add(add(bundle, mergeReports(parts, reportPdf)));
        if (reportRefs.isEmpty()) return null;     // verified, but no result values yet

        // Previous version (one DiagnosticReport per header, the same PDF attached to each):
        // List<Reference> reportRefs = new ArrayList<>();
        // for (DgResultEntryHeader h : headers) {
        //     org.hl7.fhir.r4.model.DiagnosticReport rep =
        //             report(bundle, h, patientRef, encRef, orgRef, reportPdf);
        //     if (rep != null) reportRefs.add(add(bundle, rep));
        // }
        // if (reportRefs.isEmpty()) return null;     // verified, but no result values yet

        comp.getMeta().addProfile(PROFILE + "DiagnosticReportRecord");
        comp.setStatus(Composition.CompositionStatus.FINAL);
        comp.setType(new CodeableConcept()
                .addCoding(new Coding(SNOMED, "721981007", "Diagnostic studies report"))
                .setText("Diagnostic Report"));
        comp.setTitle("Diagnostic Report");
        comp.setDate(new Date());
        comp.setSubject(patientRef);
        comp.setEncounter(encRef);
        comp.addAuthor(orgRef);
        comp.setCustodian(orgRef);

        Composition.SectionComponent s = comp.addSection();
        s.setTitle("Diagnostic reports");
        s.setCode(new CodeableConcept().addCoding(new Coding(SNOMED, "721981007", "Diagnostic studies report")));
        reportRefs.forEach(s::addEntry);

        setNarrative(comp, "Diagnostic Report. Patient: " + pat.getPatientFn() + ". Status: Final.");

        return FHIR.newJsonParser().setPrettyPrint(false).encodeResourceToString(bundle);
    }

    // ---------------- DiagnosticReport + Observations ----------------

    private org.hl7.fhir.r4.model.DiagnosticReport report(
            Bundle bundle, DgResultEntryHeader h, Reference patientRef, Reference encRef, Reference orgRef,
            byte[] reportPdf) {

        List<DgResultEntryDetail> details = em.createQuery(
                        "select d from DgResultEntryDetail d " +
                                "left join fetch d.investigationId left join fetch d.subInvestigationId " +
                                "left join fetch d.uomId left join fetch d.fixedId left join fetch d.resultFlag " +
                                "where d.resultEntryId.resultEntryId = :rid order by d.resultEntryDetailId",
                        DgResultEntryDetail.class)
                .setParameter("rid", h.getResultEntryId())
                .getResultList();

        Date when = resultDate(h);
        List<Reference> obsRefs = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        Map<Long, DgMasInvestigation> invs = new LinkedHashMap<>();   // distinct investigations in this report
        List<String[]> rows = new ArrayList<>();                      // name, value, unit, ref range, flag (for the table)
        List<String[]> templateRows = new ArrayList<>();              // template (HTML) results: name, plain text
        Map<String, Reference> specimenRefs = new LinkedHashMap<>();  // generated_sample_id -> Specimen

        for (DgResultEntryDetail d : details) {
            String value = notBlank(d.getResult()) ? d.getResult()
                    : d.getFixedId() != null ? d.getFixedId().getFixedValue() : null;
            if (!notBlank(value)) continue;

            DgMasInvestigation inv = d.getInvestigationId();
            DgSubMasInvestigation sub = d.getSubInvestigationId();
            String name = sub != null && notBlank(sub.getSubInvestigationName())
                    ? sub.getSubInvestigationName().trim()
                    : inv != null && notBlank(inv.getInvestigationName()) ? inv.getInvestigationName().trim() : "Result";
            if (inv != null && notBlank(inv.getInvestigationName())) names.add(inv.getInvestigationName().trim());
            if (inv != null && inv.getInvestigationId() != null) invs.putIfAbsent(inv.getInvestigationId(), inv);

            Observation o = new Observation();
            o.getMeta().addProfile(PROFILE + "Observation");
            o.setStatus(Observation.ObservationStatus.FINAL);
            o.addCategory(new CodeableConcept().addCoding(new Coding(
                    "http://terminology.hl7.org/CodeSystem/observation-category", "laboratory", "Laboratory")));

            // LOINC: the sub-investigation's own code when there is a sub-investigation,
            // otherwise the investigation's code (single-test investigations such as Hemoglobin).
            CodeableConcept code = new CodeableConcept().setText(name);
            String loinc = sub != null ? loinc(sub.getLoincCode()) : inv != null ? loinc(inv.getLoincCode()) : null;
            if (loinc != null) code.addCoding(new Coding(LOINC, loinc, name));
            o.setCode(code);
            o.setSubject(patientRef);
            o.setEncounter(encRef);
            o.setEffective(new DateTimeType(when));
            o.addPerformer(orgRef);

            String raw = value.trim();
            // template result (result_type 't', or any value that is HTML): readable plain text, never raw tags
            boolean template = isTemplate(d, raw);
            String display = template ? htmlToText(raw) : raw;
            String unit = unitOf(d);
            Matcher num = NUMBER.matcher(raw);
            if (!template && num.matches()) {
                Quantity q = quantity(new BigDecimal(num.group(2)), unit);
                if (num.group(1) != null) q.setComparator(Quantity.QuantityComparator.fromCode(num.group(1)));
                o.setValue(q);
            } else {
                o.setValue(new StringType(display));
            }

            String ref = notBlank(d.getNormalRange()) ? d.getNormalRange().trim() : null;
            if (ref != null) addReferenceRange(o, ref, unit);

            // flag source: mas_result_flag.flag_code (NORMAL/LOW/HIGH/ABNORMAL) chosen at result entry, else hl7_flag
            String flagSrc = d.getResultFlag() != null && notBlank(d.getResultFlag().getFlagCode())
                    ? d.getResultFlag().getFlagCode() : d.getHl7Flag();
            String flag = normalizeFlag(flagSrc);
            if (flag == null) flag = deriveFlag(raw, ref);       // no flag stored on the row: derive from the range
            if (flag != null) {
                o.addInterpretation(new CodeableConcept()
                        .addCoding(new Coding(INTERP_SYSTEM, flag, FLAG_DISPLAY.get(flag)))
                        .setText(FLAG_DISPLAY.get(flag)));
            } else if (notBlank(flagSrc)) {
                o.addInterpretation(new CodeableConcept().setText(flagSrc.trim()));
            }
            if (notBlank(d.getRemarks())) o.addNote().setText(d.getRemarks().trim());

            // generated_sample_id (created at sample collection) -> one Specimen per distinct id
            String sampleNo = notBlank(d.getGeneratedSampleId()) ? d.getGeneratedSampleId().trim() : null;
            if (sampleNo != null) {
                Reference sr = specimenRefs.get(sampleNo);
                if (sr == null) {
                    sr = add(bundle, specimen(sampleNo, patientRef, when));
                    specimenRefs.put(sampleNo, sr);
                }
                o.setSpecimen(sr);
            }

            String flagLabel = flag != null ? FLAG_DISPLAY.get(flag) : null;
            if (template) templateRows.add(new String[]{name, display});
            else rows.add(new String[]{name, raw, notBlank(unit) ? unit : "", ref == null ? "" : ref,
                    flagLabel == null ? "" : flagLabel});

            // PHR apps that render the narrative get the full line, not just "name value"
            setNarrative(o, name + ": " + display + (notBlank(unit) ? " " + unit : "")
                    + (ref != null ? " (Ref: " + ref + ")" : "")
                    + (flagLabel != null ? " - " + flagLabel : "")
                    + (notBlank(d.getRemarks()) ? ". " + d.getRemarks().trim() : ""));
            obsRefs.add(add(bundle, o));
        }

        if (obsRefs.isEmpty()) return null;

        org.hl7.fhir.r4.model.DiagnosticReport r = new org.hl7.fhir.r4.model.DiagnosticReport();
        r.getMeta().addProfile(PROFILE + "DiagnosticReportLab");
        r.setStatus(org.hl7.fhir.r4.model.DiagnosticReport.DiagnosticReportStatus.FINAL);
        r.addCategory(new CodeableConcept().addCoding(new Coding(
                "http://terminology.hl7.org/CodeSystem/v2-0074", "LAB", "Laboratory")));

        String reportName = names.isEmpty() ? "Laboratory report" : String.join(", ", names);
        CodeableConcept reportCode = new CodeableConcept().setText(reportName);
        if (invs.size() == 1) {                                  // panel / test LOINC from the investigation
            String panelLoinc = loinc(invs.values().iterator().next().getLoincCode());
            if (panelLoinc != null) reportCode.addCoding(new Coding(LOINC, panelLoinc, reportName));
        }
        r.setCode(reportCode);

        // modality / department (Hematology, Serology, ...) comes from the result-entry header's sub charge code
        String modality = modalityName(h);
        if (modality != null) {
            CodeableConcept cat = new CodeableConcept().setText(modality);
            String[] v2 = v2Section(modality);
            if (v2 != null) cat.addCoding(new Coding("http://terminology.hl7.org/CodeSystem/v2-0074", v2[0], v2[1]));
            r.addCategory(cat);
        }
        specimenRefs.values().forEach(r::addSpecimen);
        r.setSubject(patientRef);
        r.setEncounter(encRef);
        r.setEffective(new DateTimeType(when));
        r.setIssued(when);

        // the lab report PDF, sent along with the structured data (base64 in DiagnosticReport.presentedForm)
        if (reportPdf != null) {
            r.addPresentedForm(new Attachment()
                    .setContentType("application/pdf")
                    .setLanguage("en")
                    .setData(reportPdf)
                    .setSize(reportPdf.length)
                    .setTitle("Laboratory Investigation Report")
                    .setCreation(when));
        }
        r.addPerformer(orgRef);
        obsRefs.forEach(r::addResult);

        // the lab's own interpretation text: result-entry impression, else the investigation master's interpretation
        String interpretation = notBlank(h.getImpression()) ? h.getImpression().trim()
                : invs.values().stream().map(DgMasInvestigation::getInterpretation)
                .filter(this::notBlank).map(String::trim).findFirst().orElse(null);

        // PHR apps show the conclusion, so it carries every result with its reference range and flag
        StringBuilder concl = new StringBuilder();
        if (modality != null) concl.append("Modality: ").append(modality).append('\n');
        if (!specimenRefs.isEmpty()) {
            concl.append("Sample ID: ").append(String.join(", ", specimenRefs.keySet())).append('\n');
        }
        for (String[] row : rows) {
            concl.append(row[0]).append(": ").append(row[1]);
            if (!row[2].isEmpty()) concl.append(' ').append(row[2]);
            if (!row[3].isEmpty()) concl.append(" (Ref: ").append(row[3]).append(')');
            if (!row[4].isEmpty()) concl.append(" - ").append(row[4]);
            concl.append('\n');
        }
        if (interpretation != null) concl.append("Interpretation: ").append(interpretation);
        String conclusion = concl.toString().trim();
        if (!conclusion.isEmpty()) r.setConclusion(conclusion);

        setReportNarrative(r, reportName, rows, templateRows, interpretation, modality, specimenRefs.keySet());
        return r;
    }

    // ---------------- CHANGED 4: one report per order ----------------

    /**
     * Folds the per-header reports of one order into the first one, so the order has ONE DiagnosticReport
     * (all results, one conclusion block per modality) and the order's PDF is attached to it only once.
     * With a single part the report is unchanged, apart from the PDF.
     */
    private org.hl7.fhir.r4.model.DiagnosticReport mergeReports(
            List<org.hl7.fhir.r4.model.DiagnosticReport> parts, byte[] reportPdf) {

        org.hl7.fhir.r4.model.DiagnosticReport base = parts.get(0);

        if (parts.size() > 1) {
            Set<String> codeTexts = new LinkedHashSet<>();
            List<String> conclusions = new ArrayList<>();
            StringBuilder div = new StringBuilder("<div xmlns=\"http://www.w3.org/1999/xhtml\">");
            Date latest = base.getIssued();

            for (int i = 0; i < parts.size(); i++) {
                org.hl7.fhir.r4.model.DiagnosticReport p = parts.get(i);
                if (notBlank(p.getCode().getText())) codeTexts.add(p.getCode().getText());
                if (p.hasConclusion()) conclusions.add(p.getConclusion());
                if (i > 0) div.append("<hr/>");
                div.append(innerDiv(p));
                if (i == 0) continue;

                p.getResult().forEach(base::addResult);
                for (Reference sp : p.getSpecimen()) {
                    if (!hasReference(base.getSpecimen(), sp)) base.addSpecimen(sp);
                }
                for (CodeableConcept c : p.getCategory()) {
                    if (!hasConcept(base.getCategory(), c)) base.addCategory(c);
                }
                if (p.getIssued() != null && (latest == null || p.getIssued().after(latest))) latest = p.getIssued();
            }
            div.append("</div>");

            // a panel LOINC from one header would be wrong for the whole order, so the merged code is text only
            if (!codeTexts.isEmpty()) base.setCode(new CodeableConcept().setText(String.join(", ", codeTexts)));
            if (!conclusions.isEmpty()) base.setConclusion(String.join("\n\n", conclusions));
            base.getText().setStatus(Narrative.NarrativeStatus.GENERATED).setDivAsString(div.toString());
            if (latest != null) {
                base.setIssued(latest);
                base.setEffective(new DateTimeType(latest));
            }
        }

        // the order's PDF, attached once
        if (reportPdf != null) {
            base.addPresentedForm(new Attachment()
                    .setContentType("application/pdf")
                    .setLanguage("en")
                    .setData(reportPdf)
                    .setSize(reportPdf.length)
                    .setTitle("Laboratory Investigation Report")
                    .setCreation(base.getIssued()));
        }
        return base;
    }

    /** The XHTML inside a resource's narrative &lt;div&gt;, without the outer div; empty when there is none. */
    private String innerDiv(DomainResource r) {
        try {
            if (!r.hasText() || !r.getText().hasDiv()) return "";
            String s = r.getText().getDivAsString();
            int start = s.indexOf('>');
            int end = s.lastIndexOf("</div>");
            return (start >= 0 && end > start) ? s.substring(start + 1, end) : "";
        } catch (Exception e) {
            return "";
        }
    }

    private boolean hasReference(List<Reference> list, Reference ref) {
        return list.stream().anyMatch(x -> Objects.equals(x.getReference(), ref.getReference()));
    }

    private boolean hasConcept(List<CodeableConcept> list, CodeableConcept c) {
        String key = conceptKey(c);
        return list.stream().anyMatch(x -> Objects.equals(conceptKey(x), key));
    }

    /** The first coding code when there is one (LAB, HM, CH...), otherwise the text. */
    private String conceptKey(CodeableConcept c) {
        return c.hasCoding() && notBlank(c.getCodingFirstRep().getCode())
                ? c.getCodingFirstRep().getCode() : c.getText();
    }

    /** Observation.referenceRange: structured low/high when the text can be parsed, plus the original text. */
    private void addReferenceRange(Observation o, String ref, String unit) {
        Observation.ObservationReferenceRangeComponent rr = o.addReferenceRange();
        rr.setText(ref);
        Matcher range = RANGE.matcher(ref);
        if (range.matches()) {
            rr.setLow(quantity(new BigDecimal(range.group(1)), unit));
            rr.setHigh(quantity(new BigDecimal(range.group(2)), unit));
            return;
        }
        Matcher open = OPEN_RANGE.matcher(ref);
        if (open.matches()) {
            String op = open.group(1);
            Quantity q = quantity(new BigDecimal(open.group(2)), unit);
            if (op.equals(">=") || op.equals("\u2265") || op.equals(">")) rr.setLow(q);
            else rr.setHigh(q);
        }
    }

    private Quantity quantity(BigDecimal value, String unit) {
        Quantity q = new Quantity().setValue(value);
        if (notBlank(unit)) {
            q.setUnit(unit.trim());
            String ucum = UCUM.get(unit.trim().toLowerCase());
            if (ucum != null) q.setSystem(UCUM_SYSTEM).setCode(ucum);
        }
        return q;
    }

    /** @return a valid LOINC code, or null when the master value is blank or malformed. */
    private String loinc(String raw) {
        if (!notBlank(raw)) return null;
        String c = raw.trim();
        return LOINC_CODE.matcher(c).matches() ? c : null;
    }

    /** H / L / N from the numeric value and its "low - high" or ">=x" / "<x" range; null when it cannot be decided. */
    private String deriveFlag(String rawValue, String ref) {
        if (!notBlank(ref)) return null;
        Matcher v = NUMBER.matcher(rawValue.trim());
        if (!v.matches() || v.group(1) != null) return null;      // text or "<5"-style values: no derived flag
        BigDecimal x = new BigDecimal(v.group(2));
        Matcher range = RANGE.matcher(ref.trim());
        if (range.matches()) {
            if (x.compareTo(new BigDecimal(range.group(1))) < 0) return "L";
            if (x.compareTo(new BigDecimal(range.group(2))) > 0) return "H";
            return "N";
        }
        Matcher open = OPEN_RANGE.matcher(ref.trim());
        if (open.matches()) {
            BigDecimal limit = new BigDecimal(open.group(2));
            String op = open.group(1);
            boolean lowerBound = op.equals(">=") || op.equals("\u2265") || op.equals(">");
            boolean inside = lowerBound
                    ? (op.equals(">") ? x.compareTo(limit) > 0 : x.compareTo(limit) >= 0)
                    : (op.equals("<") ? x.compareTo(limit) < 0 : x.compareTo(limit) <= 0);
            return inside ? "N" : lowerBound ? "L" : "H";
        }
        return null;
    }

    /** @return an HL7 interpretation code (H, L, N, ...) or null when the stored flag is not recognised. */
    private String normalizeFlag(String raw) {
        if (!notBlank(raw)) return null;
        String f = raw.trim().toUpperCase();
        if (FLAG_DISPLAY.containsKey(f)) return f;
        return FLAG_ALIAS.get(f);
    }

    /** Template result: result_type 't' (as stored by the template editor), or any value that contains HTML tags. */
    private boolean isTemplate(DgResultEntryDetail d, String raw) {
        return "t".equalsIgnoreCase(d.getResultType()) || HTML_TAG.matcher(raw).find();
    }

    /** HTML from the template editor -> readable plain text (headings become "Heading:", paragraphs become lines). */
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

    /** Modality / department name of the whole result-entry header (all its details share it). */
    private String modalityName(DgResultEntryHeader h) {
        MasSubChargeCode sc = h.getSubChargeCodeId();
        // NOTE: if your MasSubChargeCode name getter is not getSubName(), change it here (only place it is used)
        String name = sc == null ? null : sc.getSubName();
        return notBlank(name) ? name.trim() : null;
    }

    /** HL7 v2-0074 diagnostic service section for the common lab modalities; null when there is no clear match. */
    private String[] v2Section(String modality) {
        String m = modality.toLowerCase();
        if (m.contains("haemat") || m.contains("hemat")) return new String[]{"HM", "Hematology"};
        if (m.contains("serolog")) return new String[]{"SR", "Serology"};
        if (m.contains("biochem") || m.contains("chemistry")) return new String[]{"CH", "Chemistry"};
        if (m.contains("microbio")) return new String[]{"MB", "Microbiology"};
        if (m.contains("virolog")) return new String[]{"VR", "Virology"};
        if (m.contains("blood bank")) return new String[]{"BLB", "Blood bank"};
        if (m.contains("cytolog")) return new String[]{"CP", "Cytopathology"};
        return null;
    }

    private Specimen specimen(String sampleNo, Reference patientRef, Date collected) {
        Specimen sp = new Specimen();
        sp.getMeta().addProfile(PROFILE + "Specimen");
        sp.addIdentifier().setSystem("https://hims.local/sample-id").setValue(sampleNo);
        sp.setType(new CodeableConcept()
                .addCoding(new Coding(SNOMED, "123038009", "Specimen (specimen)")).setText("Laboratory specimen"));
        sp.setSubject(patientRef);
        sp.getCollection().setCollected(new DateTimeType(collected));
        setNarrative(sp, "Specimen. Sample ID: " + sampleNo);
        return sp;
    }

    /** Unit text from dg_uom: the name, or the code when the name is empty. */
    private String unitOf(DgResultEntryDetail d) {
        if (d.getUomId() == null) return null;
        if (notBlank(d.getUomId().getName())) return d.getUomId().getName().trim();
        return notBlank(d.getUomId().getUomCode()) ? d.getUomId().getUomCode().trim() : null;
    }

    private Date resultDate(DgResultEntryHeader h) {
        LocalDate day = h.getResultDate() != null ? h.getResultDate() : LocalDate.now();
        LocalTime time = LocalTime.MIDNIGHT;
        if (notBlank(h.getResultTime())) {
            try { time = LocalTime.parse(h.getResultTime().trim().substring(0, Math.min(8, h.getResultTime().trim().length()))); }
            catch (Exception ignored) { /* keep midnight */ }
        }
        return Date.from(LocalDateTime.of(day, time).atZone(ZoneId.systemDefault()).toInstant());
    }

    // ---------------- shared resources ----------------

    private Patient patient(com.hims.entity.Patient p) {
        Patient r = new Patient();
        r.getMeta().addProfile(PROFILE + "Patient");
        r.addIdentifier()
                .setType(new CodeableConcept().addCoding(new Coding(
                        "http://terminology.hl7.org/CodeSystem/v2-0203", "MR", "Medical record number")))
                .setSystem("https://hims.local/patient")
                .setValue(String.valueOf(p.getId()));
        r.addName().setText(Stream.of(p.getPatientFn(), p.getPatientMn(), p.getPatientLn())
                .filter(this::notBlank).map(String::trim).collect(Collectors.joining(" ")));
        String g = p.getPatientGender() == null ? null : p.getPatientGender().getGenderCode();
        r.setGender("M".equalsIgnoreCase(g) ? Enumerations.AdministrativeGender.MALE
                : "F".equalsIgnoreCase(g) ? Enumerations.AdministrativeGender.FEMALE
                : Enumerations.AdministrativeGender.OTHER);
        if (p.getPatientDob() != null) {
            r.setBirthDate(Date.from(p.getPatientDob().atStartOfDay(ZoneId.systemDefault()).toInstant()));
        }
        if (notBlank(p.getPatientMobileNumber())) {
            r.addTelecom().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue(p.getPatientMobileNumber());
        }
        setNarrative(r, "Patient: " + r.getNameFirstRep().getText());
        return r;
    }

    private Organization organization(MasHospital h) {
        Organization r = new Organization();
        r.getMeta().addProfile(PROFILE + "Organization");
        r.addIdentifier()
                .setType(new CodeableConcept().addCoding(new Coding(
                        "http://terminology.hl7.org/CodeSystem/v2-0203", "PRN", "Provider number")))
                .setSystem("https://facility.ndhm.gov.in")
                .setValue(hipId);
        r.setName(h.getHospitalName());
        if (notBlank(h.getContactNumber())) {
            r.addTelecom().setSystem(ContactPoint.ContactPointSystem.PHONE).setValue(h.getContactNumber());
        }
        r.addAddress().setText(Stream.of(h.getAddress(), h.getCity(), h.getPinCode())
                .filter(this::notBlank).collect(Collectors.joining(", ")));
        setNarrative(r, "Organization: " + h.getHospitalName());
        return r;
    }

    private Encounter encounter(Visit v, DgOrderHd order, Reference patientRef) {
        Encounter r = new Encounter();
        r.getMeta().addProfile(PROFILE + "Encounter");
        r.setStatus(Encounter.EncounterStatus.FINISHED);
        r.setClass_(new Coding("http://terminology.hl7.org/CodeSystem/v3-ActCode", "AMB", "ambulatory"));
        r.setSubject(patientRef);
        if (v != null) {
            r.getPeriod().setStart(toDate(v.getStartTime() != null ? v.getStartTime() : v.getVisitDate()));
            if (v.getEndTime() != null) r.getPeriod().setEnd(toDate(v.getEndTime()));
        } else {                                              // no visit: use the order's own time
            r.getPeriod().setStart(toDate(order.getOrderTime() != null ? order.getOrderTime()
                    : order.getOrderDate() != null ? order.getOrderDate().atStartOfDay() : null));
        }
        setNarrative(r, "Encounter: Outpatient visit");
        return r;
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
        if (resource == null || !notBlank(content)) return;
        resource.getText().setStatus(Narrative.NarrativeStatus.GENERATED)
                .setDivAsString("<div xmlns=\"http://www.w3.org/1999/xhtml\">" + escape(content) + "</div>");
    }

    /** DiagnosticReport narrative: a Test / Result / Unit / Reference / Flag table plus the interpretation. */
    private void setReportNarrative(DomainResource resource, String title, List<String[]> rows,
                                    List<String[]> templateRows, String interpretation,
                                    String modality, Collection<String> sampleIds) {
        StringBuilder sb = new StringBuilder("<div xmlns=\"http://www.w3.org/1999/xhtml\">");
        sb.append("<p><b>").append(escape(title)).append("</b></p>");
        if (modality != null) sb.append("<p>Modality: ").append(escape(modality)).append("</p>");
        if (!sampleIds.isEmpty()) sb.append("<p>Sample ID: ").append(escape(String.join(", ", sampleIds))).append("</p>");
        if (!rows.isEmpty()) {
            sb.append("<table border=\"1\"><thead><tr><th>Test</th><th>Result</th><th>Unit</th>")
                    .append("<th>Reference range</th><th>Flag</th></tr></thead><tbody>");
            for (String[] row : rows) {
                sb.append("<tr>");
                for (String cell : row) sb.append("<td>").append(escape(cell)).append("</td>");
                sb.append("</tr>");
            }
            sb.append("</tbody></table>");
        }
        for (String[] t : templateRows) {                      // narrative (template) results, one paragraph per line
            sb.append("<p><b>").append(escape(t[0])).append("</b></p>");
            for (String line : t[1].split("\n")) if (!line.isBlank()) sb.append("<p>").append(escape(line)).append("</p>");
        }
        if (notBlank(interpretation)) {
            sb.append("<p><b>Interpretation:</b> ").append(escape(interpretation)).append("</p>");
        }
        sb.append("</div>");
        resource.getText().setStatus(Narrative.NarrativeStatus.GENERATED).setDivAsString(sb.toString());
    }

    private Date toDate(LocalDateTime t) {
        return t == null ? new Date() : Date.from(t.atZone(ZoneId.systemDefault()).toInstant());
    }

    private boolean notBlank(String s) { return s != null && !s.isBlank(); }

    private String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br/>");
    }
}