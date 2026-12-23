package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.util.Throwables.getStackTrace;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.example.outboxprobe.OutboxProbe;
import com.example.outboxprobe.ProbeEvent;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Starts and stops the whole application against one database to prove that events survive. */
class OutboxTests {

	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(PostgresImage.NAME);

	private static JdbcTemplate jdbc;

	@BeforeAll
	static void startDatabase() {
		POSTGRES.start();
		jdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
				POSTGRES.getPassword()));
	}

	@AfterAll
	static void stopDatabase() {
		POSTGRES.stop();
	}

	@BeforeEach
	void cleanDatabase() {
		jdbc.execute("DROP SCHEMA public CASCADE");
		jdbc.execute("CREATE SCHEMA public");
	}

	@Test
	void unfinishedEventsSurviveARestartAndTakeEffectOnce() {
		List<UUID> ids = Stream.generate(UUID::randomUUID).limit(3).toList();

		try (ConfigurableApplicationContext failing = start(true)) {
			ids.forEach(id -> publisher(failing).publish(new ProbeEvent(id)));
			await().atMost(Duration.ofSeconds(20)).until(() -> count("event_publication WHERE status = 'FAILED'") == 3);
		}
		assertThat(count("probe_effect")).as("a failed listener leaves no partial effect").isZero();

		// A crash can also leave events that never started or never finished.
		setStatus(ids.get(0), "PUBLISHED");
		setStatus(ids.get(1), "PROCESSING");

		try (ConfigurableApplicationContext failingAgain = start(true)) {
			await().atMost(Duration.ofSeconds(20)).until(() -> count("event_publication WHERE status = 'FAILED'") == 3);
		}
		assertThat(count("probe_effect")).isZero();
		setStatus(ids.get(2), "RESUBMITTED");

		try (ConfigurableApplicationContext healthy = start(false)) {
			awaitNoPendingEvents();
		}
		assertThat(effects()).containsExactlyInAnyOrderElementsOf(ids);

		try (ConfigurableApplicationContext again = start(false)) {
			assertThat(count("event_publication")).isZero();
		}
		assertThat(effects()).containsExactlyInAnyOrderElementsOf(ids);
	}

	@Test
	void deliversOnlyCommittedEventsWithoutDuplicateEffectsOrPolling() {
		UUID id = UUID.randomUUID();

		try (ConfigurableApplicationContext failing = start(true)) {
			assertThatIllegalStateException()
				.isThrownBy(() -> publisher(failing).publishAndRollBack(new ProbeEvent(UUID.randomUUID())));
			assertThat(count("event_publication")).isZero();

			publisher(failing).publish(new ProbeEvent(id));
			assertThat(jdbc.queryForList("SELECT serialized_event FROM event_publication", String.class))
				.containsExactly("{\"id\":\"" + id + "\"}");
		}

		try (ConfigurableApplicationContext healthy = start(false)) {
			awaitNoPendingEvents();
			publisher(healthy).publish(new ProbeEvent(id));
			await().atMost(Duration.ofSeconds(20)).until(() -> count("probe_delivery") == 2);
			awaitNoPendingEvents();
			assertThat(effects()).containsExactly(id);

			assertThat(healthy.getBeansOfType(ScheduledTaskHolder.class).values())
				.allSatisfy(holder -> assertThat(holder.getScheduledTasks()).isEmpty());
			HikariDataSource pool = healthy.getBean(HikariDataSource.class);
			assertThat(pool.getMinimumIdle()).isZero();
			assertThat(pool.getKeepaliveTime()).isZero();
		}
	}

	@Test
	void databaseErrorsDoNotRevealRowValues() {
		try (ConfigurableApplicationContext context = start(false)) {
			jdbc.execute("CREATE TABLE probe_text (value TEXT CHECK (value = ''))");
			JdbcTemplate application = context.getBean(JdbcTemplate.class);

			assertThatThrownBy(() -> application.update("INSERT INTO probe_text VALUES (?)", "invented text"))
				.isInstanceOf(DataIntegrityViolationException.class)
				.satisfies(error -> assertThat(getStackTrace(error)).contains("probe_text").doesNotContain("invented text"));
		}
	}

	private static ConfigurableApplicationContext start(boolean fail) {
		jdbc.execute("CREATE TABLE IF NOT EXISTS probe_delivery (id INT GENERATED ALWAYS AS IDENTITY)");
		jdbc.execute("CREATE TABLE IF NOT EXISTS probe_processed (event_id UUID PRIMARY KEY)");
		jdbc.execute("CREATE TABLE IF NOT EXISTS probe_effect (event_id UUID)");
		return new SpringApplicationBuilder(StarterApplication.class, OutboxProbe.class)
			.web(WebApplicationType.NONE)
			.run("--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
					"--spring.datasource.username=" + POSTGRES.getUsername(),
					"--spring.datasource.password=" + POSTGRES.getPassword(),
					// The probe tables exist before the first migration.
					"--spring.flyway.baseline-on-migrate=true", "--spring.flyway.baseline-version=0",
					"--probe.fail=" + fail);
	}

	private static OutboxProbe.Publisher publisher(ConfigurableApplicationContext context) {
		return context.getBean(OutboxProbe.Publisher.class);
	}

	private static void awaitNoPendingEvents() {
		await().atMost(Duration.ofSeconds(20)).until(() -> count("event_publication") == 0);
	}

	private static void setStatus(UUID id, String status) {
		assertThat(jdbc.update("UPDATE event_publication SET status = ? WHERE serialized_event LIKE ?", status,
				"%" + id + "%"))
			.isEqualTo(1);
	}

	private static List<UUID> effects() {
		return jdbc.queryForList("SELECT event_id FROM probe_effect", UUID.class);
	}

	private static int count(String from) {
		return jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
	}

}
