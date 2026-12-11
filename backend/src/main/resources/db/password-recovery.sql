BEGIN;
SET LOCAL lock_timeout='10s';
CREATE TABLE IF NOT EXISTS employee_verified_emails (
 employee_id bigint PRIMARY KEY REFERENCES employees(id),
 email varchar(254) NOT NULL,
 verified_at timestamp NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS employee_verified_emails_lower_unique ON employee_verified_emails(lower(email));
CREATE TABLE IF NOT EXISTS password_recovery_challenges (
 id bigserial PRIMARY KEY,
 employee_id bigint NOT NULL REFERENCES employees(id),
 purpose varchar(10) NOT NULL CHECK(purpose IN ('ENROLL','RESET')),
 email varchar(254) NOT NULL,
 otp_hash varchar(64) NOT NULL,
 created_at timestamp NOT NULL,
 expires_at timestamp NOT NULL,
 failures integer NOT NULL DEFAULT 0 CHECK(failures >= 0),
 verified_at timestamp,
 token_hash varchar(64),
 token_expires_at timestamp,
 used_at timestamp
);
CREATE INDEX IF NOT EXISTS recovery_challenge_account_idx ON password_recovery_challenges(employee_id,purpose,created_at DESC);
CREATE UNIQUE INDEX IF NOT EXISTS recovery_token_unique ON password_recovery_challenges(token_hash) WHERE token_hash IS NOT NULL;
CREATE TABLE IF NOT EXISTS password_recovery_rate_events (
 id bigserial PRIMARY KEY,
 identity_hash varchar(64) NOT NULL,
 ip_hash varchar(64) NOT NULL,
 action varchar(12) NOT NULL,
 created_at timestamp NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS recovery_rate_identity_idx ON password_recovery_rate_events(identity_hash,created_at);
CREATE INDEX IF NOT EXISTS recovery_rate_ip_idx ON password_recovery_rate_events(ip_hash,created_at);
COMMIT;
