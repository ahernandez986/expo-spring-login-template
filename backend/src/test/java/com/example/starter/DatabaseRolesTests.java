package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.output.MigrateResult;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Production setup, as on Neon: a database owned by a migration role that is not a superuser, closed to
 * PUBLIC, and an application role limited to data.
 */
@SpringBootTest
class DatabaseRolesTests {

	private static final String APP_ROLE = "starter_runtime";

	private static final String APP_PASSWORD = "invented-test-password";

	private static final String MIGRATION_ROLE = "starter_migrator";

	private static final String MIGRATION_PASSWORD = "invented-migration-password";

	private static final String DATABASE = "starter_roles";

	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(PostgresImage.NAME);

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) throws SQLException {
		POSTGRES.start();
		try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
				POSTGRES.getPassword()); var statement = connection.createStatement()) {
			statement.execute("CREATE ROLE " + MIGRATION_ROLE + " LOGIN PASSWORD '" + MIGRATION_PASSWORD + "'");
			statement.execute("CREATE ROLE " + APP_ROLE + " LOGIN PASSWORD '" + APP_PASSWORD + "'");
			statement.execute("CREATE DATABASE " + DATABASE + " OWNER " + MIGRATION_ROLE);
			// Neon does not let every role connect to the databases it creates.
			statement.execute("REVOKE CONNECT ON DATABASE " + DATABASE + " FROM PUBLIC");
		}
		registry.add("spring.datasource.url", DatabaseRolesTests::url);
		registry.add("spring.datasource.username", () -> APP_ROLE);
		registry.add("DB_USERNAME", () -> APP_ROLE);
		registry.add("spring.datasource.password", () -> APP_PASSWORD);
		registry.add("spring.flyway.user", () -> MIGRATION_ROLE);
		registry.add("spring.flyway.password", () -> MIGRATION_PASSWORD);
	}

	private static String url() {
		return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + DATABASE;
	}

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void applicationConnectsWithTheLimitedRole() {
		assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo(APP_ROLE);
		assertThat(jdbc.queryForObject("SELECT tableowner FROM pg_tables WHERE tablename = 'event_publication'",
				String.class))
			.isEqualTo(MIGRATION_ROLE);
		assertThat(jdbc.queryForObject("SELECT rolsuper FROM pg_roles WHERE rolname = ?", Boolean.class,
				MIGRATION_ROLE))
			.isFalse();
	}

	@Test
	void applicationRoleCanUseTheData() {
		// The owner grants them, so pg_tables is read instead of what this role may already see.
		List<String> tables = jdbc.queryForList(
				"SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history'",
				String.class);
		assertThat(tables).contains("event_publication", "users", "user_identities", "sessions", "refresh_tokens",
				"login_codes", "reauthentication_requests", "reauthentication_permissions", "security_events");
		// has_table_privilege is true if any listed privilege is held, so each one is checked alone.
		for (String table : tables) {
			for (String privilege : new String[] { "SELECT", "INSERT", "UPDATE", "DELETE" }) {
				assertThat(jdbc.queryForObject("SELECT has_table_privilege(?, ?)", Boolean.class, table, privilege))
					.as(privilege + " on " + table)
					.isTrue();
			}
		}
		assertThat(jdbc.queryForObject("SELECT count(*) FROM event_publication", Integer.class)).isZero();
	}

	/** PostgreSQL already forbids these to a role that does not own the tables; kept to state the intent. */
	@Test
	void applicationRoleCannotChangeTheSchema() {
		assertThatThrownBy(() -> jdbc.execute("CREATE TABLE intruder (id int)")).isInstanceOf(DataAccessException.class)
			.hasMessageContaining("permission denied");
		assertThatThrownBy(() -> jdbc.execute("DROP TABLE event_publication")).isInstanceOf(DataAccessException.class)
			.hasMessageContaining("must be owner");
		assertThatThrownBy(() -> jdbc.execute("TRUNCATE event_publication")).isInstanceOf(DataAccessException.class)
			.hasMessageContaining("permission denied");
	}

	@Test
	void applicationRoleCannotReadOrRewriteTheMigrationHistory() {
		assertThatThrownBy(() -> jdbc.queryForList("SELECT * FROM flyway_schema_history"))
			.isInstanceOf(DataAccessException.class)
			.hasMessageContaining("permission denied");
	}

	@Test
	void grantsCanRunAgainOnTheNextStart() {
		assertThat(migrate(APP_ROLE).success).isTrue();
		assertThat(jdbc.queryForObject("SELECT has_table_privilege('event_publication', 'DELETE')", Boolean.class))
			.isTrue();
	}

	@Test
	void startupFailsWhenTheApplicationRoleDoesNotExist() {
		assertThatThrownBy(() -> migrate("missing_role")).isInstanceOf(FlywayException.class)
			.hasMessageContaining("The application role missing_role does not exist");
	}

	@Test
	void startupFailsWhenTheApplicationRoleIsNotAPlainIdentifier() {
		assertThatThrownBy(() -> migrate("bad'; DROP TABLE event_publication; --"))
			.isInstanceOf(FlywayException.class)
			.hasMessageContaining("not a plain PostgreSQL identifier");
		assertThat(jdbc.queryForObject("SELECT to_regclass('event_publication') IS NOT NULL", Boolean.class))
			.isTrue();
	}

	/** Runs Flyway again as the owner, like the next start of the application with another role. */
	private static MigrateResult migrate(String appRole) {
		return Flyway.configure()
			.dataSource(url(), MIGRATION_ROLE, MIGRATION_PASSWORD)
			.placeholders(Map.of("app_role", appRole))
			.load()
			.migrate();
	}

}
