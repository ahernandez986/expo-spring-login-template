package com.example.starter.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.example.starter.auth.application.SessionStore.StoredRefreshToken;
import com.example.starter.auth.domain.RevocationReason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A session that is always over its limit. SessionTests and LimitTests cover the rest. */
class RefreshSessionTests {

	private static final Instant NOW = Instant.parse("2030-01-15T12:00:00Z");

	private final UUID user = UUID.randomUUID();

	private final UUID session = UUID.randomUUID();

	private final SessionStore sessions = mock();

	private final SessionRevoker revoker = mock();

	private final SessionTokenIssuer tokens = mock();

	private final RefreshSession refreshSession = new RefreshSession(sessions, revoker,
			AuthorizedEmails.parse("persona_inventada@gmail.com"), id -> {
				throw new TooManyAttemptsException(Duration.ofMinutes(1));
			}, tokens, mock(), Clock.fixed(NOW, ZoneOffset.UTC));

	@ParameterizedTest
	@CsvSource({ "true, persona_inventada@gmail.com, REFRESH_REUSE", "false, otra_persona@gmail.com, EMAIL_REMOVED" })
	void theLimitDoesNotDelayARevocation(boolean rotated, String email, RevocationReason reason) {
		found(rotated, email);

		assertThat(refreshSession.refresh("invented", true)).isEmpty();

		verify(revoker).revoke(user, session, reason);
	}

	@Test
	void aReusedTokenClosesTheSessionAlsoWithTheLoginOff() {
		found(true, "persona_inventada@gmail.com");

		assertThat(refreshSession.refresh("invented", false)).isEmpty();

		verify(revoker).revoke(user, session, RevocationReason.REFRESH_REUSE);
	}

	@Test
	void overTheLimitNothingChanges() {
		found(false, "persona_inventada@gmail.com");

		assertThatExceptionOfType(TooManyAttemptsException.class).isThrownBy(() -> refreshSession.refresh("invented", true));

		verify(sessions, never()).rotate(any(), any(), any(), any(), any());
		verifyNoInteractions(revoker, tokens);
	}

	private void found(boolean rotated, String email) {
		when(sessions.lockByRefreshToken(any())).thenReturn(Optional
			.of(new StoredRefreshToken(user, session, false, rotated, NOW.plusSeconds(1), email, "invented-1", null)));
	}

}
