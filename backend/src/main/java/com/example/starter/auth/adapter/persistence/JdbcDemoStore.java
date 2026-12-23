package com.example.starter.auth.adapter.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.example.starter.auth.application.DemoStore;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcDemoStore implements DemoStore {

	/** Any number works while nothing else in this database uses it. */
	private static final long STARTS_LOCK = 7_213_050_024L;

	private final JdbcClient jdbc;

	JdbcDemoStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Released by the end of the transaction, which also works through the connection pooler of Neon. */
	@Override
	public void lockStarts() {
		jdbc.sql("SELECT pg_advisory_xact_lock(:key)").param("key", STARTS_LOCK).query((row, index) -> true).single();
	}

	@Override
	public ActiveDemos findActive(Instant now) {
		return jdbc.sql("""
				SELECT count(*) AS active, min(expires_at) AS next_end FROM users
				WHERE is_demo AND expires_at > :now
				""").param("now", now.atOffset(ZoneOffset.UTC)).query((row, index) -> {
			OffsetDateTime nextEnd = row.getObject("next_end", OffsetDateTime.class);
			return new ActiveDemos(row.getInt("active"), nextEnd == null ? null : nextEnd.toInstant());
		}).single();
	}

	@Override
	public UUID create(Instant now, Instant endsAt) {
		UUID userId = UUID.randomUUID();
		jdbc.sql("INSERT INTO users (id, is_demo, expires_at, created_at) VALUES (:id, TRUE, :endsAt, :now)")
			.param("id", userId)
			.param("endsAt", endsAt.atOffset(ZoneOffset.UTC))
			.param("now", now.atOffset(ZoneOffset.UTC))
			.update();
		return userId;
	}

}
