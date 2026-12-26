package ge.kcamp.linkup.identity.security;

import ge.kcamp.linkup.identity.exception.AppleAuthenticationFailedException;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tokens signed here with a throwaway RSA key standing in for Apple's, so every check the
 * verifier makes can be failed one at a time.
 */
class AppleTokenVerifierTest {

    private static final String BUNDLE_ID = "ge.kcamp.linkupApp";
    private static final String NONCE = "raw-nonce-from-the-app";
    private static final Instant NOW = Instant.parse("2026-10-16T12:00:00Z");

    private final KeyPair apple = rsa();
    private final KeyPair stranger = rsa();
    private final AppleTokenVerifier verifier = new AppleTokenVerifier(
            BUNDLE_ID, kid -> "apple-kid".equals(kid) ? apple.getPublic() : null,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aGenuineTokenGivesItsSubject() {
        assertThat(verifier.verify(token().compact(), NONCE).subject()).isEqualTo("001234.abcdef.1200");
    }

    @Test
    void aTokenForAnotherAppIsRefused() {
        refused(token().setAudience("com.someone.else").compact(), NONCE);
    }

    @Test
    void aTokenFromAnotherIssuerIsRefused() {
        refused(token().setIssuer("https://accounts.google.com").compact(), NONCE);
    }

    @Test
    void anExpiredTokenIsRefused() {
        refused(token().setExpiration(Date.from(NOW.minus(Duration.ofMinutes(5)))).compact(), NONCE);
    }

    @Test
    void aReplayedTokenWithoutItsNonceIsRefused() {
        refused(token().compact(), "some-other-nonce");
        refused(token().compact(), null);
        refused(token().claim("nonce", null).compact(), NONCE);
    }

    @Test
    void aTokenSignedByAnyoneButAppleIsRefused() {
        refused(token().signWith(stranger.getPrivate(), SignatureAlgorithm.RS256).compact(), NONCE);
        refused(token().setHeaderParam("kid", "unknown-kid").compact(), NONCE);
    }

    @Test
    void garbageIsRefused() {
        refused("not-a-jwt", NONCE);
    }

    @Test
    void withoutAConfiguredBundleIdEverythingIsRefused() {
        AppleTokenVerifier unconfigured = new AppleTokenVerifier(
                "", kid -> apple.getPublic(), Clock.fixed(NOW, ZoneOffset.UTC));
        assertThatThrownBy(() -> unconfigured.verify(token().compact(), NONCE))
                .isInstanceOf(AppleAuthenticationFailedException.class);
    }

    @Test
    void appleSigningKeysAreReadFromTheJwks() {
        RSAPublicKey key = (RSAPublicKey) apple.getPublic();
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        var jwks = new AppleTokenVerifier.Jwks(List.of(
                new AppleTokenVerifier.Jwk("RSA", "apple-kid",
                        encoder.encodeToString(unsigned(key.getModulus().toByteArray())),
                        encoder.encodeToString(key.getPublicExponent().toByteArray())),
                new AppleTokenVerifier.Jwk("EC", "not-rsa", null, null)));

        Map<String, PublicKey> keys = AppleTokenVerifier.AppleSigningKeys.parse(jwks);

        assertThat(keys).containsOnlyKeys("apple-kid");
        assertThat(keys.get("apple-kid").getEncoded()).isEqualTo(key.getEncoded());
    }

    private JwtBuilder token() {
        return Jwts.builder()
                .setHeaderParam("kid", "apple-kid")
                .setIssuer(AppleTokenVerifier.ISSUER)
                .setAudience(BUNDLE_ID)
                .setSubject("001234.abcdef.1200")
                .setIssuedAt(Date.from(NOW.minus(Duration.ofMinutes(1))))
                .setExpiration(Date.from(NOW.plus(Duration.ofMinutes(9))))
                .claim("nonce", AppleTokenVerifier.sha256Hex(NONCE))
                .claim("email", "abc123@privaterelay.appleid.com")
                .signWith(apple.getPrivate(), SignatureAlgorithm.RS256);
    }

    private void refused(String token, String nonce) {
        assertThatThrownBy(() -> verifier.verify(token, nonce))
                .isInstanceOf(AppleAuthenticationFailedException.class);
    }

    private static byte[] unsigned(byte[] twosComplement) {
        return twosComplement[0] == 0
                ? Arrays.copyOfRange(twosComplement, 1, twosComplement.length)
                : twosComplement;
    }

    private static KeyPair rsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
