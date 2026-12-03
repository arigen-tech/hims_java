package com.hims.m2.controller;

import com.hims.m2.fhir.DiagnosticReportBundleBuilder;
import com.hims.m2.fhir.OpConsultationBundleBuilder;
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
    private final VisitHiTypeService types;

    @GetMapping(value = "/api/v1/abdm/m2/test/bundle/{visitId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public String bundle(@PathVariable Long visitId) {
        return builder.buildJson(visitId);
    }

    @GetMapping(value = "/api/v1/abdm/m2/test/lab-bundle/{visitId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public String labBundle(@PathVariable Long visitId) {
        String json = diag.buildJson(visitId, null, null);
        return json == null ? "{\"message\":\"no verified lab results\"}" : json;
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