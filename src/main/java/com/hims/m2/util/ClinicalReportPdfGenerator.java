package com.hims.m2.util;

import com.hims.constants.ReportConstants;
import com.hims.utils.JasperReportUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

@Component
@RequiredArgsConstructor
public class ClinicalReportPdfGenerator {

    private final DataSource dataSource;


    public byte[] labInvestigationPdf(Integer orderHdId) throws Exception {
        Map<String, Object> params = baseParams();
        params.put("orderhd_id", orderHdId);
        params.put("SUBREPORT_DIR", resource(ReportConstants.JASPER_BASE_PATH_LAB));
        return JasperReportUtil.generateAndViewPdfReport(
                ReportConstants.JASPER_BASE_PATH_LAB, ReportConstants.LAB_INVESTIGATION_JASPER, params, dataSource);
    }

    // ---------------- Radiology: DiagnosticReport ----------------
    public byte[] radiologyReportPdf(Long radOrderDtId) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("rad_orderdt_id", radOrderDtId);
        params.put("path", Objects.requireNonNull(getClass().getResource(ReportConstants.ASSET_LOGO)).toString());
        return JasperReportUtil.generateAndViewPdfReport(
                ReportConstants.JASPER_BASE_PATH_RADIOLOGY, ReportConstants.RADIOLOGY_JASPER, params, dataSource);
    }

    // ---------------- OP pharmacy: Prescription report ----------------
    public byte[] opdPrescriptionReportPdf(Long prescriptionHdId) throws Exception {
        Map<String , Object> params = new HashMap<>();
        params.put("prescriptionId", prescriptionHdId.intValue());
        params.put("path", Objects.requireNonNull(getClass().getResource(ReportConstants.ASSET_LOGO)).toString());
        return JasperReportUtil.generateAndViewPdfReport(
                ReportConstants.JASPER_BASE_PATH_OPD,ReportConstants.PRESCRIPTION_ISSUE_SLIP_JASPER, params, dataSource);
    }

    // ---------------- OPD: consultation slip ----------------
    public byte[] opdSlipPdf(Long visitId) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("visit_id", visitId);
        params.put("SUBREPORT_DIR", Objects.requireNonNull(getClass().getResource(ReportConstants.JASPER_BASE_PATH_OPD + ReportConstants.OPD_SUBREPORT_DIR)).toString());
        params.put("path", Objects.requireNonNull(getClass().getResource(ReportConstants.ASSET_LOGO)).toString());
        return JasperReportUtil.generateAndViewPdfReport(
                ReportConstants.JASPER_BASE_PATH_OPD, ReportConstants.OPD_CASESHEET_JASPER, params, dataSource);
    }


    // ---------------- IPD: Discharge summary ----------------
    public byte[] ipDischargeSummaryPdf(Long inpatientId) throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("inPatientId", inpatientId.intValue());
        params.put("SUBREPORT_DIR", Objects.requireNonNull(getClass().getResource(ReportConstants.JASPER_BASE_PATH_IPD + ReportConstants.IPD_SUB_REPORT_DIR)).toString());
        params.put("path", Objects.requireNonNull(getClass().getResource(ReportConstants.ASSET_LOGO)).toString());
        return JasperReportUtil.generateAndViewPdfReport(
                ReportConstants.JASPER_BASE_PATH_IPD,ReportConstants.DISCHARGE_SUMMARY_JASPER, params, dataSource);
    }

    private Map<String, Object> baseParams() {
        Map<String, Object> params = new HashMap<>();
        params.put("path", resource(ReportConstants.ASSET_LOGO));
        return params;
    }

    private String resource(String path) {
        return Objects.requireNonNull(getClass().getResource(path), "Report resource not found: " + path).toString();
    }
}
