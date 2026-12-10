package com.hims.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.hims.dto.Hl7OrderRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.util.List;

/** HL7 performs the mutation; DICOMweb reads prevent ambiguous updates and verify the result. */
@Service
public class Dcm4cheeMwlCompletionService {
    private final Dcm4cheeHl7Service hl7;
    private final RestTemplate rest;
    @Value("${dcm4chee.mwl.completion-enabled:false}") private boolean enabled;
    @Value("${dcm4chee.mwl.rs-url:}") private String rsUrl;
    @Value("${dcm4chee.mwl.bearer-token:}") private String bearerToken;

    public Dcm4cheeMwlCompletionService(Dcm4cheeHl7Service hl7, RestTemplateBuilder builder) {
        this.hl7 = hl7;
        this.rest = builder.setConnectTimeout(Duration.ofSeconds(5))
                .setReadTimeout(Duration.ofSeconds(15)).build();
    }

    /** Lookup includes completed items so retries never recreate a completed order. */
    public com.hims.entity.PacsHmisStudy findOrder(Hl7OrderRequest request) {
        if (rsUrl == null || rsUrl.isBlank()) throw new IllegalStateException("Configure dcm4chee.mwl.rs-url");
        if (request.getPatientId() == null || request.getPatientId().isBlank()
                || request.getAccessionNumber() == null || request.getAccessionNumber().isBlank())
            throw new IllegalArgumentException("UHID and accession required");
        var uri = UriComponentsBuilder.fromHttpUrl(rsUrl).pathSegment("mwlitems")
                .queryParam("AccessionNumber", "{accession}")
                .queryParam("ScheduledProcedureStepSequence.ScheduledProcedureStepStatus", "*")
                .queryParam("includefield", "all").queryParam("limit", 2)
                .encode().buildAndExpand(request.getAccessionNumber()).toUri();
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(List.of(MediaType.parseMediaType("application/dicom+json")));
        if (bearerToken != null && !bearerToken.isBlank()) headers.setBearerAuth(bearerToken);
        var response = rest.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        if (response.getStatusCode() == HttpStatus.NO_CONTENT) return null;
        JsonNode items = response.getBody();
        if (items == null || !items.isArray()) throw new IllegalStateException("Invalid PACS response");
        if (items.isEmpty()) return null;
        if (items.size() != 1) throw new IllegalStateException("Ambiguous PACS accession");
        JsonNode item = items.get(0);
        if (!request.getPatientId().equals(value(item, "00100020"))
                || !request.getAccessionNumber().equals(value(item, "00080050"))
                || !"ADT1".equals(value(item, "00100021")))
            throw new IllegalStateException("PACS identity mismatch");
        JsonNode sps = item.path("00400100").path("Value");
        if (sps.size() != 1) throw new IllegalStateException("Ambiguous PACS procedure steps");
        JsonNode step = sps.get(0);
        String uid = value(item, "0020000D"), modality = value(step, "00080060");
        String date = value(step, "00400002"), time = value(step, "00400003");
        if (uid.isBlank() || modality.isBlank() || date.isBlank() || time.length() < 6)
            throw new IllegalStateException("Incomplete PACS study metadata");
        var study = new com.hims.entity.PacsHmisStudy();
        study.setUhid(request.getPatientId());
        study.setOrderNo(request.getAccessionNumber());
        study.setStudyInstanceUid(uid);
        study.setModality(modality);
        study.setStudyDescription(value(item, "00321060"));
        study.setStudyDatetime(java.time.LocalDateTime.parse(date + time.substring(0, 6),
                java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")));
        String status = value(step, "00400020");
        if (status.isBlank()) throw new IllegalStateException("Missing PACS procedure status");
        study.setStudyStatus(status);
        study.setPacsSource("DCM4CHEE");
        return study;
    }

    public void complete(Hl7OrderRequest request) throws Exception {
        if (!enabled) {
            throw new IllegalStateException("MWL completion is disabled (dcm4chee.mwl.completion-enabled=false). "
                    + "Configure the ORU MWL_COMPLETED receiver, then enable completion and restart HIMS");
        }
        if (rsUrl == null || rsUrl.isBlank()) {
            throw new IllegalStateException("DICOMweb URL is missing: set dcm4chee.mwl.rs-url");
        }
        if (request.getPatientId() == null || request.getPatientId().isBlank()
                || request.getAccessionNumber() == null || request.getAccessionNumber().isBlank()
                || request.getStudyInstanceUid() == null || request.getStudyInstanceUid().isBlank()) {
            throw new IllegalStateException("Existing patient, accession and Study Instance UID are required");
        }
        JsonNode item = matchingItem("mwlitems", request);
        String spsId = value(item.path("00400100").path("Value").path(0), "00400009");
        if (spsId.isBlank()) throw new IllegalStateException("Existing MWL item has no SPS ID");
        // ORU MWL_COMPLETED operates by Study UID. Reject multiple SPS rows rather than completing siblings.
        if ("COMPLETED".equals(spsStatus(item))) return;
        JsonNode study = matchingItem("studies", request);
        if (study.path("00201208").path("Value").path(0).asInt(0) < 1) {
            throw new IllegalStateException("No uploaded DICOM instances found for this study");
        }
        var ack = hl7.sendCompletion(request);
        if (ack == null || !"AA".equals(ack.getAcknowledgmentCode())) {
            throw new IllegalStateException("PACS rejected HL7 completion: "
                    + (ack == null ? "missing ACK" : ack.getAcknowledgmentCode()));
        }
        JsonNode updated = matchingItem("mwlitems", request);
        if (!spsId.equals(value(updated.path("00400100").path("Value").path(0), "00400009"))
                || !"COMPLETED".equals(spsStatus(updated))) {
            throw new IllegalStateException("HL7 acknowledged, but the existing MWL item is not COMPLETED; check receiver ORU actions");
        }
    }

    private JsonNode matchingItem(String resource, Hl7OrderRequest request) {
        var builder = UriComponentsBuilder.fromHttpUrl(rsUrl).pathSegment(resource)
                .queryParam("StudyInstanceUID", "{uid}")
                .queryParam("includefield", "all")
                .queryParam("limit", 2);
        if ("mwlitems".equals(resource)) {
            // Without an explicit status, the archive hides completed SPS items. Include all
            // statuses for both verification and retries, also retaining the duplicate check.
            builder.queryParam("ScheduledProcedureStepSequence.ScheduledProcedureStepStatus", "*");
        }
        var uri = builder.encode().buildAndExpand(request.getStudyInstanceUid()).toUri();
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(List.of(MediaType.parseMediaType("application/dicom+json")));
        if (bearerToken != null && !bearerToken.isBlank()) headers.setBearerAuth(bearerToken);
        JsonNode items = rest.exchange(uri, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class).getBody();
        if (items == null || !items.isArray() || items.size() != 1) {
            throw new IllegalStateException("Expected exactly one existing " + resource + " record for this study");
        }
        JsonNode item = items.get(0);
        if (!request.getPatientId().equals(value(item, "00100020"))
                || !request.getAccessionNumber().equals(value(item, "00080050"))
                || !request.getStudyInstanceUid().equals(value(item, "0020000D"))) {
            throw new IllegalStateException("PACS patient/accession/Study UID does not match the HIMS order");
        }
        if ("mwlitems".equals(resource) && !"ADT1".equals(value(item, "00100021"))) {
            throw new IllegalStateException("PACS patient issuer does not match the original HL7 order issuer ADT1");
        }
        return item;
    }

    private static String value(JsonNode dataset, String tag) {
        return dataset.path(tag).path("Value").path(0).asText("");
    }

    private static String spsStatus(JsonNode dataset) {
        return value(dataset.path("00400100").path("Value").path(0), "00400020");
    }
}
