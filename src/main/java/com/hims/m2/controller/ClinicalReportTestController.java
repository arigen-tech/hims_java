package com.hims.m2.controller;

import com.hims.m2.util.ClinicalReportPdfGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.Callable;

@Slf4j
@RestController
@RequestMapping("/api/v1/report-test")
@RequiredArgsConstructor
public class ClinicalReportTestController {

    private final ClinicalReportPdfGenerator reportPdfGenerator;

    @GetMapping("/lab/{orderHdId}")
    public ResponseEntity<byte[]> lab(@PathVariable Integer orderHdId) {
        return pdf("lab-" + orderHdId, () -> reportPdfGenerator.labInvestigationPdf(orderHdId));
    }

    @GetMapping("/radiology/{radOrderDtId}")
    public ResponseEntity<byte[]> radiology(@PathVariable Long radOrderDtId) {
        return pdf("radiology-" + radOrderDtId, () -> reportPdfGenerator.radiologyReportPdf(radOrderDtId));
    }

    @GetMapping("/prescription/{prescriptionHdId}")
    public ResponseEntity<byte[]> prescription(@PathVariable Long prescriptionHdId) {
        return pdf("prescription-" + prescriptionHdId, () -> reportPdfGenerator.prescriptionReportPdf(prescriptionHdId));
    }

    @GetMapping("/opd-slip/{opdPatientDetailsId}")
    public ResponseEntity<byte[]> opdSlip(@PathVariable Long opdPatientDetailsId) {
        return pdf("opd-slip-" + opdPatientDetailsId, () -> reportPdfGenerator.opdSlipPdf(opdPatientDetailsId));
    }

    // ---------------- helpers ----------------

    private ResponseEntity<byte[]> pdf(String name, Callable<byte[]> generator) {
        try {
            byte[] bytes = generator.call();
            if (bytes == null || bytes.length == 0) {
                return error(HttpStatus.NOT_FOUND, "Report " + name + " returned no content.");
            }
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            ContentDisposition.inline().filename(name + ".pdf").build().toString())
                    .body(bytes);
        } catch (Exception e) {
            log.error("Report test failed for {}", name, e);
            return error(HttpStatus.INTERNAL_SERVER_ERROR, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private ResponseEntity<byte[]> error(HttpStatus status, String message) {
        return ResponseEntity.status(status)
                .contentType(MediaType.TEXT_PLAIN)
                .body(message.getBytes(StandardCharsets.UTF_8));
    }
}
