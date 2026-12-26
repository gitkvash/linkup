package ge.kcamp.linkup.identity.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class AppleAuthClientTest {

    private final KeyPair key = p256();

    @Test
    void theClientSecretIsWhatAppleAsksFor() {
        AppleAuthClient client = new AppleAuthClient(
                "ge.kcamp.linkupApp", "TEAM123456", "KEY1234567", p8(true), JsonMapper.builder().build());

        Jws<Claims> secret = Jwts.parserBuilder()
                .setSigningKey(key.getPublic())
                .build()
                .parseClaimsJws(client.clientSecret());

        assertThat(client.isConfigured()).isTrue();
        assertThat(secret.getHeader().getAlgorithm()).isEqualTo("ES256");
        assertThat(secret.getHeader().getKeyId()).isEqualTo("KEY1234567");
        assertThat(secret.getBody().getIssuer()).isEqualTo("TEAM123456");
        assertThat(secret.getBody().getSubject()).isEqualTo("ge.kcamp.linkupApp");
        assertThat(secret.getBody().getAudience()).isEqualTo("https://appleid.apple.com");
        assertThat(secret.getBody().getExpiration()).isAfter(secret.getBody().getIssuedAt());
    }

    @Test
    void theKeyIsReadWithEscapedLineBreaksOrWithoutHeaders() {
        String escaped = p8(true).replace("\n", "\\n");
        assertThat(AppleAuthClient.parsePrivateKey(escaped).getEncoded())
                .isEqualTo(key.getPrivate().getEncoded());
        assertThat(AppleAuthClient.parsePrivateKey(p8(false)).getEncoded())
                .isEqualTo(key.getPrivate().getEncoded());
    }

    @Test
    void withoutTheKeyNothingIsCalled() {
        AppleAuthClient client = new AppleAuthClient(
                "ge.kcamp.linkupApp", "", "", "", JsonMapper.builder().build());

        assertThat(client.isConfigured()).isFalse();
        assertThat(client.exchangeCode("auth-code")).isEmpty();
        // Logs, and neither throws nor calls out.
        client.revoke("apple-refresh");
    }

    private String p8(boolean withHeaders) {
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(key.getPrivate().getEncoded());
        return withHeaders
                ? "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n"
                : body;
    }

    private static KeyPair p256() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
