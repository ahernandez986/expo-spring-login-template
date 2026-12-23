package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import com.example.starter.LoginFlow.Phone;
import com.example.starter.auth.adapter.FakeGoogle;
import com.example.starter.auth.adapter.PurgeWorker;
import com.example.starter.auth.application.PurgeExpiredData;
import com.example.starter.auth.application.SecurityEvents;
import com.example.starter.auth.domain.SecurityEventType;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Refresh tokens and sessions over HTTP, with a real database. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ BackendIntegrationTests.Database.class, FakeGoogle.Setup.class })
@ExtendWith(OutputCaptureExtension.class)
class SessionTests {

	private static final Instant NOW = Instant.parse("2030-01-15T12:00:00Z");

	private static final Consumer<JWTClaimsSet.Builder> PERSON = LoginFlow
		.person("100000000000000000001", FakeGoogle.EMAIL);

	private static final String LOGOUT = "/api/v1/auth/logout";

	private static final String SESSIONS = "/api/v1/sessions";

	private static final String CLOSE_OTHERS = "/api/v1/sessions/revoke-others";

	@MockitoSpyBean
	SecurityEvents events;

	/** It would delete closed sessions and use the database while these tests look at both. */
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
	MeterRegistry metrics;

	@Autowired
	PostgreSQLContainer postgres;

	@BeforeEach
	void emptyTables() {
		jdbc.execute("TRUNCATE users, security_events CASCADE");
	}

	@AfterEach
	void resetClock() {
		clock.resume();
	}

	@Test
	void aRefreshReplacesTheTokenButDoesNotExtendTheSession() throws Exception {
		clock.stopAt(NOW);
		Phone phone = signIn();
		Instant later = NOW.plus(Duration.ofDays(3));
		clock.stopAt(later);

		HttpResponse<String> response = refresh(phone);

		assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
		Phone renewed = Phone.of(response);
		assertThat(renewed.refreshToken()).matches("app_rt_[A-Za-z0-9_-]{43}").isNotEqualTo(phone.refreshToken());
		assertThat(renewed.user()).isEqualTo(phone.user());
		assertThat(renewed.session()).isEqualTo(phone.session());
		assertThat(renewed.claims().getExpirationTime()).isEqualTo(later.plus(Duration.ofMinutes(15)));
		assertThat(works(renewed)).isTrue();
		assertThat(state(phone)).isEqualTo("ROTATED");
		assertThat(state(renewed)).isEqualTo("ACTIVE");
		assertThat(instant("SELECT started_at FROM sessions")).isEqualTo(NOW);
		assertThat(instant("SELECT last_used_at FROM sessions")).isEqualTo(later);
		assertThat(instant("SELECT expires_at FROM sessions")).isEqualTo(NOW.plus(Duration.ofDays(15)));
		assertThat(jdbc.queryForList("SELECT DISTINCT expires_at FROM refresh_tokens", OffsetDateTime.class))
			.singleElement()
			.satisfies(end -> assertThat(end.toInstant()).isEqualTo(NOW.plus(Duration.ofDays(15))));
		assertThat(eventTypes()).containsExactly("SIGNED_IN");
	}

	@Test
	void aSessionEndsFifteenDaysAfterTheLoginEvenIfItIsUsed() throws Exception {
		clock.stopAt(NOW.plusMillis(900));
		Phone phone = signIn();
		for (int day = 5; day < 15; day += 5) {
			clock.stopAt(NOW.plus(Duration.ofDays(day)));
			phone = Phone.of(refresh(phone));
		}
		Instant end = NOW.plus(Duration.ofDays(15));
		clock.stopAt(end.minusMillis(1));
		HttpResponse<String> last = refresh(phone);
		phone = Phone.of(last);
		assertThat(phone.claims().getExpirationTime()).isEqualTo(end);
		// The app renews by this value, so it must say the same as the token.
		assertThat(JSONObjectUtils.parse(last.body())).containsEntry("expiresIn", 1L);

		clock.stopAt(end);
		assertRejected(refresh(phone));

		// It is not a reuse, so the session only expired.
		assertThat(reason(phone)).isNull();
		assertThat(eventTypes()).containsExactly("SIGNED_IN");
	}

	@Test
	void onlyARefreshCountsAsAUse() throws Exception {
		clock.stopAt(NOW);
		Phone phone = signIn();
		clock.stopAt(NOW.plusSeconds(60));

		assertThat(call("GET", SESSIONS, phone).statusCode()).isEqualTo(200);
		assertThat(works(phone)).isTrue();

		assertThat(instant("SELECT last_used_at FROM sessions")).isEqualTo(NOW);
	}

	/** Also after the session ended, on day 15, while its rows exist. */
	@ParameterizedTest
	@ValueSource(ints = { 11, 14, 16 })
	void aReusedTokenClosesTheWholeSessionEvenIfItExpired(int day) throws Exception {
		clock.stopAt(NOW);
		Phone stolen = signIn();
		clock.stopAt(NOW.plus(Duration.ofDays(10)));
		Phone renewed = Phone.of(refresh(stolen));
		clock.stopAt(NOW.plus(Duration.ofDays(day)));

		assertRejected(refresh(stolen));

		assertThat(reason(stolen)).isEqualTo("REFRESH_REUSE");
		assertThat(state(renewed)).isEqualTo("REVOKED");
		assertRejected(refresh(renewed));
		assertRejected(refresh(stolen));
		assertThat(eventTypes()).containsExactly("SIGNED_IN", "REFRESH_REUSE_DETECTED");
	}

	@Test
	void aReuseRejectsTheAccessTokensAtOnceAndLeavesOtherSessions() throws Exception {
		Phone other = signIn();
		Phone stolen = signIn();
		Phone renewed = Phone.of(refresh(stolen));
		assertThat(works(renewed)).isTrue();

		assertRejected(refresh(stolen));

		assertThat(works(renewed)).isFalse();
		assertThat(works(stolen)).isFalse();
		assertThat(works(other)).isTrue();
		assertThat(refresh(other).statusCode()).isEqualTo(200);
	}

	@Test
	void simultaneousRefreshesNeverBothSucceed() throws Exception {
		Phone phone = signIn();

		List<HttpResponse<String>> responses = together(
				Collections.nCopies(4, () -> refresh(phone)));

		assertThat(responses).extracting(HttpResponse::statusCode).containsOnlyOnce(200).containsOnly(200, 401);
		assertThat(reason(phone)).isEqualTo("REFRESH_REUSE");
		for (HttpResponse<String> response : responses) {
			if (response.statusCode() == 200) {
				assertThat(works(Phone.of(response))).isFalse();
				assertRejected(refresh(Phone.of(response)));
			}
		}
		assertThat(eventTypes()).containsExactly("SIGNED_IN", "REFRESH_REUSE_DETECTED");
	}

	/** Repeated because either of the two can go first. */
	@RepeatedTest(5)
	void aRefreshDuringALogoutLeavesNothingThatWorks() throws Exception {
		Phone phone = signIn();

		List<HttpResponse<String>> responses = together(
				List.of(() -> refresh(phone), () -> call("POST", LOGOUT, phone)));

		assertThat(responses.get(0).statusCode()).isIn(200, 401);
		assertThat(responses.get(1).statusCode()).isEqualTo(204);
		if (responses.get(0).statusCode() == 200) {
			Phone renewed = Phone.of(responses.get(0));
			assertThat(works(renewed)).isFalse();
			assertRejected(refresh(renewed));
		}
		assertThat(reason(phone)).isEqualTo("SIGNED_OUT");
	}

	@Test
	void anUnknownTokenChangesNothing() throws Exception {
		signIn();

		assertRejected(refresh("app_rt_" + FakeGoogle.random()));

		assertThat(eventTypes()).containsExactly("SIGNED_IN");
	}

	@Test
	void aTokenWithAnotherFormatDoesNotReachTheDatabase() throws Exception {
		String random = FakeGoogle.random();
		long connections = connectionsTaken();
		for (String body : List.of("{}", "{\"refreshToken\":null}", LoginFlow.refreshBody(random),
				LoginFlow.refreshBody("app_rt_" + random + "x"), LoginFlow.refreshBody("app_rt_" + random.substring(1)),
				LoginFlow.refreshBody("app_other_" + random))) {
			HttpResponse<String> response = app().post(LoginFlow.REFRESH, body, null);

			assertThat(response.statusCode()).isEqualTo(400);
			ContractTests.assertResponseMatches(LoginFlow.REFRESH, response);
		}
		assertThat(connectionsTaken()).isEqualTo(connections);
	}

	/** The app refreshes when its access token expired, and may still send it. */
	@Test
	void anExpiredAccessTokenDoesNotPreventTheRefresh() throws Exception {
		clock.stopAt(NOW);
		Phone phone = signIn();
		clock.stopAt(NOW.plus(Duration.ofHours(1)));
		assertThat(works(phone)).isFalse();

		assertThat(app().post(LoginFlow.REFRESH, LoginFlow.refreshBody(phone.refreshToken()), phone.accessToken())
			.statusCode()).isEqualTo(200);
	}

	@Test
	void theNewTokenCarriesTheAcceptedNotice() throws Exception {
		Phone phone = signIn();
		assertThat(phone.claims().getClaims()).containsEntry("pv", LoginFlow.NOTICE);
		jdbc.update("UPDATE users SET privacy_notice_version = 'invented-2', privacy_notice_accepted_at = now()");

		assertThat(Phone.of(refresh(phone)).claims().getClaims()).containsEntry("pv", "invented-2");
	}

	@Test
	void logoutEndsOnlyTheCurrentSessionAtOnce() throws Exception {
		clock.stopAt(NOW);
		Phone phone = signIn();
		Phone other = signIn();

		assertThat(call("POST", LOGOUT, phone).statusCode()).isEqualTo(204);

		long connections = connectionsTaken();
		assertThat(works(phone)).isFalse();
		assertThat(works(other)).isTrue();
		// Inside the 30 seconds of tolerance.
		clock.stopAt(NOW.plusSeconds(15 * 60 + 29));
		assertThat(works(phone)).isFalse();
		assertThat(works(other)).isTrue();
		assertThat(connectionsTaken()).as("the list needs no query").isEqualTo(connections);
		assertRejected(refresh(phone));
		assertThat(refresh(other).statusCode()).isEqualTo(200);
		assertThat(reason(phone)).isEqualTo("SIGNED_OUT");
		assertThat(jdbc.queryForMap("SELECT user_id, session_id, device_name FROM security_events WHERE type = 'SIGNED_OUT'"))
			.containsExactlyInAnyOrderEntriesOf(
					Map.of("user_id", phone.user(), "session_id", phone.session(), "device_name", "iPhone 15"));
	}

	@Test
	void theListShowsOnlyOpenSessionsAndMarksTheCurrentOne() throws Exception {
		clock.stopAt(NOW.minus(Duration.ofDays(15)));
		signIn("Vencido");
		clock.stopAt(NOW.minusSeconds(120));
		Phone current = signIn("iPhone 15");
		clock.stopAt(NOW.minusSeconds(60));
		Phone newer = signIn("iPad");
		call("POST", LOGOUT, signIn("Cerrado"));
		signInOther("Ajeno");
		clock.stopAt(NOW);
		// The oldest session becomes the last used.
		current = Phone.of(refresh(current));

		HttpResponse<String> response = call("GET", SESSIONS, current);

		assertThat(response.statusCode()).isEqualTo(200);
		ContractTests.assertResponseMatches(SESSIONS, response);
		assertThat(JSONObjectUtils.parse(response.body())).isEqualTo(Map.of("sessions", List.of(
				Map.of("id", current.session().toString(), "deviceName", "iPhone 15", "startedAt",
						NOW.minusSeconds(120).toString(), "lastUsedAt", NOW.toString(), "current", true),
				Map.of("id", newer.session().toString(), "deviceName", "iPad", "startedAt",
						NOW.minusSeconds(60).toString(), "lastUsedAt", NOW.minusSeconds(60).toString(), "current",
						false))));
	}

	@Test
	void theUserClosesOneSession() throws Exception {
		Phone current = signIn("iPhone 15");
		Phone chosen = signIn("iPad");
		Phone other = signIn("iPhone 12");

		assertThat(call("DELETE", SESSIONS + "/" + chosen.session(), current).statusCode()).isEqualTo(204);

		assertThat(works(chosen)).isFalse();
		assertRejected(refresh(chosen));
		assertThat(works(current)).isTrue();
		assertThat(works(other)).isTrue();
		assertThat(reason(chosen)).isEqualTo("CLOSED_BY_USER");
		assertThat(jdbc.queryForMap("SELECT session_id, device_name FROM security_events WHERE type = 'SESSION_REVOKED'"))
			.containsExactlyInAnyOrderEntriesOf(Map.of("session_id", chosen.session(), "device_name", "iPad"));
		// Already closed.
		assertNotFound(call("DELETE", SESSIONS + "/" + chosen.session(), current));
	}

	@Test
	void theUserCanCloseTheCurrentSession() throws Exception {
		Phone current = signIn();

		assertThat(call("DELETE", SESSIONS + "/" + current.session(), current).statusCode()).isEqualTo(204);

		assertThat(works(current)).isFalse();
		assertThat(reason(current)).isEqualTo("CLOSED_BY_USER");
		assertThat(eventTypes()).containsExactly("SIGNED_IN", "SESSION_REVOKED");
	}

	@Test
	void theUserClosesTheOtherSessions() throws Exception {
		Phone current = signIn("iPhone 15");
		Phone tablet = signIn("iPad");
		Phone old = signIn("iPhone 12");
		Phone stranger = signInOther("Ajeno");

		assertThat(call("POST", CLOSE_OTHERS, current).statusCode()).isEqualTo(204);

		assertThat(works(current)).isTrue();
		assertThat(works(stranger)).isTrue();
		assertThat(refresh(stranger).statusCode()).isEqualTo(200);
		for (Phone closed : List.of(tablet, old)) {
			assertThat(works(closed)).isFalse();
			assertRejected(refresh(closed));
		}
		assertThat(jdbc.queryForList("SELECT device_name FROM security_events WHERE type = 'SESSION_REVOKED'",
				String.class))
			.containsExactlyInAnyOrder("iPad", "iPhone 12");
		// With nothing left to close, it also answers 204.
		assertThat(call("POST", CLOSE_OTHERS, current).statusCode()).isEqualTo(204);
	}

	@Test
	void aSessionOfAnotherUserDoesNotExist() throws Exception {
		Phone mine = signIn();
		Phone stranger = signInOther("Ajeno");

		HttpResponse<String> foreign = call("DELETE", SESSIONS + "/" + stranger.session(), mine);
		HttpResponse<String> unknown = call("DELETE", SESSIONS + "/" + UUID.randomUUID(), mine);

		assertNotFound(foreign);
		assertNotFound(unknown);
		assertThat(foreign.body().replaceAll("[0-9a-f-]{36}", "")).isEqualTo(unknown.body().replaceAll("[0-9a-f-]{36}", ""));
		assertThat(works(stranger)).isTrue();
		assertThat(refresh(stranger).statusCode()).isEqualTo(200);
		assertThat(eventTypes()).containsExactly("SIGNED_IN", "SIGNED_IN");
		assertThat(call("DELETE", SESSIONS + "/not-a-uuid", mine).statusCode()).isEqualTo(400);
	}

	@Test
	void twoSessionsCannotCloseEachOther() throws Exception {
		Phone one = signIn();
		Phone two = signIn();

		assertThat(together(List.<Callable<HttpResponse<String>>>of(() -> call("POST", CLOSE_OTHERS, one),
				() -> call("POST", CLOSE_OTHERS, two))))
			.extracting(HttpResponse::statusCode)
			.containsExactlyInAnyOrder(204, 401);
		assertThat(List.of(works(one), works(two))).containsExactlyInAnyOrder(true, false);
	}

	/** The first of the two sessions was already revoked when the transaction fails. */
	@Test
	void ifTheTransactionFailsNothingIsRevoked() throws Exception {
		Phone current = signIn();
		List<Phone> others = List.of(signIn(), signIn());
		doCallRealMethod().doThrow(new IllegalStateException("invented private text"))
			.when(events)
			.write(eq(SecurityEventType.SESSION_REVOKED), any(), any(), any(), any());

		assertThat(call("POST", CLOSE_OTHERS, current).statusCode()).isEqualTo(500);

		for (Phone other : others) {
			assertThat(works(other)).isTrue();
			assertThat(refresh(other).statusCode()).isEqualTo(200);
		}
		assertThat(eventTypes()).containsOnly("SIGNED_IN");
	}

	/** After a normal rotation of the signing key, as docs/adr/0005 describes. */
	@Test
	void sessionsSurviveARotationOfTheSigningKey() throws Exception {
		Phone phone = signIn();

		try (Restarted restarted = restart(publishedKeysAnd("invented-next"), FakeGoogle.EMAIL)) {
			assertThat(restarted.works(phone)).isTrue();
			Phone renewed = Phone.of(restarted.refresh(phone));

			assertThat(SignedJWT.parse(renewed.accessToken()).getHeader().getKeyID()).isEqualTo("invented-next");
			assertThat(restarted.works(renewed)).isTrue();
			assertThat(renewed.session()).isEqualTo(phone.session());
		}
	}

	@Test
	void aRemovedEmailCannotRefresh() throws Exception {
		Phone removed = signIn();
		Phone kept = signInOther("iPad");
		// Issued just before the change, so it can still be exchanged.
		LoginFlow late = app();
		// Ahead of the real clock, so that a slow start of the other application does not expire it.
		clock.stopAt(Instant.now().plusSeconds(300));
		String code = late.code(PERSON);

		try (Restarted restarted = restart(publishedKeysAnd("invented-next"), FakeGoogle.OTHER_EMAIL)) {
			Phone lastMinute = Phone.of(restarted.app().exchange(LoginFlow.body(code, late.verifier, "iPhone 12")));
			for (Phone phone : List.of(removed, lastMinute)) {
				assertThat(restarted.works(phone)).isTrue();

				assertRejected(restarted.refresh(phone));

				assertThat(restarted.works(phone)).isFalse();
				assertThat(reason(phone)).isEqualTo("EMAIL_REMOVED");
				assertThat(jdbc.queryForList("SELECT type FROM security_events WHERE session_id = ? ORDER BY occurred_at",
						String.class, phone.session()))
					.containsExactly("SIGNED_IN", "EMAIL_REMOVED");
			}
			assertThat(restarted.refresh(kept).statusCode()).isEqualTo(200);
		}
	}

	/** RA-02: the list is empty after a restart, so the routes that manage sessions ask the database. */
	@Test
	void afterARestartAClosedSessionCannotManageTheOthers() throws Exception {
		Phone legitimate = signIn();
		List<Phone> closed = List.of(signIn(), signIn(), signIn(), signIn(), signIn(), signIn());
		for (Phone phone : closed) {
			assertThat(call("POST", LOGOUT, phone).statusCode()).isEqualTo(204);
		}
		int before = eventTypes().size();

		try (Restarted restarted = restart(publishedKeysAnd("invented-next"), FakeGoogle.EMAIL)) {
			List<String[]> routes = List.of(new String[] { "GET", SESSIONS },
					new String[] { "GET", "/api/v1/security-events" }, new String[] { "GET", "/api/v1/me" },
					new String[] { "DELETE", SESSIONS + "/" + legitimate.session() },
					new String[] { "POST", CLOSE_OTHERS });
			// One closed session per route, because a rejection adds it to the list.
			for (int i = 0; i < routes.size(); i++) {
				Phone phone = closed.get(i);
				assertThat(restarted.works(phone)).as("the accepted risk").isTrue();

				assertRejected(restarted.app().call(routes.get(i)[0], routes.get(i)[1], "", phone.accessToken()));

				assertThat(restarted.works(phone)).isFalse();
			}
			Phone last = closed.getLast();
			assertThat(restarted.app().call("POST", LOGOUT, "", last.accessToken()).statusCode()).isEqualTo(204);
			assertThat(restarted.works(last)).isFalse();
			assertThat(restarted.works(legitimate)).isTrue();
		}
		assertThat(reason(legitimate)).isNull();
		assertThat(eventTypes()).hasSize(before);
	}

	/** The first application does not purge here, so it can only be the start of the second one. */
	@Test
	void theStartPurgesWhatExpired() throws Exception {
		Phone open = signIn();
		Phone closed = signIn();
		assertThat(call("POST", LOGOUT, closed).statusCode()).isEqualTo(204);

		try (Restarted restarted = restart(publishedKeysAnd("invented-next"), FakeGoogle.EMAIL)) {
			assertThat(jdbc.queryForList("SELECT id FROM sessions", UUID.class)).containsExactly(open.session());
			assertThat(eventTypes()).containsExactly("SIGNED_IN", "SIGNED_IN", "SIGNED_OUT");
			assertThat(restarted.refresh(open).statusCode()).isEqualTo(200);
		}
	}

	@Test
	void nothingPrivateReachesTheLogs(CapturedOutput output) throws Exception {
		Phone phone = signIn();
		Phone renewed = Phone.of(refresh(phone));
		refresh(phone);
		refresh(renewed);
		app().post(LoginFlow.REFRESH, LoginFlow.refreshBody("app_rt_x" + FakeGoogle.random()), null);
		call("GET", SESSIONS, renewed);

		assertThat(output.getAll()).doesNotContain(phone.refreshToken(), phone.accessToken(), renewed.refreshToken(),
				renewed.accessToken(), FakeGoogle.EMAIL, "app_rt_");
	}

	/** Without an email there is nothing to compare with the list. */
	@Test
	void aUserWithoutAGoogleIdentityDoesNotRefresh() throws Exception {
		Phone phone = signIn();
		jdbc.update("DELETE FROM user_identities");

		assertRejected(refresh(phone));
	}

	private Phone signIn() throws Exception {
		return signIn("iPhone 15");
	}

	private Phone signIn(String device) throws Exception {
		return app().signIn(PERSON, device);
	}

	private Phone signInOther(String device) throws Exception {
		return app().signIn(LoginFlow.person("100000000000000000002", FakeGoogle.OTHER_EMAIL), device);
	}

	private LoginFlow app() {
		return new LoginFlow(port, google);
	}

	private HttpResponse<String> refresh(Phone phone) throws Exception {
		return refresh(phone.refreshToken());
	}

	private HttpResponse<String> refresh(String refreshToken) throws Exception {
		return app().post(LoginFlow.REFRESH, LoginFlow.refreshBody(refreshToken), null);
	}

	private HttpResponse<String> call(String method, String path, Phone phone) throws Exception {
		return app().call(method, path, "", phone.accessToken());
	}

	/** A route that does not exist answers 404 only to a token that works. */
	private boolean works(Phone phone) throws Exception {
		return works(app(), phone);
	}

	private static boolean works(LoginFlow app, Phone phone) throws Exception {
		int status = app.call("GET", "/missing", "", phone.accessToken()).statusCode();
		assertThat(status).isIn(401, 404);
		return status == 404;
	}

	private static void assertRejected(HttpResponse<String> response) {
		assertThat(response.statusCode()).isEqualTo(401);
		assertThat(response.headers().allValues("WWW-Authenticate")).containsExactly("Bearer");
		ContractTests.assertResponseMatches(response.request().uri().getPath(), response);
	}

	private static void assertNotFound(HttpResponse<String> response) {
		assertThat(response.statusCode()).isEqualTo(404);
		ContractTests.assertResponseMatches(response.request().uri().getPath(), response);
	}

	private String state(Phone phone) {
		return jdbc.queryForObject("SELECT state FROM refresh_tokens WHERE token_hash = ?", String.class,
				(Object) FakeGoogle.sha256(phone.refreshToken()));
	}

	private String reason(Phone phone) throws Exception {
		return jdbc.queryForObject("SELECT revocation_reason FROM sessions WHERE id = ?", String.class,
				phone.session());
	}

	private Instant instant(String sql) {
		return jdbc.queryForObject(sql, OffsetDateTime.class).toInstant();
	}

	private List<String> eventTypes() {
		return jdbc.queryForList("SELECT type FROM security_events ORDER BY occurred_at", String.class);
	}

	private long connectionsTaken() {
		return metrics.get("hikaricp.connections.acquire").timer().count();
	}

	/** Holds the sessions until every action waits for them, so that they really coincide. */
	private <T> List<T> together(List<Callable<T>> actions) throws Exception {
		try (Connection holder = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword()); var threads = Executors.newFixedThreadPool(actions.size())) {
			holder.setAutoCommit(false);
			List<Future<T>> futures;
			try (Statement statement = holder.createStatement()) {
				statement.execute("SELECT id FROM sessions FOR UPDATE");
				futures = actions.stream().map(threads::submit).toList();
				Instant limit = Instant.now().plusSeconds(20);
				while (waiting(statement) < actions.size()) {
					assertThat(Instant.now()).as("every action waits").isBefore(limit);
					Thread.sleep(10);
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

	private static int waiting(Statement statement) throws SQLException {
		try (ResultSet row = statement.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted")) {
			row.next();
			return row.getInt(1);
		}
	}

	private JWKSet publishedKeysAnd(String kid) throws Exception {
		List<JWK> keys = new ArrayList<>(
				JWKSet.parse(app().call("GET", "/.well-known/jwks.json", "", null).body()).getKeys());
		keys.add(new ECKeyGenerator(Curve.P_256).keyID(kid).generate());
		return new JWKSet(keys);
	}

	/** Another process on the same database, with nothing in memory. */
	private record Restarted(ConfigurableApplicationContext context) implements AutoCloseable {

		LoginFlow app() {
			return new LoginFlow(context.getEnvironment().getRequiredProperty("local.server.port", Integer.class), null);
		}

		boolean works(Phone phone) throws Exception {
			return SessionTests.works(app(), phone);
		}

		HttpResponse<String> refresh(Phone phone) throws Exception {
			return app().post(LoginFlow.REFRESH, LoginFlow.refreshBody(phone.refreshToken()), null);
		}

		@Override
		public void close() {
			context.close();
		}

	}

	private Restarted restart(JWKSet signingKeys, String allowedEmails) throws Exception {
		Restarted restarted = new Restarted(new SpringApplicationBuilder(StarterApplication.class)
			.initializers(context -> context.getBeanFactory()
				.registerSingleton("withoutTestConfiguration", new WithoutTestConfiguration()))
			.run("--server.port=0", "--spring.datasource.url=" + postgres.getJdbcUrl(),
					"--spring.datasource.username=" + postgres.getUsername(),
					"--spring.datasource.password=" + postgres.getPassword(),
					"--AUTH_SIGNING_KEYS=" + signingKeys.toString(false), "--AUTH_GOOGLE_CLIENT_ID=invented-client",
					"--AUTH_GOOGLE_CLIENT_SECRET=invented-client-value",
					"--AUTH_GOOGLE_CALLBACK_URI=" + FakeGoogle.CALLBACK, "--AUTH_APP_REDIRECT_URIS=" + FakeGoogle.APP,
					"--AUTH_ALLOWED_EMAILS=" + allowedEmails, "--PRIVACY_CONTACT_EMAIL=" + FakeGoogle.CONTACT));
		PurgeWorker.await(restarted.context());
		return restarted;
	}

	/** The real application lives in the package of the tests, and would find their configuration. */
	private static class WithoutTestConfiguration extends TypeExcludeFilter {

		@Override
		public boolean match(MetadataReader reader, MetadataReaderFactory factory) {
			return reader.getAnnotationMetadata().isAnnotated(TestConfiguration.class.getName());
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof WithoutTestConfiguration;
		}

		@Override
		public int hashCode() {
			return 1;
		}

	}

}
