package com.example.starter.auth.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AccessTokenClaimsTests {

	private static final UUID USER = UUID.randomUUID();

	private static final UUID SESSION = UUID.randomUUID();

	private static final Instant NOW = Instant.parse("2030-01-01T00:00:00.900Z");

	private static final Instant SECOND = Instant.parse("2030-01-01T00:00:00Z");

	@Test
	void aUserTokenLastsFifteenMinutes() {
		assertThat(AccessTokenClaims.forUser(USER, SESSION, "invented-1", NOW.plusSeconds(86_400), NOW)).isEqualTo(new AccessTokenClaims(USER,
				SESSION, "invented-1", false, SECOND, SECOND.plus(Duration.ofMinutes(15))));
	}

	@ParameterizedTest
	@CsvSource({ "2030-01-01T00:14:59.999Z, 2030-01-01T00:14:59Z", "2030-01-01T00:00:01Z, 2030-01-01T00:00:01Z" })
	void aUserTokenNeverOutlivesTheSession(Instant sessionEndsAt, Instant expiresAt) {
		assertThat(AccessTokenClaims.forUser(USER, SESSION, "invented-1", sessionEndsAt, NOW))
			.isEqualTo(new AccessTokenClaims(USER, SESSION, "invented-1", false, SECOND, expiresAt));
	}

	@ParameterizedTest
	@CsvSource({ "2030-01-02T00:00:00Z, 2030-01-01T00:15:00Z", //
			"2030-01-01T00:15:01Z, 2030-01-01T00:15:00Z", //
			"2030-01-01T00:14:59.999Z, 2030-01-01T00:14:59Z", //
			"2030-01-01T00:00:01Z, 2030-01-01T00:00:01Z" })
	void aDemoTokenNeverOutlivesTheDemo(Instant demoEndsAt, Instant expiresAt) {
		assertThat(AccessTokenClaims.forDemo(USER, SESSION, demoEndsAt, NOW))
			.isEqualTo(new AccessTokenClaims(USER, SESSION, null, true, SECOND, expiresAt));
	}

	@ParameterizedTest
	@CsvSource({ "2030-01-01T00:00:00.950Z", "2030-01-01T00:00:00Z", "2029-12-31T23:59:59Z" })
	void anEndedDemoGetsNoToken(Instant demoEndsAt) {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> AccessTokenClaims.forDemo(USER, SESSION, demoEndsAt, NOW));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> AccessTokenClaims.forUser(USER, SESSION, null, demoEndsAt, NOW));
	}

}
