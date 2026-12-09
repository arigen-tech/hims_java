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
    public byte[] prescriptionReportPdf(Long prescriptionHdId) throws Exception {
        Map<String, Object> params = baseParams();
        // TODO: parameter name and constants from your prescription report controller
        params.put("<prescription id parameter>", prescriptionHdId.intValue());
        return JasperReportUtil.generateAndViewPdfReport(
                /* prescription jasper folder */ null, /* prescription jasper file */ null, params, dataSource);
    }

    // ---------------- OPD: consultation slip ----------------
    public byte[] opdSlipPdf(Long opdPatientDetailsId) throws Exception {
        Map<String, Object> params = baseParams();
        // TODO: parameter name and constants from your OPD slip controller
        params.put("<opd id parameter>", opdPatientDetailsId.intValue());
        return JasperReportUtil.generateAndViewPdfReport(
                /* opd slip jasper folder */ null, /* opd slip jasper file */ null, params, dataSource);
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
