package com.example.starter.auth.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.example.starter.auth.application.TooManyAttemptsException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

class AttemptLimitsTests {

	private final FakeGoogle.LimitsTime time = new FakeGoogle.LimitsTime();

	private final AttemptLimits limits = new AttemptLimits(AuthSettingsTests.limits(), new ClientAddress(false), time);

	@BeforeEach
	void stopTime() {
		time.stop();
	}

	/** The numbers of application.yml. */
	@ParameterizedTest
	@CsvSource({ "LOGIN_START, 10, 60", "LOGIN_EXCHANGE, 10, 60", "REAUTHENTICATION_START, 10, 60",
			"REFRESH, 30, 120", "DEMO, 3, 20" })
	void everyPublicRouteHasItsLimits(PublicRoute route, int perAddress, int global) {
		assertThat(accepted(() -> count(route, 1), 200)).isEqualTo(perAddress);
		int[] address = { 1 };
		assertThat(accepted(() -> count(route, ++address[0]), 250)).isEqualTo(global - perAddress);

		time.advance(route == PublicRoute.DEMO ? Duration.ofHours(1) : Duration.ofMinutes(10));

		assertThat(accepted(() -> count(route, 1), 200)).isEqualTo(perAddress);
	}

	@Test
	void anAddressGetsItsDemosBackTogetherAfterAnHour() {
		assertThat(accepted(() -> count(PublicRoute.DEMO, 1), 5)).isEqualTo(3);

		time.advance(Duration.ofHours(1).minusNanos(1));
		assertThat(accepted(() -> count(PublicRoute.DEMO, 1), 5)).isZero();
		time.advance(Duration.ofNanos(1));
		assertThat(accepted(() -> count(PublicRoute.DEMO, 1), 5)).isEqualTo(3);
	}

	@Test
	void routesDoNotShareTheirLimits() {
		accepted(() -> count(PublicRoute.LOGIN_START, 1), 11);

		assertThat(accepted(() -> count(PublicRoute.LOGIN_EXCHANGE, 1), 11)).isEqualTo(10);
	}

	@Test
	void sessionsHaveTheirOwnLimits() {
		UUID session = UUID.randomUUID();
		assertThat(accepted(() -> refresh(session), 100)).isEqualTo(10);
		assertThat(accepted(() -> request(session), 100)).isEqualTo(60);
		assertThat(accepted(() -> refresh(UUID.randomUUID()), 100)).isEqualTo(100);

		time.advance(Duration.ofMinutes(1));

		assertThat(accepted(() -> refresh(session), 100)).isEqualTo(1);
		assertThat(accepted(() -> request(session), 100)).isEqualTo(60);
	}

	@Test
	void theWaitThatItAnnouncesIsEnoughAndNecessary() {
		accepted(() -> count(PublicRoute.LOGIN_START, 1), 10);
		TooManyAttemptsException rejection = catchThrowableOfType(TooManyAttemptsException.class,
				() -> count(PublicRoute.LOGIN_START, 1));
		assertThat(rejection.retryAfter()).isEqualTo(Duration.ofMinutes(1));

		time.advance(rejection.retryAfter().minusNanos(1));
		assertThat(accepted(() -> count(PublicRoute.LOGIN_START, 1), 1)).isZero();
		time.advance(Duration.ofNanos(1));
		assertThat(accepted(() -> count(PublicRoute.LOGIN_START, 1), 5)).isEqualTo(1);
	}

	@ParameterizedTest
	@CsvSource({ "1, 1", "1000000000, 1", "1000000001, 2", "60000000000, 60" })
	void theHeaderIsRoundedUp(long nanoseconds, String seconds) {
		assertThat(AttemptLimitsConfiguration.retryAfter(Duration.ofNanos(nanoseconds)))
			.isEqualTo(seconds);
	}

	/** Forgetting a counter before it recovers would give its attempts back. */
	@Test
	void aCounterIsNotForgottenBeforeItRecovers() {
		UUID session = UUID.randomUUID();
		accepted(() -> refresh(session), 10);

		time.advance(Duration.ofMinutes(10).minusSeconds(61));

		assertThat(accepted(() -> refresh(session), 100)).isEqualTo(8);
	}

	/** Every address leaves a counter, even over the global limit. */
	@Test
	void manyAddressesDoNotUseUpTheMemory() {
		int[] address = { 0 };
		accepted(() -> count(PublicRoute.REFRESH, ++address[0]), AttemptLimits.MAX_COUNTERS + 2_000);

		assertThat(limits.addresses(PublicRoute.REFRESH)).isPositive().isLessThanOrEqualTo(AttemptLimits.MAX_COUNTERS);
		assertThat(accepted(() -> count(PublicRoute.REFRESH, ++address[0]), 10)).isZero();
	}

	@Test
	void simultaneousAttemptsDoNotPassTheLimit() throws Exception {
		UUID session = UUID.randomUUID();
		try (var threads = Executors.newFixedThreadPool(8)) {
			List<Future<Integer>> results = threads
				.invokeAll(Collections.nCopies(8, (Callable<Integer>) () -> accepted(() -> request(session), 50)));
			int total = 0;
			for (Future<Integer> result : results) {
				total += result.get();
			}
			assertThat(total).isEqualTo(60);
		}
	}

	private void count(PublicRoute route, int address) {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("198.51." + address / 256 + "." + address % 256);
		limits.count(route, request);
	}

	private void refresh(UUID session) {
		limits.count(session);
	}

	private void request(UUID session) {
		limits.countRequest(session);
	}

	private static int accepted(Runnable attempt, int times) {
		int accepted = 0;
		for (int i = 0; i < times; i++) {
			try {
				attempt.run();
				accepted++;
			}
			catch (TooManyAttemptsException ex) {
				// Counted by its absence.
			}
		}
		return accepted;
	}

}
