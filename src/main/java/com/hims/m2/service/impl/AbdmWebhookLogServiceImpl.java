package com.hims.m2.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hims.m2.entity.AbdmWebhookLog;
import com.hims.m2.entity.Repository.AbdmWebhookLogRepository;
import com.hims.m2.service.AbdmWebhookLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Iterator;
import java.util.Set;

/** Stores every ABDM interaction. Never throws: a logging failure must not break the flow. */
@Slf4j
@Service
@RequiredArgsConstructor
public class AbdmWebhookLogServiceImpl implements AbdmWebhookLogService {

    private static final Set<String> SECRET_FIELDS =
            Set.of("linkToken", "signature", "accessToken", "refreshToken", "clientSecret", "phoneNo");

    private final AbdmWebhookLogRepository repository;
    private final ObjectMapper objectMapper;

    @Override
    public Long record(String path, String requestId, JsonNode body) {
        return record(path, null, requestId, null, body);
    }

    @Override
    public Long record(String path, String requestId, String patientId, JsonNode body) {
        return record(path, null, requestId, patientId, body);
    }

    @Override
    public Long record(String path, String eventType, String requestId, String patientId, JsonNode body) {
        try {
            AbdmWebhookLog row = new AbdmWebhookLog();
            row.setDirection("INBOUND");
            row.setEventType(eventType);
            row.setPath(cut(path, 300));
            row.setRequestId(requestId);
            row.setPatientId(patientId);
            row.setAbhaAddress(abhaOf(body));
            row.setPayload(body == null ? null : redact(body.deepCopy()).toString());
            row.setStatus("RECEIVED");
            return repository.save(row).getId();
        } catch (Exception e) {
            log.error("Could not store webhook {}: {}", path, e.getMessage());
            return null;
        }
    }

    @Override
    public void mark(Long id, String status, String error) {
        if (id == null) return;
        try {
            repository.findById(id).ifPresent(row -> {
                row.setStatus(status);
                if (error != null) row.setErrorMessage(cut(error, 1000));
                repository.save(row);
            });
        } catch (Exception e) {
            log.error("Could not update webhook log {}: {}", id, e.getMessage());
        }
    }

    @Override
    public boolean alreadyProcessed(String path, String requestId, Long currentLogId) {
        if (requestId == null || currentLogId == null) return false;
        try {
            return repository.existsByPathAndRequestIdAndStatusAndIdNot(
                    cut(path, 300), requestId, "PROCESSED", currentLogId);
        } catch (Exception e) {
            log.error("Duplicate check failed for {}: {}", requestId, e.getMessage());
            return false;
        }
    }

    @Override
    public void recordOutbound(String url, String eventType, String requestId, String patientId,
                               Object body, Integer httpStatus, long durationMs, String error) {
        try {
            AbdmWebhookLog row = new AbdmWebhookLog();
            row.setDirection("OUTBOUND");
            row.setEventType(eventType);
            row.setPath(cut(url, 300));
            row.setRequestId(requestId);
            row.setPatientId(patientId);
            if (body != null) {
                JsonNode node = objectMapper.valueToTree(body);
                row.setAbhaAddress(abhaOf(node));
                row.setPayload(redact(node).toString());
            }
            row.setHttpStatus(httpStatus);
            row.setDurationMs(durationMs);
            row.setStatus(error == null ? "SENT" : "FAILED");
            if (error != null) row.setErrorMessage(cut(error, 1000));
            repository.save(row);
        } catch (Exception e) {
            log.error("Could not store outbound log {}: {}", url, e.getMessage());
        }
    }

    // ---------------- helpers ----------------

    /** ABHA address is top-level in link calls, but nested in the notify body (notification.patient.id). */
    private String abhaOf(JsonNode n) {
        if (n == null) return null;
        String v = textOrNull(n.path("abhaAddress"));
        if (v == null) v = textOrNull(n.path("notification").path("patient").path("id"));
        return cut(v, 100);
    }

    private String cut(String s, int max) {
        return s == null ? null : (s.length() > max ? s.substring(0, max) : s);
    }

    private String textOrNull(JsonNode n) {
        return (n == null || n.isMissingNode() || n.isNull() || n.asText().isBlank()) ? null : n.asText();
    }

    /** Masks tokens and signatures so credentials are not stored in the table. */
    private JsonNode redact(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            Iterator<String> names = obj.fieldNames();
            for (String name : (Iterable<String>) () -> names) {
                if (SECRET_FIELDS.contains(name)) {
                    obj.put(name, "***REDACTED***");
                } else {
                    redact(obj.get(name));
                }
            }
        } else if (node instanceof ArrayNode arr) {
            arr.forEach(this::redact);
        }
        return node;
    }
}