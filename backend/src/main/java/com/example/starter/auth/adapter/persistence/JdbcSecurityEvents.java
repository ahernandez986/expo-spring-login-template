package com.example.starter.auth.adapter.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.example.starter.auth.application.PurgeTrigger;
import com.example.starter.auth.application.SecurityEvents;
import com.example.starter.auth.domain.DeviceName;
import com.example.starter.auth.domain.SecurityEventType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
class JdbcSecurityEvents implements SecurityEvents {

	private final JdbcClient jdbc;

	private final PurgeTrigger purge;

	JdbcSecurityEvents(JdbcClient jdbc, PurgeTrigger purge) {
		this.jdbc = jdbc;
		this.purge = purge;
	}

	@Override
	public void write(SecurityEventType type, UUID userId, UUID sessionId, DeviceName device, Instant now) {
		insert(type, userId, sessionId, device.value(), now);
	}

	@Override
	public void writeAccountDeleted(Instant now) {
		insert(SecurityEventType.ACCOUNT_DELETED, null, null, null, now);
	}

	private void insert(SecurityEventType type, UUID userId, UUID sessionId, String device, Instant now) {
		jdbc.sql("""
				INSERT INTO security_events (id, user_id, session_id, type, device_name, occurred_at)
				VALUES (:id, :userId, :sessionId, :type, :device, :now)
				""")
			.param("id", UUID.randomUUID())
			.param("userId", userId)
			.param("sessionId", sessionId)
			.param("type", type.name())
			.param("device", device)
			.param("now", now.atOffset(ZoneOffset.UTC))
			.update();
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

			@Override
			public void afterCommit() {
				purge.eventRecorded();
			}

		});
	}

	@Override
	public List<SecurityEventEntry> findRecent(UUID userId, Instant after, int maximum) {
		return jdbc.sql("""
				SELECT id, type, device_name, occurred_at FROM security_events
				WHERE user_id = :userId AND occurred_at > :after
				ORDER BY occurred_at DESC, id
				LIMIT :maximum
				""")
			.param("userId", userId)
			.param("after", after.atOffset(ZoneOffset.UTC))
			.param("maximum", maximum)
			.query((row, index) -> new SecurityEventEntry(row.getObject("id", UUID.class),
					SecurityEventType.valueOf(row.getString("type")), new DeviceName(row.getString("device_name")),
					row.getObject("occurred_at", OffsetDateTime.class).toInstant()))
			.list();
	}

}
