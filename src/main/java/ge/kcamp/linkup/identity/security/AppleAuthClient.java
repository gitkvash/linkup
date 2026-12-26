package ge.kcamp.linkup.identity.security;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Optional;

/**
 * Apple's REST side of Sign in with Apple: trading the authorization code the app sends at
 * sign-in for a refresh token, and revoking that token when the account is deleted, which
 * the App Store requires of an app that offers Sign in with Apple.
 * <p>
 * Both calls authenticate with a client secret: a short-lived ES256 JWT signed with the
 * .p8 key made under Certificates, Identifiers &amp; Profiles &gt; Keys, identified by its key
 * id and our team id. Without those three settings this client is switched off - sign-in
 * still works (it needs only {@link AppleTokenVerifier}), but there is no token to revoke,
 * which is logged rather than failed.
 * <p>
 * Every failure here is logged and swallowed. Neither a sign-in nor an account deletion
 * should fail because Apple's token endpoint is slow or down.
 */
@Component
public class AppleAuthClient {

    private static final Logger log = LoggerFactory.getLogger(AppleAuthClient.class);

    static final String TOKEN_URL = "https://appleid.apple.com/auth/token";
    static final String REVOKE_URL = "https://appleid.apple.com/auth/revoke";
    private static final Duration CLIENT_SECRET_LIFETIME = Duration.ofMinutes(5);

    private final String clientId;
    private final String teamId;
    private final String keyId;
    private final PrivateKey privateKey;
    private final RestClient restClient;
    private final JsonMapper jsonMapper;

    public AppleAuthClient(
            @Value("${linkup.security.apple.client-id:}") String clientId,
            @Value("${linkup.security.apple.team-id:}") String teamId,
            @Value("${linkup.security.apple.key-id:}") String keyId,
            @Value("${linkup.security.apple.private-key:}") String privateKeyPem,
            JsonMapper jsonMapper) {
        this.clientId = clientId;
        this.teamId = teamId;
        this.keyId = keyId;
        this.privateKey = isBlank(privateKeyPem) ? null : parsePrivateKey(privateKeyPem);
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
        this.jsonMapper = jsonMapper;
        if (!isConfigured()) {
            log.info("Sign in with Apple token revocation is off: linkup.security.apple "
                    + "client-id, team-id, key-id and private-key are not all set");
        }
    }

    public boolean isConfigured() {
        return !isBlank(clientId) && !isBlank(teamId) && !isBlank(keyId) && privateKey != null;
    }

    /**
     * The refresh token for a sign-in's authorization code, or empty if this client is off,
     * there is no code, or Apple refused. Codes are single-use and live five minutes.
     */
    public Optional<String> exchangeCode(String authorizationCode) {
        if (!isConfigured() || isBlank(authorizationCode)) {
            return Optional.empty();
        }
        MultiValueMap<String, String> form = form();
        form.add("code", authorizationCode);
        form.add("grant_type", "authorization_code");
        try {
            String body = post(TOKEN_URL, form);
            TokenResponse response = jsonMapper.readValue(body, TokenResponse.class);
            return Optional.ofNullable(response.refreshToken()).filter(token -> !token.isBlank());
        } catch (RuntimeException e) {
            log.warn("Apple refused the authorization code; this account's Apple token "
                    + "cannot be revoked on deletion: {}", e.toString());
            return Optional.empty();
        }
    }

    /** Best-effort; see the class comment. */
    public void revoke(String refreshToken) {
        if (isBlank(refreshToken)) {
            return;
        }
        if (!isConfigured()) {
            log.warn("An Apple refresh token was not revoked: Apple client secret not configured");
            return;
        }
        MultiValueMap<String, String> form = form();
        form.add("token", refreshToken);
        form.add("token_type_hint", "refresh_token");
        try {
            post(REVOKE_URL, form);
        } catch (RuntimeException e) {
            log.warn("Could not revoke an Apple refresh token: {}", e.toString());
        }
    }

    /** Package-private for the test that checks its claims. */
    String clientSecret() {
        Instant now = Instant.now();
        return Jwts.builder()
                .setHeaderParam("kid", keyId)
                .setIssuer(teamId)
                .setIssuedAt(Date.from(now))
                .setExpiration(Date.from(now.plus(CLIENT_SECRET_LIFETIME)))
                .setAudience(AppleTokenVerifier.ISSUER)
                .setSubject(clientId)
                .signWith(privateKey, SignatureAlgorithm.ES256)
                .compact();
    }

    private MultiValueMap<String, String> form() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret());
        return form;
    }

    private String post(String url, MultiValueMap<String, String> form) {
        return restClient.post()
                .uri(url)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String.class);
    }

    /**
     * The .p8 file's contents, with or without its PEM header lines, and with real or
     * escaped ({@code \n}) line breaks - whichever survived the trip into an environment
     * variable.
     */
    static PrivateKey parsePrivateKey(String pem) {
        String base64 = pem
                .replace("\\n", "")
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        try {
            return KeyFactory.getInstance("EC")
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
        } catch (Exception e) {
            throw new IllegalStateException("linkup.security.apple.private-key is not a readable .p8 key", e);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(@JsonProperty("refresh_token") String refreshToken) {
    }
}
