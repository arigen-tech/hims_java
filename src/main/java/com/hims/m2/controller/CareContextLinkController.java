package com.hims.m2.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hims.m1.apiResponse.ApiResponse;
import com.hims.m1.apiResponse.ResponseUtils;
import com.hims.m1.service.ApiControllerLogService;
import com.hims.m2.request.CareContextLinkRequest;
import com.hims.m2.request.CareContextNotifyRequest;
import com.hims.m2.request.SmsNotifyRequest;
import com.hims.m2.response.CareContextLinkInitiateResponse;
import com.hims.m2.response.CareContextLinkPending;
import com.hims.m2.response.CareContextLinkStatusResponse;
import com.hims.m2.service.AbdmRequestMapService;
import com.hims.m2.service.AbdmWebhookLogService;
import com.hims.m2.service.CareContextLinkService;
import com.hims.m2.util.AbdmCallbackVerifier;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.function.BiConsumer;

@Slf4j
@RestController
public class CareContextLinkController {

    // Callback paths used by ABDM (seen in the ngrok inspector). Keep ONE path per callback, and keep
    // the same three paths in JwtAuthenticationFilter.shouldNotFilter and SecurityConfig.
    private static final String P_TOKEN  = "/api/v3/hip/token/on-generate-token";
    private static final String P_ADD    = "/api/v3/link/on_carecontext";
    private static final String P_NOTIFY = "/api/v3/links/context/on-notify";

    private static final String P_SMS = "/api/v3/patients/sms/on-notify";

    private static final String P_DISCOVER     = "/api/v3/hip/patient/care-context/discover";
    private static final String P_LINK_INIT    = "/api/v3/hip/link/care-context/init";
    private static final String P_LINK_CONFIRM = "/api/v3/hip/link/care-context/confirm";

    private static final String P_CONSENT_NOTIFY = "/api/v3/consent/request/hip/notify";
    private static final String P_HI_REQUEST     = "/api/v3/hip/health-information/request";


    @Autowired private CareContextLinkService careContextLinkService;
    @Autowired private ApiControllerLogService apiControllerLogService;
    @Autowired private AbdmWebhookLogService webhookLogService;
    @Autowired private AbdmRequestMapService requestMapService;
    @Autowired private AbdmCallbackVerifier callbackVerifier;

    // ---- called by your React page ----
    @PostMapping("/api/v1/abdm/m2/link/initiate")
    public Mono<ResponseEntity<ApiResponse<CareContextLinkInitiateResponse>>> initiate(
            @Valid @RequestBody CareContextLinkRequest req) {

        Mono<ResponseEntity<ApiResponse<CareContextLinkInitiateResponse>>> result = Mono
                .fromCallable(() -> {
                    CareContextLinkInitiateResponse data = new CareContextLinkInitiateResponse();
                    data.setRequestId(careContextLinkService.initiate(req));
                    return ResponseUtils.createSuccessResponse(data, true, "Care context link request submitted.");
                })
                .subscribeOn(Schedulers.boundedElastic())      // initiate() blocks (JPA + session token)
                .map(ResponseEntity::ok)
                .onErrorResume(Exception.class, ex -> {
                    log.error("Care context link initiate failed: {}", ex.getMessage());
                    ApiResponse<CareContextLinkInitiateResponse> failure =
                            ResponseUtils.<CareContextLinkInitiateResponse>createFailureResponse(ex.getMessage(), false);
                    return Mono.just(ResponseEntity.ok(failure));
                });

        return apiControllerLogService.logMonoApi("/api/v1/abdm/m2/link/initiate", req, result);
    }

    @GetMapping("/api/v1/abdm/m2/link/status/{requestId}")
    public Mono<ResponseEntity<ApiResponse<CareContextLinkStatusResponse>>> status(@PathVariable String requestId) {
        Mono<ResponseEntity<ApiResponse<CareContextLinkStatusResponse>>> result = Mono.fromCallable(() -> {
            CareContextLinkPending p = careContextLinkService.status(requestId);
            if (p == null) {
                ApiResponse<CareContextLinkStatusResponse> notFound =
                        ResponseUtils.<CareContextLinkStatusResponse>createFailureResponse("Link request not found.", false);
                return ResponseEntity.ok(notFound);
            }
            CareContextLinkStatusResponse data = new CareContextLinkStatusResponse();
            data.setRequestId(p.getRequestId());
            data.setState(p.getStatus());
            data.setMessage(p.getMessage());
            return ResponseEntity.ok(ResponseUtils.createSuccessResponse(data, true, "Link status fetched."));
        }).subscribeOn(Schedulers.boundedElastic());

        return apiControllerLogService.logMonoApi("/api/v1/abdm/m2/link/status", requestId, result);
    }

    // ---- care context notify: new records on an already-linked visit ----
    @PostMapping("/api/v1/abdm/m2/link/notify")
    public Mono<ResponseEntity<ApiResponse<CareContextLinkInitiateResponse>>> notifyNewRecords(
            @Valid @RequestBody CareContextNotifyRequest req) {

        Mono<ResponseEntity<ApiResponse<CareContextLinkInitiateResponse>>> result = Mono
                .fromCallable(() -> {
                    CareContextLinkInitiateResponse data = new CareContextLinkInitiateResponse();
                    data.setRequestId(careContextLinkService.notifyNewRecords(req));
                    return ResponseUtils.createSuccessResponse(data, true, "Care context notify request submitted.");
                })
                .subscribeOn(Schedulers.boundedElastic())
                .map(ResponseEntity::ok)
                .onErrorResume(Exception.class, ex -> {
                    log.error("Care context notify failed: {}", ex.getMessage());
                    ApiResponse<CareContextLinkInitiateResponse> failure =
                            ResponseUtils.<CareContextLinkInitiateResponse>createFailureResponse(ex.getMessage(), false);
                    return Mono.just(ResponseEntity.ok(failure));
                });

        return apiControllerLogService.logMonoApi("/api/v1/abdm/m2/link/notify", req, result);
    }

    @GetMapping("/api/v1/abdm/m2/link/notify/status/{requestId}")
    public Mono<ResponseEntity<ApiResponse<CareContextLinkStatusResponse>>> notifyStatus(@PathVariable String requestId) {
        Mono<ResponseEntity<ApiResponse<CareContextLinkStatusResponse>>> result = Mono.fromCallable(() -> {
            CareContextLinkPending p = careContextLinkService.notifyStatus(requestId);
            if (p == null) {
                ApiResponse<CareContextLinkStatusResponse> notFound =
                        ResponseUtils.<CareContextLinkStatusResponse>createFailureResponse("Notify request not found.", false);
                return ResponseEntity.ok(notFound);
            }
            CareContextLinkStatusResponse data = new CareContextLinkStatusResponse();
            data.setRequestId(p.getRequestId());
            data.setState(p.getStatus());
            data.setMessage(p.getMessage());
            return ResponseEntity.ok(ResponseUtils.createSuccessResponse(data, true, "Notify status fetched."));
        }).subscribeOn(Schedulers.boundedElastic());

        return apiControllerLogService.logMonoApi("/api/v1/abdm/m2/link/notify/status", requestId, result);
    }

    // ---- called by the ABDM gateway ----
    @PostMapping(P_TOKEN)
    public Mono<ResponseEntity<Void>> onGenerateToken(
            @RequestBody JsonNode body,
            @RequestHeader(value = "Authorization", required = false) String auth) {
        return handleCallback(P_TOKEN, "TOKEN_GENERATE", body, auth, careContextLinkService::onGenerateToken);
    }

    @PostMapping(P_ADD)
    public Mono<ResponseEntity<Void>> onAddContexts(
            @RequestBody JsonNode body,
            @RequestHeader(value = "Authorization", required = false) String auth) {
        return handleCallback(P_ADD, "ADD_CONTEXTS", body, auth, careContextLinkService::onAddContexts);
    }

    @PostMapping(P_NOTIFY)
    public Mono<ResponseEntity<Void>> onNotify(
            @RequestBody JsonNode body,
            @RequestHeader(value = "Authorization", required = false) String auth) {
        return handleCallback(P_NOTIFY, "NOTIFY", body, auth, careContextLinkService::onNotify);
    }

    @PostMapping("/api/v1/abdm/m2/link/sms-notify")
    public Mono<ResponseEntity<ApiResponse<CareContextLinkInitiateResponse>>> smsNotify(
            @Valid @RequestBody SmsNotifyRequest req) {

        Mono<ResponseEntity<ApiResponse<CareContextLinkInitiateResponse>>> result = Mono
                .fromCallable(() -> {
                    CareContextLinkInitiateResponse data = new CareContextLinkInitiateResponse();
                    data.setRequestId(careContextLinkService.sendSmsNotify(req));
                    return ResponseUtils.createSuccessResponse(data, true, "SMS notify request submitted.");
                })
                .subscribeOn(Schedulers.boundedElastic())
                .map(ResponseEntity::ok)
                .onErrorResume(Exception.class, ex -> {
                    log.error("SMS notify failed: {}", ex.getMessage());
                    ApiResponse<CareContextLinkInitiateResponse> failure =
                            ResponseUtils.<CareContextLinkInitiateResponse>createFailureResponse(ex.getMessage(), false);
                    return Mono.just(ResponseEntity.ok(failure));
                });

        // do not pass the request (it holds the phone number) to the API log
        return apiControllerLogService.logMonoApi("/api/v1/abdm/m2/link/sms-notify", req.getPatientId(), result);
    }

    @GetMapping("/api/v1/abdm/m2/link/sms-notify/status/{requestId}")
    public Mono<ResponseEntity<ApiResponse<CareContextLinkStatusResponse>>> smsNotifyStatus(@PathVariable String requestId) {
        Mono<ResponseEntity<ApiResponse<CareContextLinkStatusResponse>>> result = Mono.fromCallable(() -> {
            CareContextLinkPending p = careContextLinkService.smsNotifyStatus(requestId);
            if (p == null) {
                ApiResponse<CareContextLinkStatusResponse> notFound =
                        ResponseUtils.<CareContextLinkStatusResponse>createFailureResponse("SMS notify request not found.", false);
                return ResponseEntity.ok(notFound);
            }
            CareContextLinkStatusResponse data = new CareContextLinkStatusResponse();
            data.setRequestId(p.getRequestId());
            data.setState(p.getStatus());
            data.setMessage(p.getMessage());
            return ResponseEntity.ok(ResponseUtils.createSuccessResponse(data, true, "SMS notify status fetched."));
        }).subscribeOn(Schedulers.boundedElastic());

        return apiControllerLogService.logMonoApi("/api/v1/abdm/m2/link/sms-notify/status", requestId, result);
    }

    @PostMapping(P_SMS)
    public Mono<ResponseEntity<Void>> onSmsNotify(
            @RequestBody JsonNode body,
            @RequestHeader(value = "Authorization", required = false) String auth) {
        return handleCallback(P_SMS, "SMS_NOTIFY", body, auth, careContextLinkService::onSmsNotify);
    }

    @PostMapping(P_DISCOVER)
    public Mono<ResponseEntity<Void>> onDiscover(@RequestBody JsonNode body,
                                                 @RequestHeader(value = "Authorization", required = false) String auth,
                                                 @RequestHeader(value = "REQUEST-ID", required = false) String reqId) {
        return handleCallback(P_DISCOVER, "DISCOVER", withRequestId(body, reqId), auth,
                careContextLinkService::onDiscover);
    }

    @PostMapping(P_LINK_INIT)
    public Mono<ResponseEntity<Void>> onLinkInit(@RequestBody JsonNode body,
                                                 @RequestHeader(value = "Authorization", required = false) String auth,
                                                 @RequestHeader(value = "REQUEST-ID", required = false) String reqId) {
        return handleCallback(P_LINK_INIT, "LINK_INIT", withRequestId(body, reqId), auth,
                careContextLinkService::onLinkInit);
    }

    @PostMapping(P_LINK_CONFIRM)
    public Mono<ResponseEntity<Void>> onLinkConfirm(@RequestBody JsonNode body,
                                                    @RequestHeader(value = "Authorization", required = false) String auth,
                                                    @RequestHeader(value = "REQUEST-ID", required = false) String reqId) {
        return handleCallback(P_LINK_CONFIRM, "LINK_CONFIRM", withRequestId(body, reqId), auth,
                careContextLinkService::onLinkConfirm);
    }

    @PostMapping(P_CONSENT_NOTIFY)
    public Mono<ResponseEntity<Void>> onConsentNotify(@RequestBody JsonNode body,
                                                      @RequestHeader(value = "Authorization", required = false) String auth,
                                                      @RequestHeader(value = "REQUEST-ID", required = false) String reqId) {
        return handleCallback(P_CONSENT_NOTIFY, "CONSENT_NOTIFY", withRequestId(body, reqId), auth,
                careContextLinkService::onConsentNotify);
    }

    @PostMapping(P_HI_REQUEST)
    public Mono<ResponseEntity<Void>> onHealthInfoRequest(@RequestBody JsonNode body,
                                                          @RequestHeader(value = "Authorization", required = false) String auth,
                                                          @RequestHeader(value = "REQUEST-ID", required = false) String reqId) {
        return handleCallback(P_HI_REQUEST, "HI_REQUEST", withRequestId(body, reqId), auth,
                careContextLinkService::onHealthInfoRequest);
    }

    // TEMPORARY: re-runs the transfer for a stored request. Remove after testing.
//    @PostMapping("/api/v1/abdm/m2/test/transfer/{txn}")
//    public Mono<ResponseEntity<String>> retryTransfer(@PathVariable String txn) {
//        return Mono.fromCallable(() -> {
//                    careContextLinkService.retryTransfer(txn);
//                    return ResponseEntity.ok("Transfer finished for " + txn + ". Check abdm_hie_request.message");
//                })
//                .subscribeOn(Schedulers.boundedElastic());
//    }

    /**
     * Verify ABDM's token FIRST -> persist -> skip duplicates -> process -> record outcome.
     * Always 202, except 401 when verify-mode=ENFORCE and the token is invalid. A rejected call stores
     * only a small row without payload, so an unauthenticated caller cannot write its own data to the log.
     * Runs on boundedElastic because everything inside is blocking (JPA, WebClient.block()).
     */
    private Mono<ResponseEntity<Void>> handleCallback(String path, String eventType, JsonNode body, String authHeader,
                                                      BiConsumer<String, JsonNode> handler) {
        return Mono.<ResponseEntity<Void>>fromCallable(() -> {
                    String requestId = extractRequestId(body);

                    AbdmCallbackVerifier.Outcome v = callbackVerifier.verify(authHeader);
                    if (!v.ok()) {
                        log.warn("{} callback token check failed requestId={}: {}", eventType, requestId, v.reason());
                        if (callbackVerifier.enforcing()) {
                            Long rejectedId = webhookLogService.record(path, eventType, null, null, null);
                            webhookLogService.mark(rejectedId, "REJECTED", v.reason());
                            return ResponseEntity.<Void>status(401).build();
                        }
                    }

                    String patientId = null;
                    try {
                        if (requestId != null) patientId = requestMapService.findPatientId(requestId);
                    } catch (Exception e) {
                        log.warn("{} callback: no patient found for requestId={} ({})",
                                eventType, requestId, e.getMessage());
                    }
                    Long logId = webhookLogService.record(path, eventType, requestId, patientId, body);
                    log.info("{} callback received requestId={} logId={}", eventType, requestId, logId);

                    try {
                        if (webhookLogService.alreadyProcessed(path, requestId, logId)) {
                            webhookLogService.mark(logId, "DUPLICATE", null);
                            return ResponseEntity.<Void>accepted().build();
                        }
                        handler.accept(requestId, body);
                        webhookLogService.mark(logId, "PROCESSED", null);
                    } catch (Exception e) {
                        log.error("{} processing failed requestId={}", eventType, requestId, e);
                        webhookLogService.mark(logId, "FAILED", e.getMessage());
                    }
                    return ResponseEntity.<Void>accepted().build();   // 202 so ABDM does not keep retrying
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    private String extractRequestId(JsonNode body) {
        // Real v3 callbacks put it at response.requestId (seen in the ngrok inspector); keep fallbacks.
        for (String field : new String[]{"response", "resp"}) {
            String id = body.path(field).path("requestId").asText(null);
            if (id != null && !id.isBlank()) return id;
        }
        String id = body.path("requestId").asText(null);
        return (id == null || id.isBlank()) ? null : id;
    }

    /** ABDM's inbound calls may carry the request id only in the REQUEST-ID header. Copy it into the body. */
    private JsonNode withRequestId(JsonNode body, String headerValue) {
        if (body instanceof ObjectNode o && !o.hasNonNull("requestId")
                && headerValue != null && !headerValue.isBlank()) {
            o.put("requestId", headerValue);
        }
        return body;
    }
}