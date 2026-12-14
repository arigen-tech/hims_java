package com.hims.m2.controller;

import com.hims.m2.fhir.*;
import com.hims.m2.service.VisitHiTypeService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class FhirTestController {

    private final OpConsultationBundleBuilder builder;
    private final DiagnosticReportBundleBuilder diag;

    private final OPDPrescriptionBundleBuilder opdPrescriptionBundleBuilder;

    private final IPDPrescriptionsBundleBuilder ipdPrescriptionBundleBuilder;


    private final RadiologyBundleBuilder radiologyBundleBuilder;

    private final IPDischargeSummaryBundleBuilder ipDischargeSummaryBundleBuilder;

    private final VisitHiTypeService types;

    @GetMapping(value = "/api/v1/abdm/m2/test/opd-bundle/{opdPatientDetailsId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public String bundle(@PathVariable Long opdPatientDetailsId) {
        return builder.buildJson(opdPatientDetailsId);
    }

    @GetMapping(value = "/api/v1/abdm/m2/test/lab-bundle/{dgOrderHdId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public String labBundle(@PathVariable Long dgOrderHdId) {
        String json = diag.buildJson(dgOrderHdId, null, null);
        return json == null ? "{\"message\":\"no verified lab results\"}" : json;
    }

    @GetMapping(value = "/api/v1/abdm/m2/test/opd-prescription-bundle/{prescriptionHdId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public String opdPrescriptionBundle(@PathVariable Long prescriptionHdId) {
        String json = opdPrescriptionBundleBuilder.buildJson(prescriptionHdId);
        return json == null ? "{\"message\":\"no verified OPD Prescriptions \"}" : json;
    }

    @GetMapping(value = "/api/v1/abdm/m2/test/ipd-prescription-bundle/{inpatientId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public String ipdPrescriptionBundle(@PathVariable Long inpatientId) {
        String json = ipdPrescriptionBundleBuilder.buildJson(inpatientId);
        return json == null ? "{\"message\":\"no verified IPD Prescriptions \"}" : json;
    }

    @GetMapping(value = "/api/v1/abdm/m2/test/radiology-bundle/{radOrderHdId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public String radiologyBundle(@PathVariable Long radOrderHdId) {
        String json = radiologyBundleBuilder.buildJson(radOrderHdId);
        return json == null ? "{\"message\":\"no verified Radiology reports \"}" : json;
    }

    @GetMapping(value = "/api/v1/abdm/m2/test/ip-discharge-bundle/{inpatientId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public String ipDischargeSummaryBundle(@PathVariable Long inpatientId) {
        String json = ipDischargeSummaryBundleBuilder.buildJson(inpatientId);
        return json == null ? "{\"message\":\"no verified IP Discharge summary report \"}" : json;
    }

    @GetMapping("/api/v1/abdm/m2/test/types/{visitId}")
    public Map<String, Object> visitTypes(@PathVariable Long visitId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hasOpdRecord", types.hasOpdRecord(visitId));
        m.put("hasVerifiedLab", types.hasVerifiedLab(visitId));
        m.put("primaryType", types.primaryType(visitId));
        return m;
    }
}