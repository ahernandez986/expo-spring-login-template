package com.example.starter.auth.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sessions and users revoked a short time ago, whose access tokens have not expired yet. Every
 * request asks, without using the database (docs/adr/0008-revocacion-en-memoria.md). It is empty
 * after a restart.
 */
public class RecentRevocations {

	/** Outlasts the 15 minutes of an access token plus the 30 seconds of clock tolerance. */
	static final Duration LIFETIME = Duration.ofMinutes(16);

	private final Clock clock;

	/** Has no maximum size, because dropping an entry would undo a revocation. */
	private final Map<UUID, Instant> endings = new ConcurrentHashMap<>();

	public RecentRevocations(Clock clock) {
		this.clock = clock;
	}

	/** Only after the transaction commits. The identifier can be of a session or of a user. */
	public void add(UUID id) {
		Instant now = clock.instant();
		endings.values().removeIf(end -> !now.isBefore(end));
		endings.put(id, now.plus(LIFETIME));
	}

	public boolean include(UUID id) {
		Instant end = endings.get(id);
		return end != null && clock.instant().isBefore(end);
	}

	int size() {
		return endings.size();
	}

}
