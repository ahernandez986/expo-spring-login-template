package com.example.outboxprobe;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.transaction.annotation.Transactional;

/** Publishes probe events and consumes them idempotently, optionally failing after its writes. */
@Configuration(proxyBeanMethods = false)
public class OutboxProbe {

	@Bean
	Publisher publisher(ApplicationEventPublisher events) {
		return new Publisher(events);
	}

	@Bean
	Consumer consumer(JdbcTemplate jdbc, @Value("${probe.fail}") boolean fail) {
		return new Consumer(jdbc, fail);
	}

	public static class Publisher {

		private final ApplicationEventPublisher events;

		Publisher(ApplicationEventPublisher events) {
			this.events = events;
		}

		@Transactional
		public void publish(ProbeEvent event) {
			events.publishEvent(event);
		}

		@Transactional
		public void publishAndRollBack(ProbeEvent event) {
			events.publishEvent(event);
			throw new IllegalStateException("Intentional rollback");
		}

	}

	static class Consumer {

		private final JdbcTemplate jdbc;

		private final boolean fail;

		Consumer(JdbcTemplate jdbc, boolean fail) {
			this.jdbc = jdbc;
			this.fail = fail;
		}

		@ApplicationModuleListener
		void on(ProbeEvent event) {
			jdbc.update("INSERT INTO probe_delivery DEFAULT VALUES");
			int first = jdbc.update("INSERT INTO probe_processed (event_id) VALUES (?) ON CONFLICT DO NOTHING",
					event.id());
			if (first == 1) {
				jdbc.update("INSERT INTO probe_effect (event_id) VALUES (?)", event.id());
			}
			if (fail) {
				throw new IllegalStateException("Intentional failure");
			}
		}

	}

}
