package com.example.starter.auth.application;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.example.starter.auth.application.SecurityEvents.SecurityEventEntry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What happened lately in the account of the authenticated user. */
@Service
public class UserSecurityEvents {

	private static final int MAXIMUM = 100;

	private final UserSessions sessions;

	private final SecurityEvents events;

	private final Clock clock;

	UserSecurityEvents(UserSessions sessions, SecurityEvents events, Clock clock) {
		this.sessions = sessions;
		this.events = events;
		this.clock = clock;
	}

	/**
	 * The newest first. An event past its 90 days is left out even if its row still exists.
	 * @throws SessionClosedException if the current session is not open
	 */
	@Transactional(readOnly = true)
	public List<SecurityEventEntry> list(UUID userId, UUID currentSessionId) {
		sessions.list(userId, currentSessionId);
		return events.findRecent(userId, clock.instant().minus(ExpiredRows.SECURITY_EVENTS.kept()), MAXIMUM);
	}

}
