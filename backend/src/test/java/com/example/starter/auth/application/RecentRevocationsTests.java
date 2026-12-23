package com.example.starter.auth.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.example.starter.auth.adapter.FakeGoogle;
import org.junit.jupiter.api.Test;

class RecentRevocationsTests {

	private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");

	private final FakeGoogle.MovableClock clock = new FakeGoogle.MovableClock();

	private final RecentRevocations revocations = new RecentRevocations(clock);

	@Test
	void anEntryLastsSixteenMinutes() {
		UUID id = UUID.randomUUID();
		clock.stopAt(NOW);
		revocations.add(id);

		assertThat(revocations.include(id)).isTrue();
		assertThat(revocations.include(UUID.randomUUID())).isFalse();
		clock.stopAt(NOW.plus(Duration.ofMinutes(16)).minusMillis(1));
		assertThat(revocations.include(id)).isTrue();
		clock.stopAt(NOW.plus(Duration.ofMinutes(16)));
		assertThat(revocations.include(id)).isFalse();
	}

	@Test
	void onlyExpiredEntriesLeaveTheMemory() {
		clock.stopAt(NOW);
		revocations.add(UUID.randomUUID());
		clock.stopAt(NOW.plus(Duration.ofMinutes(8)));
		UUID current = UUID.randomUUID();
		revocations.add(current);
		assertThat(revocations.size()).isEqualTo(2);

		clock.stopAt(NOW.plus(Duration.ofMinutes(16)));
		revocations.add(UUID.randomUUID());

		assertThat(revocations.size()).isEqualTo(2);
		assertThat(revocations.include(current)).isTrue();
	}

}
