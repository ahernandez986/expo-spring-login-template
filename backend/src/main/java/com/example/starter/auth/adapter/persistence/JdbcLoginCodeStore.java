package com.example.starter.auth.adapter.persistence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.example.starter.auth.application.LoginCodeStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcLoginCodeStore implements LoginCodeStore {

	private final JdbcClient jdbc;

	JdbcLoginCodeStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void save(UUID userId, byte[] codeHash, String codeChallenge, String redirectUri,
			String privacyNoticeVersion, Instant expiresAt) {
		jdbc.sql("""
				INSERT INTO login_codes
				(id, user_id, purpose, code_hash, code_challenge, redirect_uri, privacy_notice_version, expires_at)
				VALUES (:id, :userId, 'LOGIN', :hash, :challenge, :redirectUri, :version, :expiresAt)
				""")
			.param("id", UUID.randomUUID())
			.param("userId", userId)
			.param("hash", codeHash)
			.param("challenge", codeChallenge)
			.param("redirectUri", redirectUri)
			.param("version", privacyNoticeVersion)
			.param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
			.update();
	}

	/** One statement, so of two simultaneous exchanges the second one waits and finds the code used. */
	@Override
	public Optional<UsedLoginCode> use(byte[] codeHash, Instant now) {
		return jdbc.sql("""
				UPDATE login_codes SET used_at = :now
				WHERE code_hash = :hash AND purpose = 'LOGIN' AND used_at IS NULL AND expires_at > :now
				RETURNING user_id, code_challenge, privacy_notice_version
				""")
			.param("now", now.atOffset(ZoneOffset.UTC))
			.param("hash", codeHash)
			.query((row, index) -> new UsedLoginCode(row.getObject("user_id", UUID.class),
					row.getString("code_challenge"), row.getString("privacy_notice_version")))
			.optional();
	}

	@Override
	public void opened(byte[] codeHash, UUID sessionId) {
		jdbc.sql("UPDATE login_codes SET session_id = :sessionId WHERE code_hash = :hash AND purpose = 'LOGIN'")
			.param("sessionId", sessionId)
			.param("hash", codeHash)
			.update();
	}

	@Override
	public Optional<OpenedSession> findOpened(byte[] codeHash) {
		return jdbc.sql("""
				SELECT user_id, session_id, code_challenge FROM login_codes
				WHERE code_hash = :hash AND purpose = 'LOGIN' AND session_id IS NOT NULL
				""")
			.param("hash", codeHash)
			.query((row, index) -> new OpenedSession(row.getObject("user_id", UUID.class),
					row.getObject("session_id", UUID.class), row.getString("code_challenge")))
			.optional();
	}

}
