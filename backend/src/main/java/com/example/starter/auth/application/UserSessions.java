package com.example.starter.auth.application;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import com.example.starter.auth.application.SessionStore.OpenSession;
import com.example.starter.auth.domain.DeviceName;
import com.example.starter.auth.domain.RevocationReason;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The sessions of the authenticated user. Except for signing out, everything asks the database
 * whether the current session is still open: after a restart the recent list is empty, and a stolen
 * token of a closed session could otherwise close the legitimate ones (docs/adr/0008).
 */
@Service
public class UserSessions {

	private final SessionStore sessions;

	private final SessionRevoker revoker;

	private final RecentRevocations recentRevocations;

	private final Clock clock;

	UserSessions(SessionStore sessions, SessionRevoker revoker, RecentRevocations recentRevocations, Clock clock) {
		this.sessions = sessions;
		this.revoker = revoker;
		this.recentRevocations = recentRevocations;
		this.clock = clock;
	}

	/** @throws SessionClosedException if the current session is not open */
	@Transactional(readOnly = true)
	public List<OpenSession> list(UUID userId, UUID currentSessionId) {
		List<OpenSession> open = sessions.findOpen(userId, clock.instant());
		requireOpen(currentSessionId, open.stream().map(OpenSession::id).toList());
		return open;
	}

	@Transactional
	public void signOut(UUID userId, UUID currentSessionId) {
		revoker.revoke(userId, currentSessionId, RevocationReason.SIGNED_OUT);
	}

	/**
	 * Returns false if the user has no open session with this identifier.
	 * @throws SessionClosedException if the current session is not open
	 */
	@Transactional
	public boolean close(UUID userId, UUID currentSessionId, UUID sessionId) {
		return closeMatching(userId, currentSessionId, sessionId::equals);
	}

	/** @throws SessionClosedException if the current session is not open */
	@Transactional
	public void closeOthers(UUID userId, UUID currentSessionId) {
		closeMatching(userId, currentSessionId, id -> !id.equals(currentSessionId));
	}

	/**
	 * Locks the current session until the transaction ends, and returns its device.
	 * @throws SessionClosedException if the current session is not open
	 */
	DeviceName lockCurrent(UUID userId, UUID currentSessionId) {
		return lockIfOpen(userId, currentSessionId).orElseThrow(() -> closed(currentSessionId));
	}

	Optional<DeviceName> lockIfOpen(UUID userId, UUID sessionId) {
		return sessions.lockIfOpen(userId, sessionId, clock.instant());
	}

	/**
	 * Locks every session of the user, also the closed ones, because deleting the user deletes them.
	 * @throws SessionClosedException if the current session is not open
	 */
	void lockAll(UUID userId, UUID currentSessionId) {
		sessions.lockAll(userId);
		lockCurrent(userId, currentSessionId);
	}

	private boolean closeMatching(UUID userId, UUID currentSessionId, Predicate<UUID> chosen) {
		// Locks them all, so two sessions cannot close each other at the same time.
		List<UUID> open = sessions.lockOpen(userId, clock.instant());
		requireOpen(currentSessionId, open);
		List<UUID> closing = open.stream().filter(chosen).toList();
		closing.forEach(id -> revoker.revoke(userId, id, RevocationReason.CLOSED_BY_USER));
		return !closing.isEmpty();
	}

	private void requireOpen(UUID currentSessionId, List<UUID> open) {
		if (!open.contains(currentSessionId)) {
			throw closed(currentSessionId);
		}
	}

	private SessionClosedException closed(UUID sessionId) {
		recentRevocations.add(sessionId);
		return new SessionClosedException();
	}

}
