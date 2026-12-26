package ge.kcamp.linkup.identity.exception;

import ge.kcamp.linkup.ApiError;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/**
 * Explicit precedence matters: an unordered advice defaults to LOWEST_PRECEDENCE, the
 * same as {@code GlobalExceptionHandler}, and with equal order the winner is arbitrary.
 * That is how a wrong password started returning 500 - the global {@code Exception}
 * handler was consulted first and swallowed it.
 */
@RestControllerAdvice(basePackages = "ge.kcamp.linkup.identity.controller")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class IdentityExceptionHandler {

    @ExceptionHandler(DuplicateUsernameException.class)
    public ResponseEntity<Map<String, Object>> handleDuplicateUsername(DuplicateUsernameException ex) {
        return ApiError.of(HttpStatus.CONFLICT, ex.getMessage(), ApiError.USERNAME_TAKEN);
    }

    @ExceptionHandler(DuplicateEmailException.class)
    public ResponseEntity<Map<String, Object>> handleDuplicateEmail(DuplicateEmailException ex) {
        return ApiError.of(HttpStatus.CONFLICT, ex.getMessage(), ApiError.EMAIL_TAKEN);
    }

    /**
     * 428, not 400: nothing was malformed. The client answers it by showing the agreement
     * and sending the same request again with the version it showed.
     */
    @ExceptionHandler(TermsNotAcceptedException.class)
    public ResponseEntity<Map<String, Object>> handleTermsNotAccepted(TermsNotAcceptedException ex) {
        return ApiError.of(HttpStatus.PRECONDITION_REQUIRED, ex.getMessage(), ApiError.TERMS_REQUIRED);
    }

    /**
     * 400, not 401: the client must not read a wrong code as an expired session - its
     * interceptor signs out on a 401 from anywhere but the auth paths.
     */
    @ExceptionHandler(InvalidResetCodeException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidResetCode(InvalidResetCodeException ex) {
        return ApiError.of(HttpStatus.BAD_REQUEST, ex.getMessage(), ApiError.INVALID_RESET_CODE);
    }

    /**
     * A refused login is a 401, same as an expired token - so the body carries
     * {@code INVALID_CREDENTIALS} to tell them apart. Without it the client showed
     * "Session expired. Please log in again." for a mistyped password, and its
     * interceptor cleared the session on the way past.
     */
    @ExceptionHandler(AuthenticationFailedException.class)
    public ResponseEntity<Map<String, Object>> handleAuthenticationFailed(AuthenticationFailedException ex) {
        return ApiError.of(HttpStatus.UNAUTHORIZED, ex.getMessage(), ApiError.INVALID_CREDENTIALS);
    }

    /**
     * Same status/code as a refused password login - the Flutter client only branches
     * on {@code INVALID_CREDENTIALS}, not on which auth method failed - but its own
     * message, since "Incorrect username or password." would be a non sequitur after a
     * Google sign-in attempt.
     */
    @ExceptionHandler(GoogleAuthenticationFailedException.class)
    public ResponseEntity<Map<String, Object>> handleGoogleAuthenticationFailed(
            GoogleAuthenticationFailedException ex) {
        return ApiError.of(HttpStatus.UNAUTHORIZED, ex.getMessage(), ApiError.INVALID_CREDENTIALS);
    }

    /** The Apple twin of the handler above, for the same reasons. */
    @ExceptionHandler(AppleAuthenticationFailedException.class)
    public ResponseEntity<Map<String, Object>> handleAppleAuthenticationFailed(
            AppleAuthenticationFailedException ex) {
        return ApiError.of(HttpStatus.UNAUTHORIZED, ex.getMessage(), ApiError.INVALID_CREDENTIALS);
    }

    /**
     * Plain 401, no {@code INVALID_CREDENTIALS}: nothing was typed wrong, so the client
     * should sign out rather than show a password error.
     */
    @ExceptionHandler(SessionExpiredException.class)
    public ResponseEntity<Map<String, Object>> handleSessionExpired(SessionExpiredException ex) {
        return ApiError.of(HttpStatus.UNAUTHORIZED, ex.getMessage(), ApiError.SESSION_EXPIRED);
    }

    /**
     * The per-username login limit. Same status, code and header as the per-IP limit that
     * {@code RateLimitFilter} writes, so the client has one "slow down" to handle.
     */
    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<Map<String, Object>> handleRateLimited(RateLimitExceededException ex) {
        ResponseEntity<Map<String, Object>> error =
                ApiError.of(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), ApiError.RATE_LIMITED);
        return ResponseEntity.status(error.getStatusCode())
                .header(HttpHeaders.RETRY_AFTER, Long.toString(ex.getRetryAfterSeconds()))
                .body(error.getBody());
    }
}
