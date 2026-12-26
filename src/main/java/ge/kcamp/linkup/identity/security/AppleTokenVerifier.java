package ge.kcamp.linkup.identity.security;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import ge.kcamp.linkup.identity.exception.AppleAuthenticationFailedException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SigningKeyResolverAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigInteger;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Verifies a Sign in with Apple identity token: signature against Apple's published keys,
 * issuer, audience (our bundle id), expiry, and the nonce. The Apple counterpart of
 * {@link GoogleTokenVerifier}.
 * <p>
 * The nonce is what Google sign-in lacks: the app makes a random one, asks Apple to sign
 * its SHA-256 into the token, and sends us the raw value. A token lifted off another
 * device then fails here, because whoever replays it cannot know the raw nonce it was
 * minted for.
 * <p>
 * The token says nothing we keep beyond its subject. Its email may be a private relay
 * address, is present only on some sign-ins, and is not needed (see V45).
 */
@Component
public class AppleTokenVerifier {

    static final String ISSUER = "https://appleid.apple.com";
    static final String KEYS_URL = "https://appleid.apple.com/auth/keys";

    private final String clientId;
    private final Function<String, PublicKey> signingKeys;
    private final Clock clock;

    @Autowired
    public AppleTokenVerifier(
            @Value("${linkup.security.apple.client-id:}") String clientId,
            JsonMapper jsonMapper) {
        this(clientId, new AppleSigningKeys(jsonMapper)::find, Clock.systemUTC());
    }

    AppleTokenVerifier(String clientId, Function<String, PublicKey> signingKeys, Clock clock) {
        this.clientId = clientId;
        this.signingKeys = signingKeys;
        this.clock = clock;
    }

    /**
     * @param rawNonce the value the app generated, before hashing; the token carries its
     *        SHA-256 in hex
     */
    public Result verify(String identityToken, String rawNonce) {
        if (clientId == null || clientId.isBlank()) {
            // Not configured: refuse every token rather than accept any audience.
            throw new AppleAuthenticationFailedException();
        }
        Claims claims;
        try {
            claims = Jwts.parserBuilder()
                    .setSigningKeyResolver(new SigningKeyResolverAdapter() {
                        @Override
                        public Key resolveSigningKey(JwsHeader header, Claims unverified) {
                            PublicKey key = signingKeys.apply(header.getKeyId());
                            if (key == null) {
                                throw new AppleAuthenticationFailedException();
                            }
                            return key;
                        }
                    })
                    .requireIssuer(ISSUER)
                    .requireAudience(clientId)
                    .setClock(() -> java.util.Date.from(clock.instant()))
                    .setAllowedClockSkewSeconds(60)
                    .build()
                    .parseClaimsJws(identityToken)
                    .getBody();
        } catch (JwtException | IllegalArgumentException e) {
            throw new AppleAuthenticationFailedException();
        }

        Object nonce = claims.get("nonce");
        if (rawNonce == null || !(nonce instanceof String hashed) || !hashed.equals(sha256Hex(rawNonce))) {
            throw new AppleAuthenticationFailedException();
        }
        String subject = claims.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new AppleAuthenticationFailedException();
        }
        return new Result(subject);
    }

    static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public record Result(String subject) {
    }

    /**
     * Apple's signing keys (a JWKS of RSA keys), fetched on first use and again whenever a
     * token names a key we have not seen - Apple rotates them - but not more than once a
     * minute, so a stream of tokens with made-up key ids cannot turn into a stream of
     * requests to Apple.
     */
    static final class AppleSigningKeys {

        private static final Logger log = LoggerFactory.getLogger(AppleSigningKeys.class);
        private static final Duration MIN_REFETCH_INTERVAL = Duration.ofMinutes(1);

        private final RestClient restClient;
        private final JsonMapper jsonMapper;
        private volatile Map<String, PublicKey> keys = Map.of();
        private volatile Instant lastFetch = Instant.EPOCH;

        AppleSigningKeys(JsonMapper jsonMapper) {
            JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
            requestFactory.setReadTimeout(Duration.ofSeconds(10));
            this.restClient = RestClient.builder().requestFactory(requestFactory).build();
            this.jsonMapper = jsonMapper;
        }

        PublicKey find(String keyId) {
            if (keyId == null) {
                return null;
            }
            PublicKey key = keys.get(keyId);
            if (key == null) {
                refresh();
                key = keys.get(keyId);
            }
            return key;
        }

        private synchronized void refresh() {
            Instant now = Instant.now();
            if (lastFetch.plus(MIN_REFETCH_INTERVAL).isAfter(now)) {
                return;
            }
            lastFetch = now;
            try {
                String body = restClient.get().uri(KEYS_URL).retrieve().body(String.class);
                keys = parse(jsonMapper.readValue(body, Jwks.class));
            } catch (RuntimeException e) {
                // Keep the keys we have; the token fails as unverifiable.
                log.warn("Could not fetch Apple's signing keys: {}", e.toString());
            }
        }

        static Map<String, PublicKey> parse(Jwks jwks) {
            if (jwks == null || jwks.keys() == null) {
                return Map.of();
            }
            return jwks.keys().stream()
                    .filter(jwk -> "RSA".equals(jwk.kty()) && jwk.kid() != null)
                    .collect(Collectors.toUnmodifiableMap(Jwk::kid, AppleSigningKeys::toPublicKey,
                            (first, second) -> first));
        }

        private static PublicKey toPublicKey(Jwk jwk) {
            try {
                Base64.Decoder decoder = Base64.getUrlDecoder();
                return KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(
                        new BigInteger(1, decoder.decode(jwk.n())),
                        new BigInteger(1, decoder.decode(jwk.e()))));
            } catch (Exception e) {
                throw new IllegalStateException("Unreadable Apple signing key " + jwk.kid(), e);
            }
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Jwks(List<Jwk> keys) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Jwk(String kty, String kid, String n, String e) {
    }
}
