package com.hims.m2.service;

import com.fasterxml.jackson.databind.JsonNode;

public interface AbdmWebhookLogService {

    Long record(String path, String requestId, JsonNode body);

    Long record(String path, String requestId, String patientId, JsonNode body);

    /** Inbound callback with an event type. */
    Long record(String path, String eventType, String requestId, String patientId, JsonNode body);

    void mark(Long id, String status, String error);

    /** True if an earlier row for the same path + requestId is already PROCESSED (ABDM retry). */
    boolean alreadyProcessed(String path, String requestId, Long currentLogId);

    /** Outbound call to ABDM. error == null means success. */
    void recordOutbound(String url, String eventType, String requestId, String patientId,
                        Object body, Integer httpStatus, long durationMs, String error);
}