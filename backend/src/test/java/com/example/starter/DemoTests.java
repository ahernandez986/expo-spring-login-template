package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.example.starter.LoginFlow.Phone;
import com.example.starter.auth.adapter.FakeGoogle;
import com.example.starter.auth.application.PurgeExpiredData;
import com.example.starter.auth.application.SecurityEvents;
import com.nimbusds.jose.util.JSONObjectUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The demo over HTTP, with a real database. LimitTests covers its attempts, PurgeTests its deletion
 * and IsolationTests what it cannot reach.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ BackendIntegrationTests.Database.class, FakeGoogle.Setup.class })
@ExtendWith(OutputCaptureExtension.class)
class DemoTests {

	/** With a fraction, because tokens hold whole seconds. */
	private static final Instant NOW = Instant.parse("2030-01-15T12:00:00.750Z");

	private static final Instant END = Instant.parse("2030-01-16T12:00:00Z");

	private static final String SESSIONS = "/api/v1/sessions";

	private static final String EVENTS = "/api/v1/security-events";

	private static final String ME = "/api/v1/me";

	@MockitoSpyBean
	SecurityEvents events;

	/** It would delete the ended demos while these tests look at them. */
	@MockitoBean
	PurgeExpiredData purge;

	@LocalServerPort
	int port;

	@Autowired
	FakeGoogle google;

	@Autowired
	FakeGoogle.MovableClock clock;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	PostgreSQLContainer postgres;

	@BeforeEach
	void emptyTables() {
		jdbc.execute("TRUNCATE users, security_events CASCADE");
		clock.stopAt(NOW);
	}

	@AfterEach
	void resetClock() {
		clock.resume();
	}

	@Test
	void anyoneGetsATemporaryUserWithoutPersonalData() throws Exception {
		HttpResponse<String> response = app().startDemo("iPhone 15");

		assertThat(response.statusCode()).isEqualTo(200);
		ContractTests.assertResponseMatches(LoginFlow.DEMO, response);
		assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
		assertThat(response.headers().map()).doesNotContainKey("set-cookie");
		Phone demo = Phone.of(response);
		assertThat(demo.claims().getClaims()).containsEntry("demo", true).doesNotContainKey("pv");
		assertThat(jdbc.queryForMap("SELECT * FROM users")).containsEntry("id", demo.user())
			.containsEntry("is_demo", true)
			.containsEntry("name", null)
			.containsEntry("privacy_notice_version", null);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM user_identities", Integer.class)).isZero();
		assertThat(JSONObjectUtils.parse(call("GET", ME, demo).body()))
			.isEqualTo(Map.of("demo", true, "demoEndsAt", END.toString()));
		assertThat(call("GET", EVENTS, demo).body()).contains("SIGNED_IN", "iPhone 15");
	}

	@ParameterizedTest
	@ValueSource(strings = { "{}", "{\"deviceName\":null}", "{\"deviceName\":\"\"}", "{\"deviceName\":\" x\"}", "{" })
	void anInvalidRequestCreatesNothing(String body) throws Exception {
		HttpResponse<String> response = app().post(LoginFlow.DEMO, body, null);

		assertThat(response.statusCode()).isEqualTo(400);
		ContractTests.assertResponseMatches(LoginFlow.DEMO, response);
		assertThat(users()).isZero();
	}

	@Test
	void ifTheTransactionFailsNothingIsCreated() throws Exception {
		doThrow(new IllegalStateException("invented private text")).when(events)
			.write(any(), any(), any(), any(), any());

		assertThat(app().startDemo("iPhone 15").statusCode()).isEqualTo(500);

		assertThat(users()).isZero();
	}

	// The end.

	@Test
	void theDemoEndsExactlyAfterADayAndRefreshingDoesNotExtendIt() throws Exception {
		Phone demo = start();
		clock.stopAt(END.minus(Duration.ofHours(1)));
		demo = renew(demo);
		assertThat(demo.claims().getExpirationTime())
			.isEqualTo(Date.from(END.minus(Duration.ofHours(1)).plus(Duration.ofMinutes(15))));

		clock.stopAt(END.minus(Duration.ofMinutes(5)));
		HttpResponse<String> last = refresh(demo);
		ContractTests.assertResponseMatches(LoginFlow.REFRESH, last);
		assertThat(JSONObjectUtils.parse(last.body())).containsEntry("expiresIn", 300L);
		demo = Phone.of(last);
		assertThat(demo.claims().getExpirationTime()).isEqualTo(Date.from(END));
		assertThat(jdbc.queryForObject("SELECT expires_at = ? FROM sessions", Boolean.class,
				END.atOffset(ZoneOffset.UTC)))
			.isTrue();

		clock.stopAt(END.minusMillis(1));
		demo = renew(demo);
		assertThat(call("GET", ME, demo).statusCode()).isEqualTo(200);

		clock.stopAt(END);
		for (String path : List.of(ME, SESSIONS, EVENTS)) {
			assertThat(call("GET", path, demo).statusCode()).as(path).isEqualTo(401);
		}
		assertThat(refresh(demo).statusCode()).isEqualTo(401);
		assertThat(users()).as("the row is still there").isEqualTo(1);
	}

	@Test
	void aReusedTokenClosesTheDemo() throws Exception {
		Phone stolen = start();
		Phone renewed = renew(stolen);

		assertThat(refresh(stolen).statusCode()).isEqualTo(401);

		assertThat(refresh(renewed).statusCode()).isEqualTo(401);
		assertThat(call("GET", ME, renewed).statusCode()).isEqualTo(401);
	}

	/** Only the mark of the demo avoids the list of authorized emails. */
	@Test
	void aUserWithoutAnEmailIsNotADemo() throws Exception {
		Phone person = signIn();
		jdbc.update("DELETE FROM user_identities");

		assertThat(refresh(person).statusCode()).isEqualTo(401);
	}

	// The fifty places.

	@Test
	void simultaneousStartsDoNotPassTheMaximum() throws Exception {
		insertDemos(48, END);
		insertDemos(1, NOW.plusSeconds(90));
		insertDemos(3, NOW);
		signIn();

		List<HttpResponse<String>> responses = together(Collections.nCopies(4, () -> app().startDemo("iPhone 15")));

		assertThat(responses).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(200, 503, 503, 503);
		for (HttpResponse<String> response : responses) {
			if (response.statusCode() == 503) {
				ContractTests.assertResponseMatches(LoginFlow.DEMO, response);
				assertThat(response.headers().allValues("Retry-After")).containsExactly("90");
			}
		}
		assertThat(users()).isEqualTo(49 + 3 + 1 + 1);

		// The wait that it announced is enough.
		clock.stopAt(NOW.plusSeconds(90));
		assertThat(app().startDemo("iPhone 15").statusCode()).isEqualTo(200);
	}

	/** Otherwise leaving and coming back would avoid the maximum. */
	@Test
	void aDemoThatSignedOutKeepsItsPlace() throws Exception {
		insertDemos(49, END);
		assertThat(call("POST", "/api/v1/auth/logout", start()).statusCode()).isEqualTo(204);

		assertThat(app().startDemo("iPhone 15").statusCode()).isEqualTo(503);
	}

	@Test
	void noTokenReachesTheLogs(CapturedOutput output) throws Exception {
		Phone demo = start();
		Phone renewed = renew(demo);

		assertThat(output.getAll()).doesNotContain(demo.accessToken(), demo.refreshToken(), renewed.accessToken(),
				renewed.refreshToken());
	}

	private LoginFlow app() {
		return new LoginFlow(port, google);
	}

	private Phone start() throws Exception {
		return Phone.of(app().startDemo("iPhone 15"));
	}

	private Phone signIn() throws Exception {
		return app().signIn(LoginFlow.person("100000000000000000001", FakeGoogle.EMAIL), "iPhone 15");
	}

	private HttpResponse<String> refresh(Phone phone) throws Exception {
		return app().post(LoginFlow.REFRESH, LoginFlow.refreshBody(phone.refreshToken()), null);
	}

	private Phone renew(Phone phone) throws Exception {
		return Phone.of(refresh(phone));
	}

	private HttpResponse<String> call(String method, String path, Phone phone) throws Exception {
		return app().call(method, path, "", phone.accessToken());
	}

	private int users() {
		return jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
	}

	private void insertDemos(int count, Instant endsAt) {
		for (int i = 0; i < count; i++) {
			jdbc.update("INSERT INTO users (id, is_demo, expires_at, created_at) VALUES (?, TRUE, ?, ?)",
					UUID.randomUUID(), endsAt.atOffset(ZoneOffset.UTC), NOW.atOffset(ZoneOffset.UTC));
		}
	}

	/** Holds the lock of the starts until every one waits for it, so that they really coincide. */
	private <T> List<T> together(List<Callable<T>> actions) throws Exception {
		try (Connection holder = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword()); var threads = Executors.newFixedThreadPool(actions.size())) {
			holder.setAutoCommit(false);
			List<Future<T>> futures;
			try (Statement statement = holder.createStatement()) {
				statement.execute("SELECT pg_advisory_xact_lock(7213050024)");
				futures = actions.stream().map(threads::submit).toList();
				Instant limit = Instant.now().plusSeconds(20);
				int waiting = 0;
				while (waiting < actions.size()) {
					assertThat(Instant.now()).as("every start waits").isBefore(limit);
					Thread.sleep(10);
					try (ResultSet row = statement.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted")) {
						row.next();
						waiting = row.getInt(1);
					}
				}
			}
			finally {
				holder.rollback();
			}
			List<T> results = new ArrayList<>();
			for (Future<T> future : futures) {
				results.add(future.get());
			}
			return results;
		}
	}

}
