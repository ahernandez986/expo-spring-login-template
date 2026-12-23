package com.example.starter.auth.adapter;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

import com.example.starter.auth.adapter.AttemptLimitSettings.RouteLimit;
import com.example.starter.auth.adapter.AttemptLimitSettings.SessionLimit;
import com.example.starter.auth.application.RefreshLimit;
import com.example.starter.auth.application.TooManyAttemptsException;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Counts attempts in memory, so an attack does not reach the database
 * (docs/adr/0007-limites-en-memoria.md). It is empty after a restart. Each limit allows its attempts
 * at once and recovers them little by little during its period, except where a route says otherwise.
 */
class AttemptLimits implements RefreshLimit {

	/** Counters of each kind. With more, an attack could use up the memory. */
	static final int MAX_COUNTERS = 10_000;

	private final ClientAddress clientAddress;

	private final TimeMeter time;

	private final Map<PublicRoute, Counters<ByteBuffer>> byAddress = new EnumMap<>(PublicRoute.class);

	private final Map<PublicRoute, Bucket> global = new EnumMap<>(PublicRoute.class);

	private final Counters<UUID> refreshes;

	private final Counters<UUID> requests;

	private final Counters<UUID> reauthentications;

	/** The time only moves forward, unlike the clock of the system. */
	AttemptLimits(AttemptLimitSettings settings, ClientAddress clientAddress, Ticker ticker) {
		this.clientAddress = clientAddress;
		this.time = new TimeMeter() {

			@Override
			public long currentTimeNanos() {
				return ticker.read();
			}

			@Override
			public boolean isWallClockBased() {
				return false;
			}

		};
		for (PublicRoute route : PublicRoute.values()) {
			RouteLimit limit = settings.routes().get(route);
			byAddress.put(route,
					new Counters<>(limit.perAddress(), limit.period(), route.addressRecoversTogether(), ticker));
			global.put(route, bucket(limit.global(), limit.period(), false));
		}
		this.refreshes = counters(settings.sessions().refresh(), ticker);
		this.reauthentications = counters(settings.sessions().reauthentication(), ticker);
		this.requests = counters(settings.sessions().requests(), ticker);
	}

	private Counters<UUID> counters(SessionLimit limit, Ticker ticker) {
		return new Counters<>(limit.attempts(), limit.period(), false, ticker);
	}

	/** After checking the format and before using the database. */
	void count(PublicRoute route, HttpServletRequest request) {
		// First the address: if it spent the global limit too, a single one could leave everyone out.
		byAddress.get(route).count(clientAddress.of(request));
		consume(global.get(route));
	}

	@Override
	public void count(UUID sessionId) {
		refreshes.count(sessionId);
	}

	/**
	 * Any request with an access token. By session and not by user: whoever steals a token could
	 * otherwise spend the limit and keep the owner from closing that session.
	 */
	void countRequest(UUID sessionId) {
		requests.count(sessionId);
	}

	/** Besides the previous one. */
	void countReauthentication(UUID sessionId) {
		reauthentications.count(sessionId);
	}

	/** Addresses remembered for a route. */
	long addresses(PublicRoute route) {
		return byAddress.get(route).size();
	}

	private Bucket bucket(int attempts, Duration period, boolean together) {
		return Bucket.builder()
			.addLimit(limit -> together ? limit.capacity(attempts).refillIntervally(attempts, period)
					: limit.capacity(attempts).refillGreedy(attempts, period))
			.withCustomTimePrecision(time)
			.build();
	}

	private static void consume(Bucket bucket) {
		ConsumptionProbe attempt = bucket.tryConsumeAndReturnRemaining(1);
		if (!attempt.isConsumed()) {
			throw new TooManyAttemptsException(Duration.ofNanos(attempt.getNanosToWaitForRefill()));
		}
	}

	private class Counters<K> {

		private final Cache<K, Bucket> buckets;

		private final int attempts;

		private final Duration period;

		private final boolean together;

		Counters(int attempts, Duration period, boolean together, Ticker ticker) {
			this.attempts = attempts;
			this.period = period;
			this.together = together;
			// After a whole period without attempts, a counter is full again and can be forgotten.
			this.buckets = Caffeine.newBuilder()
				.maximumSize(MAX_COUNTERS)
				.expireAfterAccess(period)
				.ticker(ticker)
				.executor(Runnable::run)
				.build();
		}

		void count(K key) {
			consume(buckets.get(key, absent -> bucket(attempts, period, together)));
		}

		long size() {
			buckets.cleanUp();
			return buckets.estimatedSize();
		}

	}

}
