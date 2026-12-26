package ge.kcamp.linkup.identity.exception;

public class AppleAuthenticationFailedException extends RuntimeException {

    public AppleAuthenticationFailedException() {
        super("Apple sign-in failed. Please try again.");
    }
}
