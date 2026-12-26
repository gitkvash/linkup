-- Sign in with Apple (POST /api/v1/auth/apple). The App Store requires it of any app that
-- offers another third-party sign-in on iOS (guideline 4.8), and Google sign-in is offered.
--
-- An Apple account is identified the way a Google one is (V21): by the token's stable
-- subject, in its own unique column. No email is stored for it. Apple may hand out a
-- private relay address instead of the real one, and either way it is not needed: password
-- reset (V37) is for password accounts, and an Apple sign-in is never matched to an
-- existing account by email - that would let whoever controls an address take over the
-- account that registered it.

ALTER TABLE users ADD COLUMN apple_id VARCHAR(255) UNIQUE;

ALTER TABLE users DROP CONSTRAINT chk_users_auth_method;
ALTER TABLE users ADD CONSTRAINT chk_users_auth_method
    CHECK (password_hash IS NOT NULL OR google_id IS NOT NULL OR apple_id IS NOT NULL);

-- ---------------------------------------------------------------------------
-- apple_refresh_tokens
--
-- Apple also requires that deleting an account revokes the app's Apple authorisation,
-- through its REST revoke endpoint, which takes a refresh token Apple issued us. That token
-- is obtained once per sign-in by trading the authorization code the app sends along with
-- the identity token, and kept here until the account is deleted.
--
-- A table of its own rather than a column on users, because it is written at sign-in, before
-- there is a caller to stamp: users_update_policy (V16) would refuse the update on an
-- existing account. Like refresh_tokens (V28) it has no RLS and is reached only by the
-- identity module. The token is worthless on its own: Apple accepts it only together with a
-- client secret signed by our .p8 key, which is never in the database.
--
-- ON DELETE CASCADE like refresh_tokens and password_reset_codes, so
-- app_delete_current_account() (V33) needs no new statement. AccountDeletionService reads the
-- token first, in the same transaction, and revokes it once the delete has committed.
-- ---------------------------------------------------------------------------

CREATE TABLE apple_refresh_tokens (
    user_id       UUID          PRIMARY KEY REFERENCES users(user_id) ON DELETE CASCADE,
    refresh_token VARCHAR(1024) NOT NULL,
    updated_at    TIMESTAMPTZ   NOT NULL
);

GRANT SELECT, INSERT, UPDATE, DELETE ON apple_refresh_tokens TO linkup_app;
