package com.example.starter.auth.adapter;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

import com.github.benmanes.caffeine.cache.Ticker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Leaves a trace of every rejected attempt: what was rejected and how many times, never who or with
 * what. Each kind writes at most one line per minute, so an attack does not fill the log.
 */
@Component
class RejectionLog {

	private static final Logger LOG = LoggerFactory.getLogger(RejectionLog.class);

	static final Duration PAUSE = Duration.ofMinutes(1);

	enum Rejection {

		LOGIN, REFRESH, REAUTHENTICATION, UNAUTHENTICATED, FORBIDDEN, TOO_MANY_ATTEMPTS,

		/** Google confirmed who it is, but the email is not in the list. */
		UNAUTHORIZED_ACCOUNT,

		/** Someone with an open session tried to reauthenticate as another person. */
		OTHER_ACCOUNT,

		/** Google answered with an error or with an identity that is not valid. Also a wrong secret. */
		GOOGLE_FAILURE

	}

	/** The one of the attempt limits, which only moves forward. */
	private final Ticker ticker;

	private final Map<Rejection, Attempts> attempts = new EnumMap<>(Rejection.class);

	RejectionLog(Ticker ticker, MeterRegistry metrics) {
		this.ticker = ticker;
		for (Rejection rejection : Rejection.values()) {
			attempts.put(rejection,
					new Attempts(rejection,
							Counter.builder("auth.rejections")
								.description("Requests rejected because of who sent them or how often")
								.tag("kind", rejection.name())
								.register(metrics)));
		}
	}

	void count(Rejection rejection) {
		attempts.get(rejection).add(ticker.read());
	}

	/** Render stops the application when nobody uses it, so what still waits is written then. */
	@PreDestroy
	void stop() {
		attempts.values().forEach(Attempts::write);
	}

	private static class Attempts {

		private final Rejection rejection;

		private final Counter counter;

		/** Since the last line. */
		private int waiting;

		/** Null before the first one. */
		private Long lastLine;

		Attempts(Rejection rejection, Counter counter) {
			this.rejection = rejection;
			this.counter = counter;
		}

		synchronized void add(long now) {
			counter.increment();
			waiting++;
			if (lastLine == null || now - lastLine >= PAUSE.toNanos()) {
				write();
				lastLine = now;
			}
		}

		synchronized void write() {
			if (waiting > 0) {
				LOG.warn("Rejected {}: {} since the last line", rejection, waiting);
				waiting = 0;
			}
		}

	}

}
