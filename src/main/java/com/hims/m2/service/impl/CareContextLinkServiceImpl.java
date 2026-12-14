package com.hims.m2.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hims.entity.Patient;
import com.hims.entity.PatientAbhaMapping;
import com.hims.entity.repository.OpdPatientDetailRepository;
import com.hims.entity.repository.PatientRepository;
import com.hims.m2.crypto.AbdmDataEncryptor;
import com.hims.m2.entity.*;
import com.hims.m2.entity.Repository.*;
import com.hims.m2.fhir.DiagnosticReportBundleBuilder;
import com.hims.m2.fhir.OpConsultationBundleBuilder;
import com.hims.m2.request.CareContextLinkRequest;
import com.hims.m2.request.CareContextNotifyRequest;
import com.hims.m2.response.CareContextLinkPending;
import com.hims.m2.service.AbdmRequestMapService;
import com.hims.m2.service.AbdmWebhookLogService;
import com.hims.m2.service.CareContextLinkService;
import com.hims.m2.service.VisitHiTypeService;
import com.hims.m2.util.TokenCrypto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.scheduler.Schedulers;
import com.hims.m2.source.CareContextRef;
import com.hims.m2.source.CareContextSource;
import com.hims.m2.source.CareContextSources;

import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class CareContextLinkServiceImpl implements CareContextLinkService {

    static final String EV_TOKEN = "TOKEN_GENERATE";
    static final String EV_LINK = "ADD_CONTEXTS";
    static final String EV_NOTIFY = "NOTIFY";

    static final String EV_SMS = "SMS_NOTIFY";

    static final String EV_DISCOVER = "DISCOVER_RESPONSE";
    static final String EV_INIT     = "LINK_INIT_RESPONSE";
    static final String EV_CONFIRM  = "LINK_CONFIRM_RESPONSE";

    static final String EV_CONSENT_ACK = "CONSENT_ON_NOTIFY";

    static final String EV_HI_ACK = "HI_ON_REQUEST";
    static final String EV_HI_NOTIFY = "HI_NOTIFY";

    private static final List<String> IN_FLIGHT = List.of("TOKEN_REQUESTED", "LINK_REQUESTED");
    private static final int GUARD_MINUTES = 10;       // same window as the timeout job
    private static final int TOKEN_MIN_DAYS_LEFT = 1;  // do not reuse a token that expires within a day

    @Value("${abdm.m2.link-auth-type:DIRECT}") private String linkAuthType;
    @Value("${abdm.urls.gateway-session}") private String sessionUrl;
    @Value("${abdm.urls.m2-token-generate}") private String tokenUrl;
    @Value("${abdm.urls.m2-link-care-context}") private String linkUrl;
    @Value("${abdm.urls.m2-notify:https://dev.abdm.gov.in/api/hiecm/hip/v3/link/context/notify}") private String notifyUrl;

    @Value("${abdm.urls.m2-on-discover:https://dev.abdm.gov.in/api/hiecm/user-initiated-linking/v3/patient/care-context/on-discover}")
    private String onDiscoverUrl;
    @Value("${abdm.urls.m2-on-init:https://dev.abdm.gov.in/api/hiecm/user-initiated-linking/v3/link/care-context/on-init}")
    private String onInitUrl;
    @Value("${abdm.urls.m2-on-confirm:https://dev.abdm.gov.in/api/hiecm/user-initiated-linking/v3/link/care-context/on-confirm}")
    private String onConfirmUrl;

    @Value("${abdm.urls.m2-sms-notify:https://dev.abdm.gov.in/api/hiecm/hip/v3/link/patient/links/sms/notify2}") private String smsNotifyUrl;

    @Value("${abdm.urls.m2-consent-on-notify:https://dev.abdm.gov.in/api/hiecm/consent/v3/request/hip/on-notify}")
    private String consentOnNotifyUrl;

    @Value("${abdm.urls.m2-hi-on-request:https://dev.abdm.gov.in/api/hiecm/data-flow/v3/health-information/hip/on-request}")
    private String hiOnRequestUrl;
    @Value("${abdm.urls.m2-hi-notify:https://dev.abdm.gov.in/api/hiecm/data-flow/v3/health-information/notify}")
    private String hiNotifyUrl;

    @Value("${abdm.client.id}") private String clientId;
    @Value("${abdm.client.secret}") private String clientSecret;
    @Value("${abdm.m2.hip-id:}") private String hipId;
    @Value("${abdm.m2.cm-id:sbx}") private String cmId;
    /** true = refuse a link request whose patient/visit ids do not exist in our own tables. */
    @Value("${abdm.m2.validate-clinical-ids:false}") private boolean validateClinicalIds;

    private final AbdmLinkRequestRepository linkRepo;
    private final AbdmLinkCareContextRepository contextRepo;
    private final AbdmLinkTokenRepository tokenRepo;
    private final AbdmVisitLinkRepository visitLinkRepo;
    private final AbdmAbhaMappingRepository mappingRepo;
    private final AbdmLinkNotifyRepository notifyRepo;
    private final AbdmSmsNotifyRepository smsRepo;
    private final PatientRepository patientRepo;

    private final AbdmHieConsentRepository consentRepo;

    private final AbdmPatientLinkRepository patientLinkRepo;

    private final AbdmHieRequestRepository hiRequestRepo;

    private final AbdmHieRequestDtRepository abdmHieRequestDtRepository;

    private final OpdPatientDetailRepository opdPatientDetailRepo;
    private final AbdmRequestMapService requestMapService;
    private final AbdmWebhookLogService webhookLogService;
    private final TokenCrypto tokenCrypto;

    private final OpConsultationBundleBuilder bundleBuilder;

    private final DiagnosticReportBundleBuilder diagBuilder;

    /** Says which record types (OPD consultation / verified lab result) a visit can share right now. */
    private final VisitHiTypeService hiTypes;

    private final CareContextSources sources;

    private final ObjectMapper objectMapper;

    private final WebClient webClient = WebClient.create();

    /** ABDM wants UTC with exactly 3 millisecond digits, e.g. 2026-11-20T10:15:30.123Z. */
    private static final DateTimeFormatter TS_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private static String ts() {
        return TS_FORMAT.format(Instant.now());
    }

    /** OTP expiry shown to ABDM: 15 minutes from now, same 3-digit-millisecond UTC format. */
    private static String timestampAfter15Minutes() {
        return TS_FORMAT.format(Instant.now().plusSeconds(15 * 60));
    }

    private volatile String sessionToken;
    private volatile Instant sessionExpiresAt = Instant.EPOCH;


    private record OutBundle(String ref, String type, String json) {}

    // ------------------------------------------------------------------
    // 1) UI -> us -> ABDM
    //    reuse a stored link token if we have one, otherwise generate it
    // ------------------------------------------------------------------
    @Override
    public String initiate(CareContextLinkRequest req) {
        if (hipId == null || hipId.isBlank()) {
            throw new IllegalStateException("abdm.m2.hip-id is empty. Set ABDM_M2_HIP_ID.");
        }

        // Overlap guard: never send a second request while one for this ABHA address is pending.
        linkRepo.findFirstByAbhaAddressAndStatusInAndUpdatedAtAfter(
                        req.getAbhaAddress(), IN_FLIGHT, LocalDateTime.now().minusMinutes(GUARD_MINUTES))
                .ifPresent(r -> {
                    throw new IllegalStateException("A link request for this ABHA address is already in progress"
                            + " (requestId=" + r.getRequestId() + "). Please wait for it to finish.");
                });

        if (validateClinicalIds) validateClinicalIds(req);
        validateContexts(req);

        String requestId = UUID.randomUUID().toString();

        AbdmLinkRequest row = new AbdmLinkRequest();
        row.setRequestId(requestId);
        row.setPatientId(req.getPatientId());
        row.setAbhaAddress(req.getAbhaAddress());
        row.setAbhaNumber(req.getAbhaNumber());
        row.setRequestJson(toJson(req));
        row.setStatus("TOKEN_REQUESTED");
        linkRepo.save(row);                                   // saved BEFORE calling ABDM

        // one row per visit (referenceNumber) so each can be tracked and looked up later
        List<AbdmLinkCareContext> visits = new ArrayList<>();
        for (CareContextLinkRequest.Ctx c : req.getCareContexts()) {
            AbdmLinkCareContext v = new AbdmLinkCareContext();
            v.setId(UUID.randomUUID().toString());
            v.setRequestId(requestId);
            v.setPatientId(req.getPatientId());
            v.setAbhaAddress(req.getAbhaAddress());
            v.setReferenceNumber(c.getReferenceNumber());
            v.setSource(c.getSource().trim().toUpperCase());
            v.setSourceId(Long.valueOf(c.getSourceId().trim()));
            v.setDisplay(c.getDisplay());
            v.setHiType(c.getHiType());
            v.setStatus("TOKEN_REQUESTED");
            visits.add(v);
        }
        contextRepo.saveAll(visits);

        Optional<String> stored = storedLinkToken(req.getPatientId(), req.getAbhaAddress());
        if (stored.isPresent()) {
            log.info("Reusing stored link token for patient={} requestId={}", req.getPatientId(), requestId);
            sendLink(row, req, stored.get());                 // skips generate-token completely
            return requestId;
        }

        requestMapService.save(requestId, req.getPatientId(), req.getAbhaAddress(), EV_TOKEN);

        Map<String, Object> body = new HashMap<>();
        body.put("abhaNumber", abdmAbhaNumber(req.getAbhaNumber()));   // plain digits, no dashes
        body.put("abhaAddress", req.getAbhaAddress());
        body.put("name", req.getPatientName());
        body.put("gender", req.getGender());
        body.put("yearOfBirth", req.getYearOfBirth());

        post(tokenUrl, EV_TOKEN, requestId, req.getPatientId(), null, body);
        return requestId;
    }

    // ------------------------------------------------------------------
    // 2) ABDM callback: on-generate-token -> store the token, then add-contexts
    // ------------------------------------------------------------------
    @Override
    public void onGenerateToken(String requestId, JsonNode payload) {
        AbdmLinkRequest row = requestId == null ? null : linkRepo.findById(requestId).orElse(null);
        if (row == null) { log.warn("onGenerateToken: unknown requestId {}", requestId); return; }

        JsonNode err = payload.get("error");
        boolean hasError = err != null && !err.isNull();
        String linkToken = payload.hasNonNull("linkToken") ? payload.get("linkToken").asText() : null;
        if (hasError || linkToken == null) {
            update(row, "FAILED", hasError ? err.toString() : "No link token returned");
            return;
        }

        storeLinkToken(row, linkToken);                       // valid ~6 months: reuse for later visits
        sendLink(row, fromJson(row.getRequestJson()), linkToken);
    }

    // ------------------------------------------------------------------
    // 3) ABDM callback: on-carecontext -> final result
    // ------------------------------------------------------------------
    @Override
    public void onAddContexts(String requestId, JsonNode payload) {
        AbdmLinkRequest row = requestId == null ? null
                : linkRepo.findByLinkRequestId(requestId).or(() -> linkRepo.findById(requestId)).orElse(null);
        if (row == null) { log.warn("onAddContexts: unknown requestId {}", requestId); return; }

        JsonNode err = payload.get("error");
        if (err != null && !err.isNull()) {
            update(row, "FAILED", err.toString());
            forgetToken(row);                                 // maybe the token is bad: regenerate next time
        } else {
            // ABDM's callback carries e.g. status = "Successfully Linked care context"
            update(row, "LINKED", payload.hasNonNull("status") ? payload.get("status").asText() : null);
            markClinicalRecordsLinked(row);                   // our own visit / patient tables
        }
    }

    @Override
    public CareContextLinkPending status(String requestId) {
        return linkRepo.findById(requestId).map(r -> {
            CareContextLinkPending p = new CareContextLinkPending();
            p.setRequestId(r.getRequestId());
            p.setStatus(r.getStatus());
            p.setMessage(r.getMessage());
            return p;
        }).orElse(null);
    }

    private AbdmHieRequestDt item(String txn, String[] pair, CareContextRef.Ref ref, String hiType,
                                  String status, String message) {
        AbdmHieRequestDt i = new AbdmHieRequestDt();
        i.setTransactionId(txn);
        i.setCareContext(pair[0] + "/" + pair[1]);
        i.setPatientId(parseId(pair[0]));
        if (ref != null) {
            i.setSource(ref.source());
            i.setSourceId(ref.id());
            i.setVisitId(visitIdOf(ref));          // null when the source record has no visit
        }
        i.setHiType(hiType);
        i.setStatus(status);
        i.setMessage(message == null ? null : shorten(message));
        return i;
    }
    // ------------------------------------------------------------------
    // 4) New records on an already-linked visit -> tell ABDM (care context notify)
    //    Uses the stored link token (X-LINK-TOKEN): no generate-token call needed.
    // ------------------------------------------------------------------
    @Override
    public String notifyNewRecords(CareContextNotifyRequest req) {
        if (hipId == null || hipId.isBlank()) {
            throw new IllegalStateException("abdm.m2.hip-id is empty. Set ABDM_M2_HIP_ID.");
        }
        if (!contextRepo.existsByPatientIdAndReferenceNumberAndStatus(
                req.getPatientId(), req.getReferenceNumber(), "LINKED")) {
            throw new IllegalStateException("Visit " + req.getReferenceNumber() + " of patient "
                    + req.getPatientId() + " is not linked yet. Link it before sending a notify.");
        }
        String linkToken = storedLinkToken(req.getPatientId(), req.getAbhaAddress())
                .orElseThrow(() -> new IllegalStateException(
                        "No valid stored link token for this patient and ABHA address. Link a visit first."));

        String requestId = UUID.randomUUID().toString();

        AbdmLinkNotify n = new AbdmLinkNotify();
        n.setRequestId(requestId);
        n.setPatientId(req.getPatientId());
        n.setAbhaAddress(req.getAbhaAddress());
        n.setReferenceNumber(req.getReferenceNumber());
        n.setHiTypes(String.join(",", req.getHiTypes()));
        n.setStatus("NOTIFY_REQUESTED");
        notifyRepo.save(n);                                   // saved BEFORE calling ABDM
        requestMapService.save(requestId, req.getPatientId(), req.getAbhaAddress(), EV_NOTIFY);

        Map<String, Object> careContext = new HashMap<>();
        careContext.put("patientReference", req.getPatientId());
        careContext.put("careContextReference", req.getReferenceNumber());

        Map<String, Object> notification = new HashMap<>();
        notification.put("patient", Map.of("id", req.getAbhaAddress()));
        notification.put("careContext", careContext);
        notification.put("hiTypes", req.getHiTypes());
        notification.put("date", ts());
        notification.put("hip", Map.of("id", hipId));

        post(notifyUrl, EV_NOTIFY, requestId, req.getPatientId(), linkToken, Map.of("notification", notification));
        return requestId;
    }

    /** Only used if ABDM sends a notify callback (path/body to be confirmed in the ngrok inspector). */
    @Override
    public void onNotify(String requestId, JsonNode payload) {
        AbdmLinkNotify n = requestId == null ? null : notifyRepo.findById(requestId).orElse(null);
        if (n == null) { log.warn("onNotify: unknown requestId {}", requestId); return; }

        // Real callback body: {"acknowledgement":{"status":"SUCCESS"},"response":{"requestId":"..."}}
        JsonNode err = payload.get("error");
        String ack = payload.path("acknowledgement").path("status").asText(null);
        if (err != null && !err.isNull()) {
            setNotifyState(n, "FAILED", err.toString());
        } else if (ack != null && !"SUCCESS".equalsIgnoreCase(ack)) {
            setNotifyState(n, "FAILED", "ABDM acknowledgement: " + ack);
        } else {
            setNotifyState(n, "NOTIFIED", ack);               // message = SUCCESS
        }
    }

    @Override
    public CareContextLinkPending notifyStatus(String requestId) {
        return notifyRepo.findById(requestId).map(n -> {
            CareContextLinkPending p = new CareContextLinkPending();
            p.setRequestId(n.getRequestId());
            p.setStatus(n.getStatus());
            p.setMessage(n.getMessage());
            return p;
        }).orElse(null);
    }

    private void setNotifyState(AbdmLinkNotify n, String status, String message) {
        n.setStatus(status);
        n.setMessage(message == null ? null : (message.length() > 1000 ? message.substring(0, 1000) : message));
        notifyRepo.save(n);
    }

    /** ABDM answered 202. Do not overwrite a later NOTIFIED / FAILED written by the callback. */
    private void notifyAccepted(String requestId) {
        try {
            notifyRepo.findById(requestId)
                    .filter(n -> "NOTIFY_REQUESTED".equals(n.getStatus()))
                    .ifPresent(n -> setNotifyState(n, "NOTIFY_ACCEPTED", null));
        } catch (Exception e) {
            log.error("Could not mark notify {} accepted: {}", requestId, e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // 5) Deep linking: ask ABDM to SMS the patient that records can be linked
    // ------------------------------------------------------------------
    @Override
    public String sendSmsNotify(com.hims.m2.request.SmsNotifyRequest req) {
        if (hipId == null || hipId.isBlank()) {
            throw new IllegalStateException("abdm.m2.hip-id is empty. Set ABDM_M2_HIP_ID.");
        }
        String requestId = UUID.randomUUID().toString();

        com.hims.m2.entity.AbdmSmsNotify s = new com.hims.m2.entity.AbdmSmsNotify();
        s.setRequestId(requestId);
        s.setPatientId(req.getPatientId());
        s.setPhoneMasked(maskPhone(req.getPhoneNo()));
        s.setStatus("SMS_REQUESTED");
        smsRepo.save(s);                                      // saved BEFORE calling ABDM
        requestMapService.save(requestId, req.getPatientId(), null, EV_SMS);

        Map<String, Object> hip = new HashMap<>();
        hip.put("name", req.getHipName());
        hip.put("id", hipId);

        Map<String, Object> notification = new HashMap<>();
        notification.put("phoneNo", req.getPhoneNo());
        notification.put("hip", hip);

        Map<String, Object> body = new HashMap<>();
        body.put("requestId", requestId);                     // same id as the REQUEST-ID header
        body.put("timestamp", ts());
        body.put("notification", notification);

        post(smsNotifyUrl, EV_SMS, requestId, req.getPatientId(), null, body);
        return requestId;
    }

    @Override
    public void onSmsNotify(String requestId, JsonNode payload) {
        com.hims.m2.entity.AbdmSmsNotify s = requestId == null ? null : smsRepo.findById(requestId).orElse(null);
        if (s == null) { log.warn("onSmsNotify: unknown requestId {}", requestId); return; }

        JsonNode err = payload.get("error");
        String ack = payload.path("acknowledgement").path("status").asText(null);
        if (err != null && !err.isNull()) {
            setSmsState(s, "FAILED", err.toString());
        } else if (ack != null && !"SUCCESS".equalsIgnoreCase(ack)) {
            setSmsState(s, "FAILED", "ABDM acknowledgement: " + ack);
        } else {
            setSmsState(s, "SMS_SENT", ack);
        }
    }

    @Override
    public CareContextLinkPending smsNotifyStatus(String requestId) {
        return smsRepo.findById(requestId).map(s -> {
            CareContextLinkPending p = new CareContextLinkPending();
            p.setRequestId(s.getRequestId());
            p.setStatus(s.getStatus());
            p.setMessage(s.getMessage());
            return p;
        }).orElse(null);
    }

    private void setSmsState(com.hims.m2.entity.AbdmSmsNotify s, String status, String message) {
        s.setStatus(status);
        s.setMessage(message == null ? null : (message.length() > 1000 ? message.substring(0, 1000) : message));
        smsRepo.save(s);
    }

    // ------------------------------------------------------------------
    // 6) Patient-initiated linking: discover -> link init -> link confirm
    // ------------------------------------------------------------------

    /**
     * Offers every unlinked visit of the matched patient with the record type it can really share:
     * OPConsultation (OPD record or prescription) or DiagnosticReport (verified lab result, e.g. a lab-only visit).
     * A visit with nothing to share yet is not offered. One "patient" object per hiType.
     */
    @Override
    public void onDiscover(String requestId, JsonNode payload) {
        String txn = payload.path("transactionId").asText(null);
        JsonNode p = payload.path("patient");
        String name = p.path("name").asText("");
        String gender = p.path("gender").asText(null);
        int yob = p.path("yearOfBirth").asInt(0);

        String mobile = null;
        for (String group : new String[]{"verifiedIdentifiers", "unverifiedIdentifiers"}) {
            for (JsonNode i : p.path(group)) {
                if ("MOBILE".equalsIgnoreCase(i.path("type").asText())) mobile = last10(i.path("value").asText());
                if (mobile != null) break;
            }
            if (mobile != null) break;
        }

        Map<String, Object> resp = new HashMap<>();
        resp.put("requestId", requestId);

        Map<String, Object> body = new HashMap<>();
        body.put("requestId", UUID.randomUUID().toString());
        body.put("timestamp", ts());
        body.put("transactionId", txn);
        body.put("response", resp);

        try {
            List<Patient> matches = new ArrayList<>();
            if (mobile != null) {
                for (Patient pt : patientRepo.findByMobileWithGender(mobile)) {
                    if (yob > 0 && pt.getPatientDob() != null && pt.getPatientDob().getYear() != yob) continue;
                    if (gender != null && !gender.equalsIgnoreCase(genderCode(pt))) continue;
                    matches.add(pt);
                }
            }
            if (matches.size() != 1) {                           // none, or ambiguous: do not guess
                throw new IllegalStateException(matches.isEmpty()
                        ? "No matching patient found" : "Multiple patients matched");
            }
            Patient pt = matches.get(0);

            // every enabled source lists its own unlinked, final records; one "patient" object per hiType
            Map<String, List<Map<String, Object>>> byType = new LinkedHashMap<>();
            for (CareContextSource src : sources.all()) {
                if (!src.enabled()) continue;
                for (CareContextSource.Candidate cand : src.findUnlinked(pt.getId())) {
                    Map<String, Object> ctx = new HashMap<>();
                    ctx.put("referenceNumber", CareContextRef.of(src.code(), String.valueOf(cand.id())));
                    ctx.put("display", cand.display());
                    byType.computeIfAbsent(src.hiType(), k -> new ArrayList<>()).add(ctx);
                }
            }
            if (byType.isEmpty()) throw new IllegalStateException("No care contexts available to link");

            List<Map<String, Object>> patients = new ArrayList<>();
            for (Map.Entry<String, List<Map<String, Object>>> e : byType.entrySet()) {
                Map<String, Object> patient = new HashMap<>();
                patient.put("referenceNumber", String.valueOf(pt.getId()));
                patient.put("display", name.isBlank() ? "Patient " + pt.getId() : name);
                patient.put("careContexts", e.getValue());
                patient.put("hiType", e.getKey());
                patient.put("count", e.getValue().size());
                patient.put("matchedBy", List.of("MOBILE"));
                patients.add(patient);
            }
            body.put("patient", patients);
        } catch (Exception e) {
            log.warn("Discover rejected: {}", e.toString());
            Map<String, Object> err = new HashMap<>();
            err.put("code", 1000);
            err.put("message", String.valueOf(e.getMessage()));
            body.put("error", err);
        }
        post(onDiscoverUrl, EV_DISCOVER, (String) body.get("requestId"), null, null, body);
    }

    private static String last10(String v) {
        String d = v == null ? "" : v.replaceAll("\\D", "");
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }

    /** ABDM wants M / F / O. Adjust the getter to your MasGender field. */
    private String genderCode(Patient pt) {
        if (pt.getPatientGender() == null) return null;
        String n = pt.getPatientGender().getGenderName();      // <-- your field name
        if (n == null || n.isBlank()) return null;
        char c = Character.toUpperCase(n.trim().charAt(0));
        return (c == 'M' || c == 'F') ? String.valueOf(c) : "O";
    }

    @Override
    public void onLinkInit(String requestId, JsonNode payload) {
        String txn = payload.path("transactionId").asText(null);
        String abhaAddress = payload.path("abhaAddress").asText(null);

        // v3 sends "patient" as an array; accept an object too
        List<JsonNode> patients = new ArrayList<>();
        JsonNode pn = payload.path("patient");
        if (pn.isArray()) pn.forEach(patients::add);
        else if (!pn.isMissingNode() && !pn.isNull()) patients.add(pn);

        Map<String, Object> resp = new HashMap<>();
        resp.put("requestId", requestId);

        Map<String, Object> body = new HashMap<>();
        body.put("requestId", UUID.randomUUID().toString());
        body.put("timestamp", ts());
        body.put("transactionId", txn);
        body.put("response", resp);

        try {
            if (patients.isEmpty()) throw new IllegalStateException("No patient in link init request");
            if (abhaAddress == null) abhaAddress = patients.get(0).path("id").asText(null);

            String patientRef = patients.get(0).path("referenceNumber").asText(null);
            if (patientRef == null) throw new IllegalStateException("Missing patient referenceNumber");
            Long pid = Long.valueOf(patientRef.trim());

            // every selected care context must be a known source, belong to the patient and be final
            List<String> refs = new ArrayList<>();
            for (JsonNode pt : patients) {
                for (JsonNode c : pt.path("careContexts")) {
                    String raw = c.path("referenceNumber").asText(null);
                    if (raw == null) continue;
                    CareContextRef.Ref ref = CareContextRef.parse(raw);
                    if (ref == null) throw new IllegalStateException("Unknown care context " + raw);
                    CareContextSource src = sources.require(ref.source());
                    if (!src.belongsToPatient(ref.id(), pid)) {
                        throw new IllegalStateException(raw + " does not belong to patient " + pid);
                    }
                    if (!src.isReady(ref.id())) {
                        throw new IllegalStateException(raw + " is not final yet");
                    }
                    String canonical = CareContextRef.of(ref.source(), String.valueOf(ref.id()));
                    if (!refs.contains(canonical)) refs.add(canonical);
                }
            }
            if (refs.isEmpty()) throw new IllegalStateException("No care contexts selected");

            AbdmPatientLink l = new AbdmPatientLink();
            l.setLinkRefNumber(UUID.randomUUID().toString());
            l.setTransactionId(txn);
            l.setPatientId(String.valueOf(pid));
            String display = patients.get(0).path("display").asText(null);
            l.setPatientDisplay((display == null || display.isBlank()) ? "Patient " + pid : display);
            l.setAbhaAddress(abhaAddress);
            l.setVisitIds(String.join(",", refs));               // now "OPD-12,LAB-884"
            l.setStatus("INIT_SENT");
            l.setExpiresAt(LocalDateTime.now().plusMinutes(15));

            // DIRECT: we generate and check the OTP ourselves. MEDIATE: ABDM handles it, so nothing is generated.
            if ("DIRECT".equalsIgnoreCase(linkAuthType)) {
                String otp = String.format("%06d", new java.security.SecureRandom().nextInt(1_000_000));
                l.setOtpHash(sha256(otp));
                log.info("SANDBOX ONLY - link OTP for patient {} = {}", pid, otp);   // replace with a real SMS sender later
            }

            patientLinkRepo.save(l);                              // saved BEFORE calling ABDM

            Map<String, Object> meta = new HashMap<>();
            meta.put("communicationMedium", "MOBILE");
            meta.put("communicationHint", "mobile number");
            meta.put("communicationExpiry", timestampAfter15Minutes());

            Map<String, Object> link = new HashMap<>();
            link.put("referenceNumber", l.getLinkRefNumber());
            link.put("authenticationType", linkAuthType);         // DIRECT or MEDIATE, from application.properties
            link.put("meta", meta);
            body.put("link", link);
        } catch (Exception e) {
            log.warn("Link init rejected: {}", e.toString());
            Map<String, Object> err = new HashMap<>();
            err.put("code", 1000);
            err.put("message", String.valueOf(e.getMessage()));
            body.put("error", err);
        }
        post(onInitUrl, EV_INIT, (String) body.get("requestId"), null, null, body);
    }

    @Override
    public void onLinkConfirm(String requestId, JsonNode payload) {
        String txn = payload.path("transactionId").asText(null);

        String linkRef = payload.path("confirmation").path("linkRefNumber").asText(null);
        if (linkRef == null) linkRef = payload.path("linkRefNumber").asText(null);

        Map<String, Object> resp = new HashMap<>();
        resp.put("requestId", requestId);

        Map<String, Object> body = new HashMap<>();
        body.put("requestId", UUID.randomUUID().toString());
        body.put("timestamp", ts());
        body.put("response", resp);

        try {
            AbdmPatientLink l = linkRef == null ? null : patientLinkRepo.findById(linkRef).orElse(null);
            if (l == null || !"INIT_SENT".equals(l.getStatus()) || l.getExpiresAt().isBefore(LocalDateTime.now())) {
                throw new IllegalStateException("Unknown, expired or already used link reference");
            }

            // the confirm body has no transactionId: use the one stored at init
            if (txn == null) txn = l.getTransactionId();
            body.put("transactionId", txn);

            // verify the OTP ourselves (authenticationType = DIRECT). With MEDIATE, ABDM has already checked it.
            if ("DIRECT".equalsIgnoreCase(linkAuthType)) {
                String token = payload.path("confirmation").path("token").asText(null);
                if (l.getOtpAttempts() >= 3) throw new IllegalStateException("Too many wrong OTP attempts");
                if (token == null || !sha256(token.trim()).equals(l.getOtpHash())) {
                    l.setOtpAttempts(l.getOtpAttempts() + 1);
                    patientLinkRepo.save(l);
                    throw new IllegalStateException("Invalid OTP");
                }
            }

            LocalDateTime now = LocalDateTime.now();
            Long pid = Long.valueOf(l.getPatientId());
            Map<String, List<Map<String, Object>>> byType = new LinkedHashMap<>();

            // stored references are "OPD-12,LAB-884"; old rows may hold bare visit ids, which parse as OPD
            for (String raw : l.getVisitIds().split(",")) {
                CareContextRef.Ref ref = CareContextRef.parse(raw);
                if (ref == null) throw new IllegalStateException("Unknown care context " + raw);
                CareContextSource src = sources.require(ref.source());
                String reference = CareContextRef.of(ref.source(), String.valueOf(ref.id()));
                String display = contextLabel(ref);

                src.markLinked(ref.id(), pid, now);

                // so notifyNewRecords can find this care context later
                AbdmLinkCareContext cc = new AbdmLinkCareContext();
                cc.setId(UUID.randomUUID().toString());
                cc.setRequestId(l.getLinkRefNumber());
                cc.setPatientId(l.getPatientId());
                cc.setAbhaAddress(l.getAbhaAddress());
                cc.setReferenceNumber(reference);
                cc.setSource(ref.source());
                cc.setSourceId(ref.id());
                cc.setDisplay(display);
                cc.setHiType(src.hiType());
                cc.setStatus("LINKED");
                cc.setLinkedAt(now);
                contextRepo.save(cc);

                Map<String, Object> ctx = new HashMap<>();
                ctx.put("referenceNumber", reference);
                ctx.put("display", display);
                byType.computeIfAbsent(src.hiType(), k -> new ArrayList<>()).add(ctx);
            }
            mappingRepo.setAbhaAddressIfEmpty(pid, l.getAbhaAddress(), now);
            l.setStatus("LINKED");
            patientLinkRepo.save(l);

            // one "patient" object per hiType
            List<Map<String, Object>> patients = new ArrayList<>();
            for (Map.Entry<String, List<Map<String, Object>>> e : byType.entrySet()) {
                Map<String, Object> patient = new HashMap<>();
                patient.put("referenceNumber", l.getPatientId());
                patient.put("display", (l.getPatientDisplay() == null || l.getPatientDisplay().isBlank())
                        ? "Patient " + l.getPatientId() : l.getPatientDisplay());
                patient.put("careContexts", e.getValue());
                patient.put("hiType", e.getKey());
                patient.put("count", e.getValue().size());
                patients.add(patient);
            }
            body.put("patient", patients);
        } catch (Exception e) {
            log.warn("Link confirm rejected: {}", e.toString());
            if (!body.containsKey("transactionId")) body.put("transactionId", txn);   // may be null, HashMap allows it
            Map<String, Object> err = new HashMap<>();
            err.put("code", 1000);
            err.put("message", String.valueOf(e.getMessage()));
            body.put("error", err);
        }
        post(onConfirmUrl, EV_CONFIRM, (String) body.get("requestId"), null, null, body);
    }

    private static String sha256(String s) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(d);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    // ------------------------------------------------------------------
    // 7) Consent notification and health information request (data transfer)
    // ------------------------------------------------------------------
    @Override
    public void onConsentNotify(String requestId, JsonNode payload) {
        JsonNode n = payload.path("notification");
        String consentId = n.path("consentId").asText(null);
        if (consentId == null) throw new IllegalStateException("Consent notify without consentId");

        AbdmHieConsent c = consentRepo.findById(consentId).orElseGet(() -> {
            AbdmHieConsent x = new AbdmHieConsent();
            x.setConsentId(consentId);
            return x;
        });
        c.setStatus(n.path("status").asText("UNKNOWN"));

        JsonNode d = n.path("consentDetail");            // a revoke may come without detail
        if (d.isObject()) {
            c.setAbhaAddress(d.path("patient").path("id").asText(null));
            c.setHipId(d.path("hip").path("id").asText(null));
            c.setPurposeCode(d.path("purpose").path("code").asText(null));

            List<String> cc = new ArrayList<>();
            for (JsonNode x : d.path("careContexts"))
                cc.add(x.path("patientReference").asText() + "/" + x.path("careContextReference").asText());
            c.setCareContexts(String.join(",", cc));

            List<String> hi = new ArrayList<>();
            d.path("hiTypes").forEach(t -> hi.add(t.asText()));
            c.setHiTypes(String.join(",", hi));

            c.setDateFrom(parseInstant(d.path("permission").path("dateRange").path("from").asText(null)));
            c.setDateTo(parseInstant(d.path("permission").path("dateRange").path("to").asText(null)));
            c.setDataEraseAt(parseInstant(d.path("permission").path("dataEraseAt").asText(null)));
        }
        consentRepo.save(c);                              // saved BEFORE calling ABDM

        Map<String, Object> ack = new HashMap<>();
        ack.put("status", "OK");
        ack.put("consentId", consentId);

        Map<String, Object> resp = new HashMap<>();
        resp.put("requestId", requestId);

        Map<String, Object> body = new HashMap<>();
        body.put("acknowledgement", ack);          // an object, not List.of(ack)
        body.put("response", resp);

        String outId = UUID.randomUUID().toString();    // goes into the REQUEST-ID header only
        post(consentOnNotifyUrl, EV_CONSENT_ACK, outId, null, null, body);
    }

    private static Instant parseInstant(String s) {
        try { return (s == null || s.isBlank()) ? null : Instant.parse(s); } catch (Exception e) { return null; }
    }

    @Override
    public void onHealthInfoRequest(String requestId, JsonNode payload) {

        String txn = payload.path("transactionId").asText(null);
        JsonNode hi = payload.path("hiRequest");
        String consentId = hi.path("consent").path("id").asText(null);
        String pushUrl = hi.path("dataPushUrl").asText(null);
        JsonNode key = hi.path("keyMaterial").path("dhPublicKey");
        String hiuKey = key.path("keyValue").asText(null);
        String hiuNonce = hi.path("keyMaterial").path("nonce").asText(null);

        log.info("onHealthInfoRequest txn={} consent={}", txn, consentId);

        Map<String, Object> resp = new HashMap<>();
        resp.put("requestId", requestId);
        Map<String, Object> body = new HashMap<>();
        body.put("response", resp);

        boolean accepted = false;
        try {
            if (txn == null || consentId == null || pushUrl == null || hiuKey == null || hiuNonce == null)
                throw new IllegalStateException("Incomplete health information request");

            Instant keyExpiry = parseInstant(key.path("expiry").asText(null));
            if (keyExpiry != null && keyExpiry.isBefore(Instant.now()))
                throw new IllegalStateException("Requester key has expired");

            AbdmHieConsent c = consentRepo.findById(consentId)
                    .orElseThrow(() -> new IllegalStateException("Unknown consent " + consentId));
            if (!"GRANTED".equals(c.getStatus())) throw new IllegalStateException("Consent is not granted");
            if (c.getDataEraseAt() != null && c.getDataEraseAt().isBefore(Instant.now()))
                throw new IllegalStateException("Consent has expired");
            if (c.getHipId() != null && !c.getHipId().equals(hipId))
                throw new IllegalStateException("Consent belongs to another facility");
            if (!coversType(c, "OPConsultation") && !coversType(c, "DiagnosticReport")
                    && !coversType(c, "Prescription") && !coversType(c, "DischargeSummary"))
                throw new IllegalStateException("Consent covers no record type we can send");
            if (careContextRefs(c).isEmpty()) throw new IllegalStateException("Consent has no care contexts");

            AbdmHieRequest r = new AbdmHieRequest();
            r.setTransactionId(txn);
            r.setRequestId(requestId);
            r.setConsentId(consentId);
            r.setPushUrl(pushUrl);
            r.setHiuPublicKey(hiuKey);
            r.setHiuNonce(hiuNonce);
            r.setKeyExpiry(keyExpiry);
            // the date range the requester asked for (limits the lab results that are sent)
            r.setDateFrom(parseInstant(hi.path("dateRange").path("from").asText(null)));
            r.setDateTo(parseInstant(hi.path("dateRange").path("to").asText(null)));
            r.setStatus("ACKNOWLEDGED");
            hiRequestRepo.save(r);                                   // saved BEFORE calling ABDM

            Map<String, Object> hiResp = new HashMap<>();
            hiResp.put("transactionId", txn);
            hiResp.put("sessionStatus", "ACKNOWLEDGED");
            body.put("hiRequest", hiResp);
            accepted = true;
        } catch (Exception e) {
            log.warn("Health information request rejected: {}", e.toString());
            Map<String, Object> err = new HashMap<>();
            err.put("code", 1000);
            err.put("message", String.valueOf(e.getMessage()));
            body.put("error", err);
        }

        post(hiOnRequestUrl, EV_HI_ACK, UUID.randomUUID().toString(), null, null, body);

        if (accepted) {
            // short delay so the acknowledgement reaches ABDM before the data does
            Schedulers.boundedElastic().schedule(() -> transfer(txn), 2, TimeUnit.SECONDS);
        }
    }

    /** "1155/2509,1155/2531" -> ["2509", "2531"] */
    private List<String> careContextRefs(AbdmHieConsent c) {
        List<String> out = new ArrayList<>();
        if (c.getCareContexts() == null) return out;
        for (String s : c.getCareContexts().split(",")) {
            int i = s.lastIndexOf('/');
            String ref = (i >= 0 ? s.substring(i + 1) : s).trim();
            if (!ref.isEmpty()) out.add(ref);
        }
        return out;
    }

    private static String shorten(String s) {
        if (s == null) return "";
        return s.length() > 300 ? s.substring(0, 300) : s;
    }


    /**
     * Build, encrypt and push one page per care context, then tell ABDM. Never logs health data.
     * The care context reference says which source it is (OPD-12, LAB-884 ...); the source handler
     * checks ownership and readiness and builds the bundle. Each sent bundle is kept (encrypted) in abdm_hie_request_dt.
     */
    private void transfer(String txn) {
        AbdmHieRequest r = hiRequestRepo.findById(txn).orElse(null);
        if (r == null) return;
        // never overwrite a delivered result
        if ("TRANSFERRED".equals(r.getStatus()) || "PARTIAL".equals(r.getStatus())) return;
        AbdmHieConsent c = consentRepo.findById(r.getConsentId()).orElse(null);

        Instant from = r.getDateFrom() != null ? r.getDateFrom() : (c == null ? null : c.getDateFrom());
        Instant to = r.getDateTo() != null ? r.getDateTo() : (c == null ? null : c.getDateTo());

        List<Map<String, Object>> statuses = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        List<String[]> toSend = new ArrayList<>();                 // [patientRef, careContextRef]
        List<AbdmHieRequestDt> items = new ArrayList<>();

        // 1) the reference is known, the source is enabled, the consent covers its type,
        //    the record belongs to the patient named in the consent and is final
        for (String[] p : (c == null ? List.<String[]>of() : careContextPairs(c))) {
            String ref = p[1];
            Long patientId = parseId(p[0]);
            CareContextRef.Ref parsed = CareContextRef.parse(ref);
            CareContextSource src = parsed == null ? null : sources.find(parsed.source()).orElse(null);

            String problem = null;
            String itemStatus = "FAILED";
            if (patientId == null || parsed == null) problem = "Reference is not a known care context";
            else if (src == null || !src.enabled()) problem = "Record source not supported: " + parsed.source();
            else if (!src.belongsToPatient(parsed.id(), patientId)) problem = "Record not found for this patient";
            else if (!coversType(c, src.hiType())) { problem = "Consent does not cover " + src.hiType(); itemStatus = "SKIPPED"; }
            else if (!src.isReady(parsed.id())) { problem = "No records available yet"; itemStatus = "SKIPPED"; }

            if (problem != null) {
                errors.add(ref + ": " + problem);
                statuses.add(status(ref, "ERROR", problem));
                items.add(item(txn, p, parsed, src == null ? null : src.hiType(), itemStatus, problem));
            } else {
                toSend.add(p);
            }
        }

        // 2) build one bundle per care context (bundleItems has the same order as bundles)
        List<OutBundle> bundles = new ArrayList<>();
        List<AbdmHieRequestDt> bundleItems = new ArrayList<>();
        Set<String> failedRefs = new HashSet<>();
        for (String[] p : toSend) {
            String ref = p[1];
            CareContextRef.Ref parsed = CareContextRef.parse(ref);
            CareContextSource src = sources.require(parsed.source());
            try {
                String json = src.buildBundleJson(parsed.id(), from, to);
                if (json == null) continue;                        // nothing to send: handled by the status loop below
                bundles.add(new OutBundle(ref, src.hiType(), json));
                AbdmHieRequestDt it = item(txn, p, parsed, src.hiType(), "FAILED", null);   // becomes DELIVERED after the push
                it.setBundleJson(tokenCrypto.encrypt(json));       // health data: kept encrypted, never plain text
                bundleItems.add(it);
            } catch (Exception e) {
                log.error("{} build of care context {} failed", src.hiType(), ref, e);
                errors.add(ref + " (" + src.hiType() + "): " + shorten(e.toString()));
                failedRefs.add(ref);
                items.add(item(txn, p, parsed, src.hiType(), "FAILED", "Build failed: " + e));
            }
        }

        // 3) push one page per bundle (a new key pair and nonce for each page)
        Set<String> deliveredRefs = new HashSet<>();
        int delivered = 0;
        for (int i = 0; i < bundles.size(); i++) {
            OutBundle b = bundles.get(i);
            AbdmHieRequestDt it = bundleItems.get(i);
            try {
                AbdmDataEncryptor.Encrypted enc =
                        AbdmDataEncryptor.encrypt(b.json(), r.getHiuPublicKey(), r.getHiuNonce());
                String checksum = HexFormat.of().formatHex(
                        MessageDigest.getInstance("MD5").digest(b.json().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                it.setChecksum(checksum);

                Map<String, Object> entry = new HashMap<>();
                entry.put("content", enc.content());
                entry.put("media", "application/fhir+json");
                entry.put("checksum", checksum);
                entry.put("careContextReference", b.ref());

                Map<String, Object> dh = new HashMap<>();
                dh.put("expiry", TS_FORMAT.format(Instant.now().plusSeconds(24 * 3600)));
                dh.put("parameters", "Curve25519/32byte random key");
                dh.put("keyValue", enc.senderPublicKey());

                Map<String, Object> km = new HashMap<>();
                km.put("cryptoAlg", "ECDH");
                km.put("curve", "Curve25519");
                km.put("dhPublicKey", dh);
                km.put("nonce", enc.senderNonce());

                Map<String, Object> page = new HashMap<>();
                page.put("pageNumber", i);
                page.put("pageCount", bundles.size());
                page.put("transactionId", txn);
                page.put("entries", List.of(entry));
                page.put("keyMaterial", km);

                webClient.post().uri(r.getPushUrl())
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(page)
                        .retrieve().toBodilessEntity().block();

                delivered++;
                deliveredRefs.add(b.ref());
                it.setStatus("DELIVERED");
            } catch (WebClientResponseException e) {
                String why = "push " + e.getStatusCode() + " " + shorten(e.getResponseBodyAsString());
                log.error("Push of {} for care context {} failed: {}", b.type(), b.ref(), why);
                errors.add(b.ref() + " (" + b.type() + "): " + why);
                failedRefs.add(b.ref());
                it.setMessage(shorten(why));
            } catch (Exception e) {
                log.error("Transfer of {} for care context {} failed", b.type(), b.ref(), e);
                errors.add(b.ref() + " (" + b.type() + "): " + shorten(e.toString()));
                failedRefs.add(b.ref());
                it.setMessage(shorten(e.toString()));
            }
        }

        // one status per care context for ABDM, and a SKIPPED row when nothing could be sent for it
        for (String[] p : toSend) {
            String ref = p[1];
            if (statuses.stream().anyMatch(s -> ref.equals(s.get("careContextReference")))) continue;
            if (failedRefs.contains(ref)) statuses.add(status(ref, "ERROR", "Transfer failed"));
            else if (deliveredRefs.contains(ref)) statuses.add(status(ref, "OK", "Delivered"));
            else {
                errors.add(ref + ": no records available for the requested types");
                statuses.add(status(ref, "ERROR", "No records available for the requested types"));
                items.add(item(txn, p, CareContextRef.parse(ref), null, "SKIPPED",
                        "No records available for the requested types"));
            }
        }
        items.addAll(bundleItems);
        try {
            abdmHieRequestDtRepository.saveAll(items);                       // bookkeeping must never block the notify to ABDM
        } catch (Exception e) {
            log.error("Could not save transfer items for {}: {}", txn, e.toString());
        }

        boolean anyOk = delivered > 0;
        r.setStatus(errors.isEmpty() && anyOk ? "TRANSFERRED" : anyOk ? "PARTIAL" : "FAILED");
        r.setMessage(shorten(String.join(" | ", errors)));
        hiRequestRepo.save(r);

        Map<String, Object> notifier = new HashMap<>();
        notifier.put("type", "HIP");
        notifier.put("id", hipId);

        Map<String, Object> sn = new HashMap<>();
        sn.put("sessionStatus", anyOk ? "TRANSFERRED" : "FAILED");
        sn.put("hipId", hipId);
        sn.put("statusResponses", statuses);

        Map<String, Object> n = new HashMap<>();
        n.put("consentId", r.getConsentId());
        n.put("transactionId", txn);
        n.put("doneAt", TS_FORMAT.format(Instant.now().minusSeconds(5)));
        n.put("notifier", notifier);
        n.put("statusNotification", sn);

        Map<String, Object> body = new HashMap<>();
        body.put("notification", n);
        post(hiNotifyUrl, EV_HI_NOTIFY, UUID.randomUUID().toString(), null, null, body);
    }

    private static Long parseId(String s) {
        try { return s == null ? null : Long.valueOf(s.trim()); } catch (NumberFormatException e) { return null; }
    }

    private static Map<String, Object> status(String ref, String hiStatus, String description) {
        Map<String, Object> m = new HashMap<>();
        m.put("careContextReference", ref);
        m.put("hiStatus", hiStatus);
        m.put("description", description);
        return m;
    }

    /** "1155/2509,PAT-1152/VISIT-2511" -> [["1155","2509"],["PAT-1152","VISIT-2511"]] */
    private List<String[]> careContextPairs(AbdmHieConsent c) {
        List<String[]> out = new ArrayList<>();
        if (c.getCareContexts() == null) return out;
        for (String s : c.getCareContexts().split(",")) {
            int i = s.lastIndexOf('/');
            if (i > 0) out.add(new String[]{s.substring(0, i).trim(), s.substring(i + 1).trim()});
        }
        return out;
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 4) return "****";
        return "******" + phone.substring(phone.length() - 4);
    }

    // ---------------- our own clinical tables ----------------

    /** ABDM confirmed the link: flag each source record (and save the ABHA address on the patient). Never breaks the flow. */
    private void markClinicalRecordsLinked(AbdmLinkRequest row) {
        try {
            LocalDateTime now = LocalDateTime.now();
            Long patientDbId = Long.valueOf(row.getPatientId().trim());
            for (AbdmLinkCareContext c : contextRepo.findByRequestId(row.getRequestId())) {
                CareContextRef.Ref ref = CareContextRef.parse(c.getReferenceNumber());
                int n = ref == null ? 0 : sources.find(ref.source())
                        .map(s -> s.markLinked(ref.id(), patientDbId, now)).orElse(0);
                if (n == 0) {
                    log.warn("Care context {} not found for patient {}: clinical table not updated",
                            c.getReferenceNumber(), row.getPatientId());
                }
            }
            if (mappingRepo.setAbhaAddressIfEmpty(patientDbId, row.getAbhaAddress(), now) == 0) {
                log.debug("patient_abha_mapping not changed for patient {} (no row, or address already set)", patientDbId);
            }
        } catch (NumberFormatException e) {
            log.warn("patientId is not a numeric table id: clinical tables not updated ({})", e.getMessage());
        } catch (Exception e) {
            log.error("Could not update clinical tables for request {}: {}", row.getRequestId(), e.getMessage());
        }
    }

    /** Optional check (abdm.m2.validate-clinical-ids=true): ABHA mapping, patient and every visit must exist and match. */
    private void validateClinicalIds(CareContextLinkRequest req) {
        Long patientDbId = parseTableId(req.getPatientId(), "patientId");

        // the patient's ABHA must already be registered in the HIMS and must match what is being linked
        PatientAbhaMapping mapping = mappingRepo.findFirstByPatient_Id(patientDbId)
                .orElseThrow(() -> new IllegalStateException(
                        "Patient " + req.getPatientId() + " has no ABHA mapping in the HIMS."));
        if (Boolean.FALSE.equals(mapping.getIsActive())) {
            throw new IllegalStateException("The ABHA mapping of patient " + req.getPatientId() + " is inactive.");
        }
        if (!digitsOnly(mapping.getAbhaNumber()).equals(digitsOnly(req.getAbhaNumber()))) {
            throw new IllegalStateException("The ABHA number does not match the patient's ABHA mapping.");
        }
        String mapped = mapping.getAbhaAddress();
        if (mapped != null && !mapped.isBlank() && !mapped.equalsIgnoreCase(req.getAbhaAddress())) {
            throw new IllegalStateException("The ABHA address does not match the patient's ABHA mapping.");
        }
    }

    private String digitsOnly(String value) {
        return value == null ? "" : value.replaceAll("\\D", "");
    }

    /** ABDM accepted the ABHA number as plain digits in every working call; strip dashes and spaces. */
    private String abdmAbhaNumber(String value) {
        String d = digitsOnly(value);
        return d.isEmpty() ? null : d;
    }

    private Long parseTableId(String value, String field) {
        try {
            return Long.valueOf(value.trim());
        } catch (Exception e) {
            throw new IllegalStateException(field + " must be the numeric id from the patient / visit table, got: " + value);
        }
    }

    // ---------------- link step (used after a fresh token AND with a stored token) ----------------

    private void sendLink(AbdmLinkRequest row, CareContextLinkRequest req, String linkToken) {
        // ABDM takes one hiType per patient object, so group the visits by hiType.
        Map<String, List<Map<String, Object>>> byType = new java.util.LinkedHashMap<>();
        for (CareContextLinkRequest.Ctx c : req.getCareContexts()) {
            String type = (c.getHiType() == null || c.getHiType().isBlank()) ? "OPConsultation" : c.getHiType().trim();
            Map<String, Object> m = new HashMap<>();
            m.put("referenceNumber", c.getReferenceNumber());
            m.put("display", c.getDisplay());
            byType.computeIfAbsent(type, k -> new ArrayList<>()).add(m);
        }

        List<Map<String, Object>> patients = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, Object>>> e : byType.entrySet()) {
            Map<String, Object> patient = new HashMap<>();
            patient.put("referenceNumber", req.getPatientId());
            patient.put("display", req.getPatientName());
            patient.put("careContexts", e.getValue());
            patient.put("hiType", e.getKey());
            patient.put("count", e.getValue().size());
            patients.add(patient);
        }

        Map<String, Object> body = new HashMap<>();
        body.put("abhaNumber", abdmAbhaNumber(req.getAbhaNumber()));   // plain digits, no dashes
        body.put("abhaAddress", req.getAbhaAddress());
        body.put("patient", patients);

        String linkRequestId = UUID.randomUUID().toString();
        row.setLinkRequestId(linkRequestId);
        update(row, "LINK_REQUESTED", null);                  // saved BEFORE calling ABDM (callback can be instant)
        requestMapService.save(linkRequestId, row.getPatientId(), row.getAbhaAddress(), EV_LINK);

        post(linkUrl, EV_LINK, linkRequestId, row.getPatientId(), linkToken, body);
    }

    // ---------------- link token cache ----------------

    private Optional<String> storedLinkToken(String patientId, String abhaAddress) {
        try {
            return tokenRepo.findByPatientIdAndAbhaAddress(patientId, abhaAddress)
                    .filter(t -> t.getExpiresAt().isAfter(LocalDateTime.now().plusDays(TOKEN_MIN_DAYS_LEFT)))
                    .map(t -> tokenCrypto.decrypt(t.getTokenEncrypted()));
        } catch (Exception e) {
            log.error("Could not read stored link token: {}", e.getMessage());
            return Optional.empty();                          // fall back to generating a new one
        }
    }

    private void storeLinkToken(AbdmLinkRequest row, String linkToken) {
        try {
            LocalDateTime exp = tokenExpiry(linkToken);
            if (exp == null) return;                          // unknown expiry: never cache
            AbdmLinkToken t = tokenRepo.findByPatientIdAndAbhaAddress(row.getPatientId(), row.getAbhaAddress())
                    .orElseGet(() -> {
                        AbdmLinkToken n = new AbdmLinkToken();
                        n.setId(UUID.randomUUID().toString());
                        n.setPatientId(row.getPatientId());
                        n.setAbhaAddress(row.getAbhaAddress());
                        return n;
                    });
            t.setTokenEncrypted(tokenCrypto.encrypt(linkToken));
            t.setExpiresAt(exp);
            tokenRepo.save(t);
        } catch (Exception e) {
            log.error("Could not store link token: {}", e.getMessage());   // never log the token itself
        }
    }

    private void forgetToken(AbdmLinkRequest row) {
        try {
            tokenRepo.deleteByPatientIdAndAbhaAddress(row.getPatientId(), row.getAbhaAddress());
        } catch (Exception e) {
            log.error("Could not delete stored link token: {}", e.getMessage());
        }
    }

    /** Reads the exp claim from the token's payload (we only need the date, not the signature). */
    private LocalDateTime tokenExpiry(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) return null;
            JsonNode p = objectMapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
            if (!p.hasNonNull("exp")) return null;
            return LocalDateTime.ofInstant(Instant.ofEpochSecond(p.get("exp").asLong()), ZoneId.systemDefault());
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------- private helpers ----------------

    private void update(AbdmLinkRequest row, String status, String message) {
        String msg = message == null ? null : (message.length() > 1000 ? message.substring(0, 1000) : message);
        row.setStatus(status);
        row.setMessage(msg);
        linkRepo.save(row);

        LocalDateTime now = LocalDateTime.now();
        contextRepo.updateStatus(row.getRequestId(), status, msg,
                "LINKED".equals(status) ? now : null, now);
    }

    private void markFailed(String anyRequestId, String detail) {
        try {
            linkRepo.findById(anyRequestId)
                    .or(() -> linkRepo.findByLinkRequestId(anyRequestId))
                    .ifPresent(r -> update(r, "FAILED", detail));
            notifyRepo.findById(anyRequestId).ifPresent(n -> setNotifyState(n, "FAILED", detail));
            smsRepo.findById(anyRequestId).ifPresent(s -> setSmsState(s, "FAILED", detail));
        } catch (Exception e) {
            log.error("Could not mark {} FAILED: {}", anyRequestId, e.getMessage());
        }
    }

    private String toJson(Object o) {
        try { return objectMapper.writeValueAsString(o); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot serialise request", e); }
    }

    private CareContextLinkRequest fromJson(String json) {
        try { return objectMapper.readValue(json, CareContextLinkRequest.class); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Cannot read stored request", e); }
    }

    private static boolean coversType(AbdmHieConsent c, String type) {
        if (c == null || c.getHiTypes() == null) return false;
        for (String t : c.getHiTypes().split(",")) if (t.trim().equals(type)) return true;
        return false;
    }

    /** M2 session token: fetched from gateway-session, cached, refreshed 60s before expiry. */
    private synchronized String getSessionToken() {
        if (sessionToken != null && Instant.now().isBefore(sessionExpiresAt.minusSeconds(60))) {
            return sessionToken;
        }
        try {
            JsonNode res = webClient.post().uri(sessionUrl)
                    .header("REQUEST-ID", UUID.randomUUID().toString())
                    .header("TIMESTAMP", ts())
                    .header("X-CM-ID", cmId)
                    .bodyValue(Map.of(
                            "clientId", clientId,
                            "clientSecret", clientSecret,
                            "grantType", "client_credentials"))
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .block();

            if (res == null || !res.hasNonNull("accessToken")) {
                throw new IllegalStateException("ABDM session response has no accessToken");
            }
            sessionToken = res.get("accessToken").asText();
            long ttl = res.hasNonNull("expiresIn") ? res.get("expiresIn").asLong() : 600;
            sessionExpiresAt = Instant.now().plusSeconds(ttl);
            return sessionToken;
        } catch (WebClientResponseException e) {
            log.error("ABDM session failed: {} {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new IllegalStateException(e.getStatusCode() + " " + e.getResponseBodyAsString(), e);
        }
    }

    /** Outbound call to ABDM. Every attempt is written to abdm_webhook_log (direction=OUTBOUND). */
    private void post(String url, String eventType, String requestId, String patientId,
                      String linkToken, Object body) {
        long start = System.currentTimeMillis();

        String token;
        try {
            token = getSessionToken();
        } catch (RuntimeException e) {
            webhookLogService.recordOutbound(url, eventType, requestId, patientId, body, null,
                    System.currentTimeMillis() - start, "Session token failed: " + e.getMessage());
            markFailed(requestId, "Session token failed: " + e.getMessage());
            throw e;
        }

        var spec = webClient.post().uri(url)
                .header("Authorization", "Bearer " + token)
                .header("REQUEST-ID", requestId)
                .header("TIMESTAMP", ts())
                .header("X-CM-ID", cmId)
                .header("X-HIP-ID", hipId);
        if (linkToken != null) spec = spec.header("X-LINK-TOKEN", linkToken);

        spec.bodyValue(body).retrieve().toBodilessEntity()
                .publishOn(Schedulers.boundedElastic())        // JPA calls below are blocking
                .doOnSuccess(r -> {
                    log.info("ABDM call OK: {} requestId={}", url, requestId);
                    if (EV_NOTIFY.equals(eventType)) notifyAccepted(requestId);
                    webhookLogService.recordOutbound(url, eventType, requestId, patientId, body,
                            r.getStatusCode().value(), System.currentTimeMillis() - start, null);
                })
                .doOnError(e -> {
                    Integer code = null;
                    String detail = e.getMessage();
                    if (e instanceof WebClientResponseException w) {
                        code = w.getStatusCode().value();
                        detail = w.getStatusCode() + " " + w.getResponseBodyAsString();
                    }
                    log.error("ABDM call failed: {} requestId={} -> {}", url, requestId, detail);
                    webhookLogService.recordOutbound(url, eventType, requestId, patientId, body,
                            code, System.currentTimeMillis() - start, detail);
                    markFailed(requestId, detail);
                    if (EV_LINK.equals(eventType)) {
                        linkRepo.findByLinkRequestId(requestId).ifPresent(this::forgetToken);
                    }
                })
                .subscribe(r -> { }, e -> { });
    }

    /** One cheap lookup per care context: the source exists, belongs to this patient and is final. */
    private void validateContexts(CareContextLinkRequest req) {
        Long pid = parseTableId(req.getPatientId(), "patientId");
        Set<String> seen = new HashSet<>();
        for (CareContextLinkRequest.Ctx c : req.getCareContexts()) {
            CareContextSource s = sources.require(c.getSource());
            Long id = parseTableId(c.getSourceId(), "sourceId");
            String ref = c.getReferenceNumber();
            if (!seen.add(ref)) throw new IllegalStateException("Care context " + ref + " is listed twice.");
            if (!s.belongsToPatient(id, pid))
                throw new IllegalStateException(ref + " does not belong to patient " + req.getPatientId() + ".");
            if (!s.isReady(id))
                throw new IllegalStateException(ref + " is not final yet (result or report not validated).");
        }
    }

    /** Label shown to the patient for a care context. */
    private static String contextLabel(CareContextRef.Ref ref) {
        String kind = switch (ref.source()) {
            case "LAB" -> "Lab order ";
            case "RADIO" -> "Radiology order ";
            case "OP_PHAR", "IP_PHAR" -> "Prescription ";
            case "IPD" -> "Admission ";
            default -> "OPD visit ";
        };
        return kind + ref.id();
    }

    /** The visit an OPD record belongs to, or null (not OPD, record missing, or no visit). */
    private Long visitIdOf(CareContextRef.Ref ref) {
        try {
            return sources.find(ref.source()).map(s -> s.visitIdOf(ref.id())).orElse(null);
        } catch (Exception e) {
            log.warn("Could not read the visit of {}-{}: {}", ref.source(), ref.id(), e.getMessage());
            return null;
        }
    }
}