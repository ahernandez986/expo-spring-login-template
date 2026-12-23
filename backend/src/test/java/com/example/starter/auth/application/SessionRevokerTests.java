package com.example.starter.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;

import com.example.starter.auth.domain.RevocationReason;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** How the end of the transaction reaches the recent list. SessionTests covers the rest. */
class SessionRevokerTests {

	private final UUID session = UUID.randomUUID();

	private final RecentRevocations revocations = new RecentRevocations(Clock.systemUTC());

	private boolean listedBeforeTheCommit;

	private boolean answerLost;

	private final TransactionTemplate transaction = new TransactionTemplate(new AbstractPlatformTransactionManager() {

		@Override
		protected Object doGetTransaction() {
			return new Object();
		}

		@Override
		protected void doBegin(Object transaction, TransactionDefinition definition) {
			// Nothing to open.
		}

		@Override
		protected void doCommit(DefaultTransactionStatus status) {
			listedBeforeTheCommit = revocations.include(session);
			if (answerLost) {
				throw new TransactionSystemException("invented");
			}
		}

		@Override
		protected void doRollback(DefaultTransactionStatus status) {
			// Nothing to undo.
		}

	});

	@Test
	void theListWaitsForTheCommit() {
		revoke(false);

		assertThat(listedBeforeTheCommit).isFalse();
		assertThat(revocations.include(session)).isTrue();
	}

	@Test
	void aRollbackRevokesNothing() {
		revoke(true);

		assertThat(revocations.include(session)).isFalse();
	}

	@Test
	void ifTheAnswerToTheCommitIsLostTheSessionIsRejected() {
		answerLost = true;

		assertThatExceptionOfType(TransactionSystemException.class).isThrownBy(() -> revoke(false));

		assertThat(revocations.include(session)).isTrue();
	}

	private void revoke(boolean rollback) {
		SessionStore sessions = mock(SessionStore.class);
		when(sessions.revoke(any(), any(), any(), any())).thenReturn(Optional.empty());
		SessionRevoker revoker = new SessionRevoker(sessions, mock(SecurityEvents.class), revocations,
				Clock.systemUTC());
		transaction.executeWithoutResult(status -> {
			revoker.revoke(UUID.randomUUID(), session, RevocationReason.SIGNED_OUT);
			if (rollback) {
				status.setRollbackOnly();
			}
		});
	}

}
