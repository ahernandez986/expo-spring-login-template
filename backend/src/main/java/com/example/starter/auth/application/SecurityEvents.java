package com.example.starter.auth.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.example.starter.auth.domain.DeviceName;
import com.example.starter.auth.domain.SecurityEventType;

/** The only way to write security events. They never hold an email, a token or an IP address. */
public interface SecurityEvents {

	/** Needs a transaction. */
	void write(SecurityEventType type, UUID userId, UUID sessionId, DeviceName device, Instant now);

	/** The only event without a user: that an account was deleted and when, not whose. Needs a transaction. */
	void writeAccountDeleted(Instant now);

	/** Those of one user after an instant, the newest first. */
	List<SecurityEventEntry> findRecent(UUID userId, Instant after, int maximum);

	record SecurityEventEntry(UUID id, SecurityEventType type, DeviceName device, Instant occurredAt) {
	}

}
