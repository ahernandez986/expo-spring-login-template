package com.example.starter.auth.adapter.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.example.starter.auth.application.GoogleAccount;
import com.example.starter.auth.application.UserStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcUserStore implements UserStore {

	/** The contract requires a name, and Google may not send one. */
	private static final String UNKNOWN_NAME = "Usuario";

	private final JdbcClient jdbc;

	JdbcUserStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public UUID findOrCreate(GoogleAccount account, Instant now) {
		return updateEmail(account).orElseGet(() -> create(account, now));
	}

	@Override
	public Optional<UserProfile> findProfile(UUID userId) {
		return jdbc.sql("""
				SELECT u.name, i.email, u.is_demo, u.expires_at, u.privacy_notice_version, u.privacy_notice_accepted_at
				FROM users u
				LEFT JOIN user_identities i ON i.user_id = u.id AND i.provider = 'GOOGLE'
				WHERE u.id = :id
				""")
			.param("id", userId)
			.query((row, index) -> new UserProfile(row.getString("name"), row.getString("email"),
					row.getBoolean("is_demo"), instant(row, "expires_at"), row.getString("privacy_notice_version"),
					instant(row, "privacy_notice_accepted_at")))
			.optional();
	}

	@Override
	public boolean acceptPrivacyNotice(UUID userId, String version, Instant now) {
		return jdbc.sql("""
				UPDATE users SET privacy_notice_version = :version,
				    privacy_notice_accepted_at = CASE WHEN privacy_notice_version = :version
				        THEN privacy_notice_accepted_at ELSE :now END
				WHERE id = :id
				""")
			.param("version", version)
			.param("now", now.atOffset(ZoneOffset.UTC))
			.param("id", userId)
			.update() == 1;
	}

	@Override
	public boolean hasGoogleAccount(UUID userId, String sub) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT FROM user_identities
				               WHERE user_id = :userId AND provider = 'GOOGLE' AND sub = :sub)
				""").param("userId", userId).param("sub", sub).query(Boolean.class).single();
	}

	/**
	 * First locks what others lock before they need the user: a login updates the identity and then
	 * inserts a code, and an exchange uses the code and then inserts a session. With the identity
	 * locked, no login can add another code.
	 */
	@Override
	public void delete(UUID userId) {
		jdbc.sql("SELECT id FROM user_identities WHERE user_id = :id ORDER BY id FOR UPDATE")
			.param("id", userId)
			.query(UUID.class)
			.list();
		jdbc.sql("SELECT id FROM login_codes WHERE user_id = :id ORDER BY id FOR UPDATE")
			.param("id", userId)
			.query(UUID.class)
			.list();
		jdbc.sql("DELETE FROM users WHERE id = :id").param("id", userId).update();
	}

	private static Instant instant(ResultSet row, String column) throws SQLException {
		OffsetDateTime date = row.getObject(column, OffsetDateTime.class);
		return date == null ? null : date.toInstant();
	}

	private Optional<UUID> updateEmail(GoogleAccount account) {
		return jdbc.sql("""
				UPDATE user_identities SET email = :email
				WHERE provider = 'GOOGLE' AND sub = :sub
				RETURNING user_id
				""")
			.param("email", account.email())
			.param("sub", account.sub())
			.query(UUID.class)
			.optional();
	}

	private UUID create(GoogleAccount account, Instant now) {
		UUID userId = UUID.randomUUID();
		String name = account.name() == null || account.name().isBlank() ? UNKNOWN_NAME : account.name();
		jdbc.sql("INSERT INTO users (id, name, is_demo, created_at) VALUES (:id, :name, FALSE, :now)")
			.param("id", userId)
			.param("name", name)
			.param("now", now.atOffset(ZoneOffset.UTC))
			.update();
		int created = jdbc.sql("""
				INSERT INTO user_identities (id, user_id, provider, sub, email)
				VALUES (:id, :userId, 'GOOGLE', :sub, :email)
				ON CONFLICT (provider, sub) DO NOTHING
				""")
			.param("id", UUID.randomUUID())
			.param("userId", userId)
			.param("sub", account.sub())
			.param("email", account.email())
			.update();
		if (created == 1) {
			return userId;
		}
		// Another first login of the same person finished in between.
		jdbc.sql("DELETE FROM users WHERE id = :id").param("id", userId).update();
		return updateEmail(account).orElseThrow();
	}

}
