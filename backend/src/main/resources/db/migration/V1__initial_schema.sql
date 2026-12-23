-- Tables of the auth module. The application creates the identifiers and sets every date from its
-- own clock, so there are no defaults. Hashes are SHA-256. Everything personal hangs from users.
-- docs/adr/0012-indices-de-auth.md explains the indexes, and which foreign keys have none.

CREATE TABLE users
(
    id                         UUID PRIMARY KEY,
    name                       TEXT NOT NULL,
    privacy_notice_version     TEXT,
    privacy_notice_accepted_at TIMESTAMP WITH TIME ZONE,
    created_at                 TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT users_privacy_notice_complete
        CHECK ((privacy_notice_version IS NULL) = (privacy_notice_accepted_at IS NULL))
);

-- The only table with an email. A person who is not authorized never gets a row.
CREATE TABLE user_identities
(
    id       UUID PRIMARY KEY,
    user_id  UUID NOT NULL REFERENCES users ON DELETE CASCADE,
    provider TEXT NOT NULL,
    sub      TEXT NOT NULL,
    email    TEXT NOT NULL,
    CONSTRAINT user_identities_provider_known CHECK (provider IN ('GOOGLE')),
    CONSTRAINT user_identities_provider_sub_key UNIQUE (provider, sub)
);
CREATE INDEX user_identities_user_id_idx ON user_identities (user_id);

CREATE TABLE sessions
(
    id                UUID PRIMARY KEY,
    user_id           UUID NOT NULL REFERENCES users ON DELETE CASCADE,
    device_name       TEXT NOT NULL,
    started_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    last_used_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at        TIMESTAMP WITH TIME ZONE,
    revocation_reason TEXT,
    CONSTRAINT sessions_device_name_length CHECK (char_length(device_name) BETWEEN 1 AND 60),
    CONSTRAINT sessions_revocation_complete CHECK ((revoked_at IS NULL) = (revocation_reason IS NULL)),
    CONSTRAINT sessions_revocation_reason_known
        CHECK (revocation_reason IN ('SIGNED_OUT', 'CLOSED_BY_USER', 'REFRESH_REUSE', 'CODE_REUSE', 'EMAIL_REMOVED')),
    -- Lets other tables require that a session belongs to their user.
    CONSTRAINT sessions_id_user_id_key UNIQUE (id, user_id)
);
CREATE INDEX sessions_user_id_idx ON sessions (user_id);
CREATE INDEX sessions_expires_at_idx ON sessions (expires_at);
CREATE INDEX sessions_revoked_at_idx ON sessions (revoked_at) WHERE revoked_at IS NOT NULL;

-- Rotated tokens stay while their session lives, to detect reuse, and are deleted with it.
CREATE TABLE refresh_tokens
(
    id         UUID PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES sessions ON DELETE CASCADE,
    token_hash BYTEA NOT NULL,
    state      TEXT NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT refresh_tokens_hash_length CHECK (octet_length(token_hash) = 32),
    CONSTRAINT refresh_tokens_hash_key UNIQUE (token_hash),
    CONSTRAINT refresh_tokens_state_known CHECK (state IN ('ACTIVE', 'ROTATED', 'REVOKED'))
);
CREATE INDEX refresh_tokens_session_id_idx ON refresh_tokens (session_id);
-- Two simultaneous refreshes can never leave two usable tokens.
CREATE UNIQUE INDEX refresh_tokens_one_active_per_session_idx ON refresh_tokens (session_id) WHERE state = 'ACTIVE';

CREATE TABLE login_codes
(
    id                     UUID PRIMARY KEY,
    user_id                UUID NOT NULL REFERENCES users ON DELETE CASCADE,
    session_id             UUID,
    purpose                TEXT NOT NULL,
    code_hash              BYTEA NOT NULL,
    code_challenge         TEXT NOT NULL,
    redirect_uri           TEXT NOT NULL,
    privacy_notice_version TEXT,
    expires_at             TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at                TIMESTAMP WITH TIME ZONE,
    CONSTRAINT login_codes_session_of_user
        FOREIGN KEY (session_id, user_id) REFERENCES sessions (id, user_id) ON DELETE CASCADE,
    CONSTRAINT login_codes_purpose_known CHECK (purpose IN ('LOGIN', 'REAUTH')),
    CONSTRAINT login_codes_reauth_has_session CHECK (purpose <> 'REAUTH' OR session_id IS NOT NULL),
    -- Once used, a login code remembers the session that it opened, so using it again can close it.
    CONSTRAINT login_codes_unused_login_has_no_session
        CHECK (purpose <> 'LOGIN' OR session_id IS NULL OR used_at IS NOT NULL),
    CONSTRAINT login_codes_only_login_has_notice
        CHECK ((purpose = 'LOGIN') = (privacy_notice_version IS NOT NULL)),
    CONSTRAINT login_codes_hash_length CHECK (octet_length(code_hash) = 32),
    CONSTRAINT login_codes_hash_key UNIQUE (code_hash),
    CONSTRAINT login_codes_challenge_length CHECK (char_length(code_challenge) = 43)
);
CREATE INDEX login_codes_expires_at_idx ON login_codes (expires_at);

-- The browser brings only the request identifier, so the rest of the return to the app waits here.
CREATE TABLE reauthentication_requests
(
    id             UUID PRIMARY KEY,
    user_id        UUID NOT NULL REFERENCES users ON DELETE CASCADE,
    session_id     UUID NOT NULL,
    request_hash   BYTEA NOT NULL,
    code_challenge TEXT NOT NULL,
    redirect_uri   TEXT NOT NULL,
    state          TEXT NOT NULL,
    nonce_hash     BYTEA,
    expires_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at        TIMESTAMP WITH TIME ZONE,
    CONSTRAINT reauthentication_requests_session_of_user
        FOREIGN KEY (session_id, user_id) REFERENCES sessions (id, user_id) ON DELETE CASCADE,
    CONSTRAINT reauthentication_requests_hash_length CHECK (octet_length(request_hash) = 32),
    CONSTRAINT reauthentication_requests_hash_key UNIQUE (request_hash),
    CONSTRAINT reauthentication_requests_challenge_length CHECK (char_length(code_challenge) = 43),
    CONSTRAINT reauthentication_requests_nonce_length CHECK (octet_length(nonce_hash) = 32),
    -- Opening the request uses it and creates the nonce that Google must return.
    CONSTRAINT reauthentication_requests_used_with_nonce CHECK ((used_at IS NULL) = (nonce_hash IS NULL))
);
CREATE INDEX reauthentication_requests_expires_at_idx ON reauthentication_requests (expires_at);

CREATE TABLE reauthentication_permissions
(
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES users ON DELETE CASCADE,
    session_id      UUID NOT NULL,
    permission_hash BYTEA NOT NULL,
    expires_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at         TIMESTAMP WITH TIME ZONE,
    CONSTRAINT reauthentication_permissions_session_of_user
        FOREIGN KEY (session_id, user_id) REFERENCES sessions (id, user_id) ON DELETE CASCADE,
    CONSTRAINT reauthentication_permissions_hash_length CHECK (octet_length(permission_hash) = 32),
    CONSTRAINT reauthentication_permissions_hash_key UNIQUE (permission_hash)
);
CREATE INDEX reauthentication_permissions_expires_at_idx ON reauthentication_permissions (expires_at);

-- No IP, email or token. session_id has no foreign key because events outlive purged sessions.
CREATE TABLE security_events
(
    id          UUID PRIMARY KEY,
    user_id     UUID REFERENCES users ON DELETE CASCADE,
    session_id  UUID,
    type        TEXT NOT NULL,
    device_name TEXT,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT security_events_type_known
        CHECK (type IN ('SIGNED_IN', 'SIGNED_OUT', 'SESSION_REVOKED', 'REFRESH_REUSE_DETECTED', 'EMAIL_REMOVED',
                        'REAUTHENTICATED', 'ACCOUNT_DELETED')),
    CONSTRAINT security_events_device_name_length CHECK (char_length(device_name) BETWEEN 1 AND 60),
    -- A deleted account leaves only that it happened and when, not whose it was.
    CONSTRAINT security_events_only_deletion_is_anonymous CHECK ((type = 'ACCOUNT_DELETED') = (user_id IS NULL)),
    CONSTRAINT security_events_deletion_has_no_details
        CHECK (type <> 'ACCOUNT_DELETED' OR (session_id IS NULL AND device_name IS NULL))
);
CREATE INDEX security_events_user_id_occurred_at_idx ON security_events (user_id, occurred_at DESC);
CREATE INDEX security_events_occurred_at_idx ON security_events (occurred_at);

-- Outbox of Spring Modulith 2.2. Events carry identifiers only, and completed ones are deleted.
CREATE TABLE event_publication
(
    id                     UUID PRIMARY KEY,
    listener_id            TEXT NOT NULL,
    event_type             TEXT NOT NULL,
    serialized_event       TEXT NOT NULL,
    publication_date       TIMESTAMP WITH TIME ZONE NOT NULL,
    completion_date        TIMESTAMP WITH TIME ZONE,
    status                 TEXT,
    completion_attempts    INT,
    last_resubmission_date TIMESTAMP WITH TIME ZONE
);
CREATE INDEX event_publication_serialized_event_hash_idx ON event_publication USING hash (serialized_event);
CREATE INDEX event_publication_by_completion_date_idx ON event_publication (completion_date);
