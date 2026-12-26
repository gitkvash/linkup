package ge.kcamp.linkup.identity.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Sign in with Apple, as the iOS app sends it.
 *
 * @param identityToken the JWT Apple issued to the app
 * @param nonce the raw nonce the app generated; the token carries its SHA-256
 * @param authorizationCode traded server-side for the refresh token that account deletion
 *        revokes. Optional: without it there is only nothing to revoke.
 * @param termsVersion as for {@link GoogleLoginRequest}: needed only when the sign-in would
 *        create the account, which is otherwise answered 428 {@code TERMS_REQUIRED}
 * @param displayName the name Apple shares with the app on the first authorisation only.
 *        Used only when the account is created.
 */
public record AppleLoginRequest(
        @NotBlank @Size(max = 4096) String identityToken,
        @NotBlank @Size(max = 128) String nonce,
        @Size(max = 1024) String authorizationCode,
        @Size(max = 20) String termsVersion,
        @Size(max = 50) String displayName) {
}
