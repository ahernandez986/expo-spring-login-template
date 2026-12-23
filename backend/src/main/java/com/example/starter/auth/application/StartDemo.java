package com.example.starter.auth.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.example.starter.auth.application.DemoStore.ActiveDemos;
import com.example.starter.auth.domain.DeviceName;
import com.example.starter.auth.domain.SecurityEventType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lets anyone try the application with a user of their own that ends after a day. */
@Service
public class StartDemo {

	static final Duration LIFETIME = Duration.ofHours(24);

	/** Counted in the database, so a restart does not forget it (docs/adr/0007). */
	static final int MAX_ACTIVE = 50;

	private final DemoStore demos;

	private final SessionStore sessions;

	private final SecurityEvents events;

	private final SessionTokenIssuer tokens;

	private final Secrets secrets;

	private final Clock clock;

	StartDemo(DemoStore demos, SessionStore sessions, SecurityEvents events, SessionTokenIssuer tokens,
			Secrets secrets, Clock clock) {
		this.demos = demos;
		this.sessions = sessions;
		this.events = events;
		this.tokens = tokens;
		this.secrets = secrets;
		this.clock = clock;
	}

	/** @throws DemosFullException if there are already too many */
	@Transactional
	public SessionTokens start(DeviceName device) {
		demos.lockStarts();
		// After the wait, which could have been long enough for another demo to end.
		Instant now = clock.instant();
		ActiveDemos active = demos.findActive(now);
		if (active.count() >= MAX_ACTIVE) {
			throw new DemosFullException(Duration.between(now, active.nextEnd()));
		}
		// Tokens hold whole seconds. With a fraction, the session would outlive its last token.
		Instant endsAt = now.truncatedTo(ChronoUnit.SECONDS).plus(LIFETIME);
		UUID userId = demos.create(now, endsAt);
		String refreshToken = tokens.newRefreshToken();
		UUID sessionId = sessions.open(userId, device, secrets.hash(refreshToken), now, endsAt);
		events.write(SecurityEventType.SIGNED_IN, userId, sessionId, device, now);
		return tokens.issueForDemo(userId, sessionId, endsAt, refreshToken, now);
	}

}
