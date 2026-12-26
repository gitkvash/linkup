package ge.kcamp.linkup.identity.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.ZonedDateTime;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "user_id")
    private UUID id;

    @Column(name = "username", length = 50, unique = true)
    private String username;

    /**
     * What this person calls themselves. Not unique and not an identifier - the username
     * stays both - so every read falls back to the username when it is null, which it is
     * for every account that has never set one.
     */
    @Column(name = "display_name", length = 50)
    private String displayName;

    @Column(name = "bio", length = 160)
    private String bio;

    @Column(name = "password_hash", length = 255)
    private String passwordHash;

    @Column(name = "google_id", unique = true)
    private String googleId;

    /** The Sign in with Apple subject (V45). Like {@link #googleId}, stands in for a password. */
    @Column(name = "apple_id", unique = true)
    private String appleId;

    /**
     * Where a password-reset code goes, stored lowercase (V37). Null for every account that
     * never gave one. Never part of {@code UserSummary}: it is private to its owner.
     */
    @Column(name = "email", length = 254, unique = true)
    private String email;

    /**
     * The edition of the Terms and Privacy Policy this person last agreed to, and when (V42).
     * Both null for an account that predates them and has not agreed since.
     */
    @Column(name = "terms_version", length = 20)
    private String termsVersion;

    @Column(name = "terms_accepted_at")
    private ZonedDateTime termsAcceptedAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private ZonedDateTime createdAt;
}
