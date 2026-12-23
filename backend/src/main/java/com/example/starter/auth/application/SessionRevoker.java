package com.example.starter.auth.application;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import com.example.starter.auth.domain.RevocationReason;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The only way to revoke a session, in the database, with its event, and in the recent list. It also
 * rejects the tokens of a deleted user.
 */
@Component
class SessionRevoker {

	private final SessionStore sessions;

	private final SecurityEvents events;

	private final RecentRevocations recentRevocations;

	private final Clock clock;

	SessionRevoker(SessionStore sessions, SecurityEvents events, RecentRevocations recentRevocations, Clock clock) {
		this.sessions = sessions;
		this.events = events;
		this.recentRevocations = recentRevocations;
		this.clock = clock;
	}

	/**
	 * A session that was already revoked leaves no other event, but its access tokens are rejected
	 * again, because a restart empties the list.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void revoke(UUID userId, UUID sessionId, RevocationReason reason) {
		Instant now = clock.instant();
		sessions.revoke(userId, sessionId, reason, now)
			.ifPresent(device -> events.write(reason.event(), userId, sessionId, device, now));
		rejectAfterCommit(sessionId);
	}

	/** Of every session. The rows of the user are deleted in the same transaction. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void rejectTokensOf(UUID deletedUserId) {
		rejectAfterCommit(deletedUserId);
	}

	private void rejectAfterCommit(UUID id) {
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

			/** If the answer to the commit is lost, the change may be saved, so the tokens are rejected. */
			@Override
			public void afterCompletion(int status) {
				if (status != STATUS_ROLLED_BACK) {
					recentRevocations.add(id);
				}
			}

		});
	}

}
