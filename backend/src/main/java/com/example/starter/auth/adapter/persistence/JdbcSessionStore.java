package com.example.starter.auth.adapter.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.starter.auth.application.SessionStore;
import com.example.starter.auth.domain.DeviceName;
import com.example.starter.auth.domain.RevocationReason;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcSessionStore implements SessionStore {

	private final JdbcClient jdbc;

	JdbcSessionStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public UUID open(UUID userId, DeviceName device, byte[] refreshTokenHash, Instant now, Instant expiresAt) {
		UUID sessionId = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO sessions (id, user_id, device_name, started_at, last_used_at, expires_at)
				VALUES (:id, :userId, :device, :now, :now, :expiresAt)
				""")
			.param("id", sessionId)
			.param("userId", userId)
			.param("device", device.value())
			.param("now", now.atOffset(ZoneOffset.UTC))
			.param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
			.update();
		insertActiveToken(sessionId, refreshTokenHash, expiresAt);
		return sessionId;
	}

	/**
	 * Two statements: the second one starts after the lock, so it sees what a simultaneous refresh or
	 * revocation has just committed.
	 */
	@Override
	public Optional<StoredRefreshToken> lockByRefreshToken(byte[] refreshTokenHash) {
		Optional<UUID> locked = jdbc.sql("""
				SELECT id FROM sessions
				WHERE id = (SELECT session_id FROM refresh_tokens WHERE token_hash = :hash)
				FOR UPDATE
				""").param("hash", refreshTokenHash).query(UUID.class).optional();
		// Only a demo can lack a Google identity. Any other user without one finds nothing.
		return locked.flatMap(id -> jdbc.sql("""
				SELECT s.user_id, s.id, s.revoked_at IS NOT NULL AS revoked, t.state = 'ROTATED' AS rotated,
				       t.expires_at, i.email, u.privacy_notice_version, u.expires_at AS demo_ends_at
				FROM refresh_tokens t
				JOIN sessions s ON s.id = t.session_id
				JOIN users u ON u.id = s.user_id
				LEFT JOIN user_identities i ON i.user_id = u.id AND i.provider = 'GOOGLE'
				WHERE t.token_hash = :hash AND (u.is_demo OR i.id IS NOT NULL)
				""")
			.param("hash", refreshTokenHash)
			.query((row, index) -> new StoredRefreshToken(row.getObject("user_id", UUID.class),
					row.getObject("id", UUID.class), row.getBoolean("revoked"), row.getBoolean("rotated"),
					instant(row, "expires_at"), row.getString("email"), row.getString("privacy_notice_version"),
					row.getObject("demo_ends_at") == null ? null : instant(row, "demo_ends_at")))
			.optional());
	}

	/** The old token first, because the database allows a single active one per session. */
	@Override
	public void rotate(UUID userId, UUID sessionId, byte[] newRefreshTokenHash, Instant now, Instant tokenExpiresAt) {
		int used = jdbc.sql("""
				UPDATE sessions SET last_used_at = :now
				WHERE id = :id AND user_id = :userId AND revoked_at IS NULL
				""")
			.param("now", now.atOffset(ZoneOffset.UTC))
			.param("id", sessionId)
			.param("userId", userId)
			.update();
		if (used != 1) {
			throw new IllegalStateException("Only an open session can be refreshed");
		}
		retireActiveToken(sessionId, "ROTATED");
		insertActiveToken(sessionId, newRefreshTokenHash, tokenExpiresAt);
	}

	@Override
	public List<OpenSession> findOpen(UUID userId, Instant now) {
		return jdbc.sql("""
				SELECT id, device_name, started_at, last_used_at FROM sessions
				WHERE user_id = :userId AND revoked_at IS NULL AND expires_at > :now
				ORDER BY last_used_at DESC, id
				""")
			.param("userId", userId)
			.param("now", now.atOffset(ZoneOffset.UTC))
			.query((row, index) -> new OpenSession(row.getObject("id", UUID.class),
					new DeviceName(row.getString("device_name")), instant(row, "started_at"),
					instant(row, "last_used_at")))
			.list();
	}

	/** Always in the same order, so two transactions cannot wait for each other. */
	@Override
	public List<UUID> lockOpen(UUID userId, Instant now) {
		return jdbc.sql("""
				SELECT id FROM sessions
				WHERE user_id = :userId AND revoked_at IS NULL AND expires_at > :now
				ORDER BY id
				FOR UPDATE
				""").param("userId", userId).param("now", now.atOffset(ZoneOffset.UTC)).query(UUID.class).list();
	}

	@Override
	public Optional<DeviceName> lockIfOpen(UUID userId, UUID sessionId, Instant now) {
		return jdbc.sql("""
				SELECT device_name FROM sessions
				WHERE id = :id AND user_id = :userId AND revoked_at IS NULL AND expires_at > :now
				FOR UPDATE
				""")
			.param("id", sessionId)
			.param("userId", userId)
			.param("now", now.atOffset(ZoneOffset.UTC))
			.query((row, index) -> new DeviceName(row.getString("device_name")))
			.optional();
	}

	/** In the same order as lockOpen. */
	@Override
	public void lockAll(UUID userId) {
		jdbc.sql("SELECT id FROM sessions WHERE user_id = :userId ORDER BY id FOR UPDATE")
			.param("userId", userId)
			.query(UUID.class)
			.list();
	}

	@Override
	public Optional<DeviceName> revoke(UUID userId, UUID sessionId, RevocationReason reason, Instant now) {
		Optional<DeviceName> device = jdbc.sql("""
				UPDATE sessions SET revoked_at = :now, revocation_reason = :reason
				WHERE id = :id AND user_id = :userId AND revoked_at IS NULL
				RETURNING device_name
				""")
			.param("now", now.atOffset(ZoneOffset.UTC))
			.param("reason", reason.name())
			.param("id", sessionId)
			.param("userId", userId)
			.query((row, index) -> new DeviceName(row.getString("device_name")))
			.optional();
		device.ifPresent(revoked -> retireActiveToken(sessionId, "REVOKED"));
		return device;
	}

	private void retireActiveToken(UUID sessionId, String state) {
		jdbc.sql("UPDATE refresh_tokens SET state = :state WHERE session_id = :sessionId AND state = 'ACTIVE'")
			.param("state", state)
			.param("sessionId", sessionId)
			.update();
	}

	private void insertActiveToken(UUID sessionId, byte[] hash, Instant expiresAt) {
		jdbc.sql("""
				INSERT INTO refresh_tokens (id, session_id, token_hash, state, expires_at)
				VALUES (:id, :sessionId, :hash, 'ACTIVE', :expiresAt)
				""")
			.param("id", UUID.randomUUID())
			.param("sessionId", sessionId)
			.param("hash", hash)
			.param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
			.update();
	}

	private static Instant instant(ResultSet row, String column) throws SQLException {
		return row.getObject(column, OffsetDateTime.class).toInstant();
	}

}
