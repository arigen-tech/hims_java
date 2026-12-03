package com.hims.m2.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Verifies the RS256 bearer token ABDM sends on callbacks, using the keys from the gateway certs endpoint. */
@Slf4j
@Component
public class AbdmCallbackVerifier {

    public record Outcome(boolean ok, String reason) {
        static Outcome good() { return new Outcome(true, null); }
        static Outcome bad(String r) { return new Outcome(false, r); }
    }

    private static final long REFRESH_MIN_SECONDS = 60;
    private static final long SKEW_SECONDS = 60;
    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    @Value("${abdm.urls.gateway-certs:https://dev.abdm.gov.in/api/hiecm/gateway/v3/certs}")
    private String certsUrl;
    @Value("${abdm.callback.verify-mode:LOG}")
    private String mode;
    /** Expected "iss" claim. Sandbox value below; production differs, so set it per environment. Blank = skip. */
    @Value("${abdm.callback.issuer:https://dev.abdm.gov.in/auth/realms/central-registry}")
    private String issuer;
    @Value("${abdm.m2.cm-id:sbx}")
    private String cmId;

    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private volatile Map<String, PublicKey> keys = Map.of();
    private volatile Instant lastFetch = Instant.EPOCH;

    public AbdmCallbackVerifier(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public boolean enabled()   { return !"OFF".equalsIgnoreCase(mode); }
    public boolean enforcing() { return "ENFORCE".equalsIgnoreCase(mode); }

    /** @param authorizationHeader the raw Authorization header value (may be null) */
    public Outcome verify(String authorizationHeader) {
        if (!enabled()) return Outcome.good();
        try {
            if (authorizationHeader == null || !authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
                return Outcome.bad("No bearer token on callback");
            }
            String jwt = authorizationHeader.substring(7).trim();
            String[] p = jwt.split("\\.");
            if (p.length != 3) return Outcome.bad("Malformed token");

            Base64.Decoder dec = Base64.getUrlDecoder();
            JsonNode header = mapper.readTree(dec.decode(p[0]));
            JsonNode claims = mapper.readTree(dec.decode(p[1]));

            if (!"RS256".equals(header.path("alg").asText())) {
                return Outcome.bad("Unexpected alg " + header.path("alg").asText());
            }
            // exp is mandatory: a token without an expiry is never accepted
            if (!claims.hasNonNull("exp")) {
                return Outcome.bad("Token has no exp");
            }
            if (Instant.now().isAfter(Instant.ofEpochSecond(claims.get("exp").asLong()).plusSeconds(SKEW_SECONDS))) {
                return Outcome.bad("Token expired");
            }
            if (issuer != null && !issuer.isBlank() && !issuer.equals(claims.path("iss").asText())) {
                return Outcome.bad("Unexpected issuer");
            }

            String kid = header.path("kid").asText(null);
            byte[] signed = (p[0] + "." + p[1]).getBytes(StandardCharsets.US_ASCII);
            byte[] sig = dec.decode(p[2]);

            for (int attempt = 0; attempt < 2; attempt++) {
                Map<String, PublicKey> snapshot = attempt == 0 ? currentKeys() : refreshKeys(true);
                if (kid != null && snapshot.containsKey(kid)) {
                    return check(snapshot.get(kid), signed, sig);
                }
                if (kid == null) {
                    for (PublicKey k : snapshot.values()) {
                        if (check(k, signed, sig).ok()) return Outcome.good();
                    }
                }
            }
            return Outcome.bad("Signature not verified (kid=" + kid + ")");
        } catch (Exception e) {
            return Outcome.bad("Verification error: " + e.getMessage());
        }
    }

    private Outcome check(PublicKey key, byte[] signed, byte[] sig) throws Exception {
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initVerify(key);
        s.update(signed);
        return s.verify(sig) ? Outcome.good() : Outcome.bad("Bad signature");
    }

    private Map<String, PublicKey> currentKeys() {
        // rate-limited even when empty, so an unreachable certs endpoint is not hit on every callback
        return keys.isEmpty() ? refreshKeys(true) : keys;
    }

    private synchronized Map<String, PublicKey> refreshKeys(boolean rateLimited) {
        if (rateLimited && Instant.now().isBefore(lastFetch.plusSeconds(REFRESH_MIN_SECONDS))) return keys;
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(certsUrl))
                    .timeout(Duration.ofSeconds(8))
                    .header("REQUEST-ID", UUID.randomUUID().toString())
                    .header("TIMESTAMP", TS.format(Instant.now()))
                    .header("X-CM-ID", cmId)
                    .GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            lastFetch = Instant.now();
            if (res.statusCode() != 200) {
                log.warn("ABDM certs fetch returned {}", res.statusCode());
                return keys;
            }
            JsonNode root = mapper.readTree(res.body());
            JsonNode list = root.isArray() ? root : root.path("keys");
            Map<String, PublicKey> fresh = new HashMap<>();
            KeyFactory kf = KeyFactory.getInstance("RSA");
            Base64.Decoder dec = Base64.getUrlDecoder();
            int i = 0;
            for (JsonNode k : list) {
                if (!"RSA".equals(k.path("kty").asText()) || !k.hasNonNull("n") || !k.hasNonNull("e")) continue;
                PublicKey pk = kf.generatePublic(new RSAPublicKeySpec(
                        new BigInteger(1, dec.decode(k.get("n").asText())),
                        new BigInteger(1, dec.decode(k.get("e").asText()))));
                fresh.put(k.path("kid").asText("key-" + (i++)), pk);
            }
            if (!fresh.isEmpty()) keys = fresh;
            else log.warn("ABDM certs response had no usable RSA keys (format may differ from JWKS)");
        } catch (Exception e) {
            lastFetch = Instant.now();
            log.error("Could not load ABDM certs: {}", e.getMessage());
        }
        return keys;
    }
}