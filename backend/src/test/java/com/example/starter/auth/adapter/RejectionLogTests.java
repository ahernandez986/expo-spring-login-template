package com.example.starter.auth.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import com.example.starter.auth.adapter.RejectionLog.Rejection;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** LimitTests covers which answers count. */
@ExtendWith(OutputCaptureExtension.class)
class RejectionLogTests {

	private final AtomicLong time = new AtomicLong();

	private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

	private final RejectionLog log = new RejectionLog(time::get, metrics);

	@Test
	void anAttackWritesOneLinePerMinuteWithoutLosingTheCount(CapturedOutput output) {
		count(Rejection.REFRESH, 500);
		assertThat(output.getAll().lines()).singleElement().asString().endsWith("Rejected REFRESH: 1 since the last line");

		time.addAndGet(Duration.ofMinutes(1).toNanos() - 1);
		count(Rejection.REFRESH, 1);
		assertThat(output.getAll().lines()).hasSize(1);

		time.incrementAndGet();
		count(Rejection.REFRESH, 1);
		assertThat(output.getAll().lines()).hasSize(2)
			.last()
			.asString()
			.endsWith("Rejected REFRESH: 501 since the last line");
		assertThat(metrics.get("auth.rejections").tag("kind", "REFRESH").counter().count()).isEqualTo(502);
	}

	@Test
	void oneKindDoesNotHideAnother(CapturedOutput output) {
		count(Rejection.UNAUTHENTICATED, 2);
		count(Rejection.LOGIN, 1);

		assertThat(output.getAll().lines()).hasSize(2);
	}

	@Test
	void whatStillWaitsIsWrittenWhenTheApplicationStops(CapturedOutput output) {
		count(Rejection.FORBIDDEN, 3);
		log.stop();
		log.stop();

		assertThat(output.getAll().lines()).hasSize(2).last().asString().endsWith("Rejected FORBIDDEN: 2 since the last line");
	}

	private void count(Rejection rejection, int times) {
		for (int i = 0; i < times; i++) {
			log.count(rejection);
		}
	}

}
