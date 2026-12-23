package com.example.starter.auth.adapter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import com.example.starter.auth.application.ExpiredRows;
import com.example.starter.auth.application.PurgeExpiredData;
import com.example.starter.auth.application.PurgeTrigger;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Runs the purge in one thread of its own, only when something else has already woken up the
 * database. Nothing is scheduled (docs/adr/0009-purga-sin-sondeo.md).
 */
@Component
class BackgroundPurge implements PurgeTrigger {

	private static final Duration PAUSE = Duration.ofHours(1);

	private final PurgeExpiredData purge;

	private final Clock clock;

	private final AtomicReference<Instant> lastStart = new AtomicReference<>();

	private final AtomicBoolean eventsWaiting = new AtomicBoolean();

	/** One thread, which ends when it has nothing to do. After the shutdown it ignores new work. */
	final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
			Thread.ofPlatform().name("purge").daemon().factory(), new ThreadPoolExecutor.DiscardPolicy());

	BackgroundPurge(PurgeExpiredData purge, Clock clock) {
		this.purge = purge;
		this.clock = clock;
	}

	@EventListener(ApplicationReadyEvent.class)
	void applicationStarted() {
		purgeAllOncePerHour();
	}

	/** Only for requests with a valid access token, so that a stranger cannot start the purge. */
	void authenticatedRequest() {
		purgeAllOncePerHour();
	}

	@Override
	public void eventRecorded() {
		// One waiting purge is enough for many events.
		if (eventsWaiting.compareAndSet(false, true)) {
			worker.execute(() -> {
				eventsWaiting.set(false);
				purge.purge(ExpiredRows.SECURITY_EVENTS);
			});
		}
	}

	/** A purge that fails also waits an hour. */
	private void purgeAllOncePerHour() {
		Instant now = clock.instant();
		Instant last = lastStart.get();
		if ((last == null || !now.isBefore(last.plus(PAUSE))) && lastStart.compareAndSet(last, now)) {
			worker.execute(purge::purgeAll);
		}
	}

	/** Spring calls it before closing the database. */
	@PreDestroy
	void stop() throws InterruptedException {
		worker.shutdown();
		if (!worker.awaitTermination(5, TimeUnit.SECONDS)) {
			worker.shutdownNow();
		}
	}

}
