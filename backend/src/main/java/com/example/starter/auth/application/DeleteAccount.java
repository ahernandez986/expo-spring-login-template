package com.example.starter.auth.application;

import java.time.Clock;
import java.util.UUID;

import com.example.starter.auth.UserDeletedEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Deletes a user and everything about them, without a way back (docs/adr/0011). */
@Service
public class DeleteAccount {

	private final UserSessions sessions;

	private final Reauthentication reauthentication;

	private final UserStore users;

	private final SecurityEvents securityEvents;

	private final SessionRevoker revoker;

	private final ApplicationEventPublisher modules;

	private final Clock clock;

	DeleteAccount(UserSessions sessions, Reauthentication reauthentication, UserStore users,
			SecurityEvents securityEvents, SessionRevoker revoker, ApplicationEventPublisher modules, Clock clock) {
		this.sessions = sessions;
		this.reauthentication = reauthentication;
		this.users = users;
		this.securityEvents = securityEvents;
		this.revoker = revoker;
		this.modules = modules;
		this.clock = clock;
	}

	/**
	 * Returns false, without any change, if the permission does not work. Repeating a deletion finds
	 * the session closed, so it has no effect either.
	 * @throws SessionClosedException if the current session is not open
	 */
	@Transactional
	public boolean delete(UUID userId, UUID currentSessionId, String permission) {
		sessions.lockAll(userId, currentSessionId);
		if (!reauthentication.usePermission(userId, currentSessionId, permission)) {
			return false;
		}
		users.delete(userId);
		securityEvents.writeAccountDeleted(clock.instant());
		modules.publishEvent(new UserDeletedEvent(userId));
		revoker.rejectTokensOf(userId);
		return true;
	}

}
