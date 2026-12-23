-- A login code remembers the session that it opened, so using it again can close that session.
-- Until it is used it has none.
ALTER TABLE login_codes
    DROP CONSTRAINT login_codes_only_reauth_has_session,
    ADD CONSTRAINT login_codes_reauth_has_session CHECK (purpose <> 'REAUTH' OR session_id IS NOT NULL),
    ADD CONSTRAINT login_codes_unused_login_has_no_session
        CHECK (purpose <> 'LOGIN' OR session_id IS NULL OR used_at IS NOT NULL);

ALTER TABLE sessions
    DROP CONSTRAINT sessions_revocation_reason_known,
    ADD CONSTRAINT sessions_revocation_reason_known
        CHECK (revocation_reason IN ('SIGNED_OUT', 'CLOSED_BY_USER', 'REFRESH_REUSE', 'CODE_REUSE', 'EMAIL_REMOVED'));

-- A session now ends 15 days after the login, used or not. Demos already end sooner.
-- Whole seconds, like the dates of the tokens.
UPDATE sessions SET expires_at = date_trunc('second', started_at) + interval '15 days'
WHERE expires_at > date_trunc('second', started_at) + interval '15 days';

UPDATE refresh_tokens t SET expires_at = s.expires_at
FROM sessions s
WHERE s.id = t.session_id AND t.expires_at > s.expires_at;
