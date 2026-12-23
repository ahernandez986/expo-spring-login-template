package com.example.starter.auth.application;

import java.time.Duration;

/**
 * Rows that the purge deletes, in this order: a user goes only after its codes and sessions. Every
 * use already ignores an expired row, so deleting it late harms nobody (docs/adr/0009).
 */
public enum ExpiredRows {

	SECURITY_EVENTS(Duration.ofDays(90)),

	LOGIN_CODES(Duration.ZERO),

	REAUTHENTICATION_REQUESTS(Duration.ZERO),

	REAUTHENTICATION_PERMISSIONS(Duration.ZERO),

	/** Closed or expired, with their refresh tokens. Their events stay. */
	SESSIONS(Duration.ZERO),

	/** With everything they had. Other modules learn it from UserDeletedEvent. */
	DEMO_USERS(Duration.ZERO),

	/** Users who never accepted a privacy notice. */
	UNFINISHED_USERS(Duration.ofHours(24));

	private final Duration kept;

	ExpiredRows(Duration kept) {
		this.kept = kept;
	}

	/** Since the event, the expiry or the creation of the row. */
	public Duration kept() {
		return kept;
	}

}
