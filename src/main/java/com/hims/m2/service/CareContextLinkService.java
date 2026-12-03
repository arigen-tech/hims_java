package com.hims.m2.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.hims.m2.request.CareContextLinkRequest;
import com.hims.m2.request.CareContextNotifyRequest;
import com.hims.m2.response.CareContextLinkPending;

public interface CareContextLinkService {

    String initiate(CareContextLinkRequest req);

    void onGenerateToken(String requestId, JsonNode payload);

    void onAddContexts(String requestId, JsonNode payload);

    CareContextLinkPending status(String requestId);

    /** New records on an already-linked visit -> care context notify. Returns the request id. */
    String notifyNewRecords(CareContextNotifyRequest req);

    void onNotify(String requestId, JsonNode payload);

    CareContextLinkPending notifyStatus(String requestId);

    String sendSmsNotify(com.hims.m2.request.SmsNotifyRequest req);

    void onSmsNotify(String requestId, JsonNode payload);

    CareContextLinkPending smsNotifyStatus(String requestId);

    void onDiscover(String requestId, JsonNode payload);
    void onLinkInit(String requestId, JsonNode payload);
    void onLinkConfirm(String requestId, JsonNode payload);

    void onConsentNotify(String requestId, JsonNode payload);

    void onHealthInfoRequest(String requestId, JsonNode payload);

//    void retryTransfer(String transactionId);
}