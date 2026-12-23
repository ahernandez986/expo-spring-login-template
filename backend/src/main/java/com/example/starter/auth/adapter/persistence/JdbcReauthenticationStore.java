package com.example.starter.auth.adapter.persistence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.example.starter.auth.application.ReauthenticationStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Each use is one statement, so of two simultaneous ones the second waits and finds it used. */
@Repository
class JdbcReauthenticationStore implements ReauthenticationStore {

	private final JdbcClient jdbc;

	JdbcReauthenticationStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void saveRequest(UUID userId, UUID sessionId, byte[] requestHash, String codeChallenge, String redirectUri,
			String state, Instant expiresAt) {
		jdbc.sql("""
				INSERT INTO reauthentication_requests
				(id, user_id, session_id, request_hash, code_challenge, redirect_uri, state, expires_at)
				VALUES (:id, :userId, :sessionId, :hash, :challenge, :redirectUri, :state, :expiresAt)
				""")
			.param("id", UUID.randomUUID())
			.param("userId", userId)
			.param("sessionId", sessionId)
			.param("hash", requestHash)
			.param("challenge", codeChallenge)
			.param("redirectUri", redirectUri)
			.param("state", state)
			.param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
			.update();
	}

	@Override
	public Optional<OpenedRequest> openRequest(byte[] requestHash, byte[] nonceHash, Instant now) {
		return jdbc.sql("""
				UPDATE reauthentication_requests r SET used_at = :now, nonce_hash = :nonce
				WHERE request_hash = :hash AND used_at IS NULL AND expires_at > :now
				  AND EXISTS (SELECT FROM sessions s
				              WHERE s.id = r.session_id AND s.revoked_at IS NULL AND s.expires_at > :now)
				RETURNING id, redirect_uri, state
				""")
			.param("now", now.atOffset(ZoneOffset.UTC))
			.param("nonce", nonceHash)
			.param("hash", requestHash)
			.query((row, index) -> new OpenedRequest(row.getObject("id", UUID.class), row.getString("redirect_uri"),
					row.getString("state")))
			.optional();
	}

	@Override
	public Optional<StartedRequest> findRequest(UUID requestId) {
		return jdbc.sql("SELECT user_id, session_id FROM reauthentication_requests WHERE id = :id")
			.param("id", requestId)
			.query((row, index) -> new StartedRequest(row.getObject("user_id", UUID.class),
					row.getObject("session_id", UUID.class)))
			.optional();
	}

	@Override
	public Optional<FinishedRequest> finishRequest(UUID requestId, byte[] nonceHash, Instant now) {
		return jdbc.sql("""
				DELETE FROM reauthentication_requests
				WHERE id = :id AND nonce_hash = :nonce AND expires_at > :now
				RETURNING code_challenge, redirect_uri
				""")
			.param("id", requestId)
			.param("nonce", nonceHash)
			.param("now", now.atOffset(ZoneOffset.UTC))
			.query((row, index) -> new FinishedRequest(row.getString("code_challenge"), row.getString("redirect_uri")))
			.optional();
	}

	@Override
	public void saveCode(UUID userId, UUID sessionId, byte[] codeHash, String codeChallenge, String redirectUri,
			Instant expiresAt) {
		jdbc.sql("""
				INSERT INTO login_codes
				(id, user_id, session_id, purpose, code_hash, code_challenge, redirect_uri, expires_at)
				VALUES (:id, :userId, :sessionId, 'REAUTH', :hash, :challenge, :redirectUri, :expiresAt)
				""")
			.param("id", UUID.randomUUID())
			.param("userId", userId)
			.param("sessionId", sessionId)
			.param("hash", codeHash)
			.param("challenge", codeChallenge)
			.param("redirectUri", redirectUri)
			.param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
			.update();
	}

	@Override
	public Optional<String> useCode(UUID userId, UUID sessionId, byte[] codeHash, Instant now) {
		return jdbc.sql("""
				UPDATE login_codes SET used_at = :now
				WHERE code_hash = :hash AND purpose = 'REAUTH' AND user_id = :userId AND session_id = :sessionId
				  AND used_at IS NULL AND expires_at > :now
				RETURNING code_challenge
				""")
			.param("now", now.atOffset(ZoneOffset.UTC))
			.param("hash", codeHash)
			.param("userId", userId)
			.param("sessionId", sessionId)
			.query(String.class)
			.optional();
	}

	@Override
	public void savePermission(UUID userId, UUID sessionId, byte[] permissionHash, Instant expiresAt) {
		jdbc.sql("""
				INSERT INTO reauthentication_permissions (id, user_id, session_id, permission_hash, expires_at)
				VALUES (:id, :userId, :sessionId, :hash, :expiresAt)
				""")
			.param("id", UUID.randomUUID())
			.param("userId", userId)
			.param("sessionId", sessionId)
			.param("hash", permissionHash)
			.param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
			.update();
	}

	@Override
	public boolean usePermission(UUID userId, UUID sessionId, byte[] permissionHash, Instant now) {
		return jdbc.sql("""
				UPDATE reauthentication_permissions p SET used_at = :now
				WHERE permission_hash = :hash AND user_id = :userId AND session_id = :sessionId
				  AND used_at IS NULL AND expires_at > :now
				  AND EXISTS (SELECT FROM sessions s
				              WHERE s.id = p.session_id AND s.revoked_at IS NULL AND s.expires_at > :now)
				""")
			.param("now", now.atOffset(ZoneOffset.UTC))
			.param("hash", permissionHash)
			.param("userId", userId)
			.param("sessionId", sessionId)
			.update() == 1;
	}

}
