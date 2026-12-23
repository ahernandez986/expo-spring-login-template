package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import com.example.starter.LoginFlow.Phone;
import com.example.starter.auth.UserDeletedEvent;
import com.example.starter.auth.adapter.FakeGoogle;
import com.example.starter.auth.adapter.PurgeWorker;
import com.example.starter.auth.application.ExpiredData;
import com.example.starter.auth.application.ExpiredRows;
import com.example.starter.auth.application.PurgeExpiredData;
import com.example.starter.auth.application.SecurityEvents;
import com.example.starter.auth.domain.DeviceName;
import com.example.starter.auth.domain.SecurityEventType;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/** The security events and the purge of docs/adr/0009, with a real database. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ BackendIntegrationTests.Database.class, FakeGoogle.Setup.class })
@ExtendWith(OutputCaptureExtension.class)
class PurgeTests {

	private static final String SUB = "100000000000000000001";

	private static final Consumer<JWTClaimsSet.Builder> PERSON = LoginFlow.person(SUB, FakeGoogle.EMAIL);

	private static final Consumer<JWTClaimsSet.Builder> OTHER = LoginFlow.person("100000000000000000002",
			FakeGoogle.OTHER_EMAIL);

	private static final String EVENTS = "/api/v1/security-events";

	/** Always forward, because the purge remembers when it last ran. */
	private static Instant now = Instant.parse("2030-01-15T12:00:00Z");

	/** What another module would receive. */
	@TestConfiguration(proxyBeanMethods = false)
	static class Deletions {

		/** Static, because Spring wraps this class. */
		static final List<UUID> USERS = new CopyOnWriteArrayList<>();

		@TransactionalEventListener
		void on(UserDeletedEvent event) {
			USERS.add(event.userId());
		}

	}

	@MockitoSpyBean
	ExpiredData data;

	@LocalServerPort
	int port;

	@Autowired
	PurgeExpiredData purge;

	@MockitoSpyBean
	SecurityEvents events;

	@Autowired
	FakeGoogle google;

	@Autowired
	FakeGoogle.MovableClock clock;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	TransactionTemplate transaction;

	@Autowired
	ApplicationContext context;

	@BeforeEach
	void emptyTables() throws Exception {
		PurgeWorker.await(context);
		jdbc.execute("TRUNCATE users, security_events CASCADE");
		Deletions.USERS.clear();
		now = now.plus(Duration.ofDays(365));
		clock.stopAt(now);
	}

	@AfterEach
	void resetClock() {
		clock.resume();
	}

	// The list of events.

	@Test
	void theUserSeesOnlyTheirEventsTheNewestFirst() throws Exception {
		Phone phone = app().signIn(PERSON, "iPhone 15");
		clock.stopAt(now.plusSeconds(1));
		Phone other = app().signIn(OTHER, "Ajeno");
		clock.stopAt(now.plusSeconds(2));
		Phone tablet = app().signIn(PERSON, "iPad");
		clock.stopAt(now.plusSeconds(3));
		assertThat(call("DELETE", "/api/v1/sessions/" + tablet.session(), phone).statusCode()).isEqualTo(204);

		HttpResponse<String> response = call("GET", EVENTS, phone);

		assertThat(response.statusCode()).isEqualTo(200);
		ContractTests.assertResponseMatches(EVENTS, response);
		assertThat(events(response))
			.extracting(event -> event.get("type"), event -> event.get("deviceName"), event -> event.get("occurredAt"))
			.containsExactly(tuple("SESSION_REVOKED", "iPad", 3), tuple("SIGNED_IN", "iPad", 2),
					tuple("SIGNED_IN", "iPhone 15", 0));
		assertThat(events(call("GET", EVENTS, other))).extracting(event -> event.get("deviceName"))
			.containsExactly("Ajeno");
		// The user never comes from the request.
		assertThat(events(call("GET", EVENTS + "?userId=" + other.user() + "&user_id=" + other.user(), phone)))
			.hasSize(3);
	}

	@Test
	void theListStopsAtOneHundredAndAtNinetyDays() throws Exception {
		Phone phone = app().signIn(PERSON, "iPhone 15");
		UUID user = phone.user();
		Instant limit = now.minus(Duration.ofDays(90));
		// Uses the purge of this hour, so that the expired row still exists when the list is read.
		call("GET", EVENTS, phone);
		PurgeWorker.await(context);
		insertEvent(user, "Vencido", limit);
		insertEvent(user, "Vigente", limit.plusMillis(1));

		assertThat(events(call("GET", EVENTS, phone))).extracting(event -> event.get("deviceName"))
			.containsExactly("iPhone 15", "Vigente");
		assertThat(count("security_events")).as("the expired row is still there").isEqualTo(3);

		IntStream.range(0, 120).forEach(i -> insertEvent(user, "Muchos", now.minusSeconds(i + 1)));
		assertThat(events(call("GET", EVENTS, phone))).hasSize(100)
			.first()
			.satisfies(event -> assertThat(event).containsEntry("deviceName", "iPhone 15"));
	}

	@Test
	void eventsHoldNoEmailTokenOrAddress() throws Exception {
		Phone phone = app().signIn(PERSON, "iPhone 15");
		Phone tablet = app().signIn(PERSON, "iPad");
		Phone closed = app().signIn(PERSON, "iPhone 12");
		Phone renewed = Phone.of(refresh(tablet));
		refresh(tablet);
		call("POST", "/api/v1/auth/logout", closed);

		String stored = String.join("\n",
				jdbc.queryForList("SELECT to_jsonb(e)::text FROM security_events e", String.class));
		String listed = call("GET", EVENTS, phone).body();

		for (String text : List.of(stored, listed)) {
			assertThat(text).contains("SIGNED_IN", "SIGNED_OUT", "REFRESH_REUSE_DETECTED")
				.doesNotContain(FakeGoogle.EMAIL, SUB, "Persona Inventada", "127.0.0.1", "0:0:0:0:0:0:0:1", "::1",
						"app_rt_", phone.accessToken(), phone.refreshToken(), renewed.accessToken(),
						renewed.refreshToken());
		}
	}

	// What the purge deletes.

	@ParameterizedTest
	@EnumSource
	void eachRowIsDeletedExactlyWhenItExpires(ExpiredRows rows) {
		UUID kept = finishedUser();
		UUID keptSession = insertSession(kept, now.plus(Duration.ofDays(1)), null);
		Instant expires = now.plus(rows.kept());
		String table = insertOne(rows, kept, keptSession, now);

		clock.stopAt(expires.minusMillis(1));
		purge.purge(rows);
		assertThat(count(table)).as("a moment before").isEqualTo(1);

		clock.stopAt(expires);
		purge.purge(rows);
		assertThat(count(table)).as("at that moment").isZero();
		assertThat(count("users WHERE id = '" + kept + "'")).isEqualTo(1);
		assertThat(count("sessions WHERE id = '" + keptSession + "'")).isEqualTo(1);
	}

	/** The event of a deleted account has no user, and is kept as long as the others. */
	@Test
	void theEventOfADeletedAccountLastsNinetyDays() {
		jdbc.update("INSERT INTO security_events (id, type, occurred_at) VALUES (?, 'ACCOUNT_DELETED', ?)",
				UUID.randomUUID(), utc(now));

		clock.stopAt(now.plus(Duration.ofDays(90)).minusMillis(1));
		purge.purgeAll();
		assertThat(count("security_events")).isEqualTo(1);

		clock.stopAt(now.plus(Duration.ofDays(90)));
		purge.purgeAll();
		assertThat(count("security_events")).isZero();
	}

	@Test
	void endedSessionsGoWithTheirTokensButLeaveTheirEvents() throws Exception {
		Phone open = app().signIn(PERSON, "iPhone 15");
		Phone renewed = Phone.of(refresh(open));
		Phone closed = app().signIn(PERSON, "iPad");
		call("POST", "/api/v1/auth/logout", closed);
		UUID expired = insertSession(open.user(), now, null);

		purge.purgeAll();

		assertThat(jdbc.queryForList("SELECT id FROM sessions", UUID.class)).containsExactly(open.session());
		assertThat(expired).isNotEqualTo(open.session());
		assertThat(jdbc.queryForList("SELECT state FROM refresh_tokens", String.class))
			.as("a rotated token stays while its session lives")
			.containsExactlyInAnyOrder("ROTATED", "ACTIVE");
		assertThat(count("security_events WHERE session_id = '" + closed.session() + "'")).isEqualTo(2);
		assertThat(refresh(closed).statusCode()).isEqualTo(401);
		assertThat(refresh(renewed).statusCode()).isEqualTo(200);
	}

	/** Every condition alone is enough to stay. */
	@Test
	void onlyUsersWhoNeverFinishedAreDeleted() {
		Instant old = now.minus(Duration.ofDays(2));
		UUID unfinished = insertUser(old);
		UUID withOldRows = insertUser(old);
		insertSession(withOldRows, now, null);
		insertSession(withOldRows, now.plus(Duration.ofDays(9)), now.minusSeconds(5));
		insertCode(withOldRows, now);
		insertEvent(withOldRows, "iPhone 15", now);

		UUID recent = insertUser(now.minus(Duration.ofHours(24)).plusMillis(1));
		UUID accepted = insertUser(old);
		jdbc.update("UPDATE users SET privacy_notice_version = 'invented-1', privacy_notice_accepted_at = now() WHERE id = ?",
				accepted);
		UUID withCode = insertUser(old);
		insertCode(withCode, now.plusMillis(1));
		UUID withSession = insertUser(old);
		insertSession(withSession, now.plusMillis(1), null);
		UUID demo = UUID.randomUUID();
		jdbc.update("INSERT INTO users (id, is_demo, expires_at, created_at) VALUES (?, TRUE, ?, ?)", demo,
				utc(now.plusSeconds(60)), utc(old));
		// A demo has no identity. With one, only the condition about demos protects it.
		insertIdentity(demo);

		purge.purgeAll();

		assertThat(jdbc.queryForList("SELECT id FROM users", UUID.class))
			.containsExactlyInAnyOrder(recent, accepted, withCode, withSession, demo)
			.doesNotContain(unfinished, withOldRows);
		assertThat(count("security_events")).isZero();
	}

	/** With the real demo, whose session ends at the same time. */
	@Test
	void anEndedDemoGoesWithEverythingAndTheOtherModulesLearnIt() throws Exception {
		Phone ended = Phone.of(app().startDemo("iPhone 15"));
		Phone.of(refresh(ended));
		clock.stopAt(now.plusSeconds(1));
		Phone active = Phone.of(app().startDemo("iPad"));
		Phone person = app().signIn(PERSON, "iPhone 12");
		clock.stopAt(now.plus(Duration.ofHours(24)));

		purge.purgeAll();

		assertThat(jdbc.queryForList("SELECT id FROM users", UUID.class)).containsExactlyInAnyOrder(active.user(),
				person.user());
		assertThat(jdbc.queryForList("SELECT id FROM sessions", UUID.class))
			.containsExactlyInAnyOrder(active.session(), person.session());
		assertThat(jdbc.queryForList("SELECT device_name FROM security_events WHERE type = 'SIGNED_IN'", String.class))
			.containsExactlyInAnyOrder("iPad", "iPhone 12");
		assertThat(count("security_events")).as("nobody deleted an account").isEqualTo(2);
		assertThat(Deletions.USERS).containsExactly(ended.user());
	}

	/** Like a user who never finished the login, who left nothing in other modules. */
	@Test
	void onlyADemoPublishesItsDeletion() {
		insertUser(now.minus(Duration.ofDays(2)));

		purge.purgeAll();

		assertThat(count("users")).isZero();
		assertThat(Deletions.USERS).isEmpty();
	}

	@Test
	void aDeletionThatIsRolledBackPublishesNothing() {
		insertDemo(now);

		transaction.executeWithoutResult(status -> {
			purge.purge(ExpiredRows.DEMO_USERS);
			assertThat(count("users")).isZero();
			status.setRollbackOnly();
		});

		assertThat(count("users")).isEqualTo(1);
		assertThat(Deletions.USERS).isEmpty();
	}

	/** Closing a session locks it, and then its event needs the user. The opposite order is a deadlock. */
	@Test
	void aSessionThatIsClosingKeepsItsDemo() {
		UUID demo = insertDemo(now);
		UUID session = insertSession(demo, now, null);

		transaction.executeWithoutResult(status -> {
			jdbc.update("UPDATE sessions SET revoked_at = ?, revocation_reason = 'REFRESH_REUSE' WHERE id = ?", utc(now),
					session);
			inAnotherThread(purge::purgeAll);
			insertEvent(demo, "iPhone 15", now);
		});
		assertThat(count("users")).isEqualTo(1);

		purge.purgeAll();
		assertThat(count("users")).isZero();
	}

	@Test
	void aPurgeWorksInBatchesAndLeavesTheRestForTheNext() {
		UUID user = finishedUser();
		jdbc.update("""
				INSERT INTO login_codes (id, user_id, purpose, code_hash, code_challenge, redirect_uri,
				privacy_notice_version, expires_at)
				SELECT gen_random_uuid(), ?, 'LOGIN', sha256(n::text::bytea), repeat('a', 43), 'invented', 'invented-1', ?
				FROM generate_series(1, 1030) n
				""", user, utc(now));

		purge.purge(ExpiredRows.LOGIN_CODES);
		assertThat(count("login_codes")).isEqualTo(30);

		purge.purge(ExpiredRows.LOGIN_CODES);
		assertThat(count("login_codes")).isZero();
	}

	// The purge against a simultaneous login.

	@Test
	void aLoginInProgressKeepsItsUser() {
		UUID user = insertUser(now.minus(Duration.ofDays(2)));

		transaction.executeWithoutResult(status -> {
			// What a login does first.
			jdbc.update("UPDATE user_identities SET email = email WHERE user_id = ?", user);
			inAnotherThread(purge::purgeAll);
			insertCode(user, now.plusSeconds(60));
		});

		assertThat(count("users WHERE id = '" + user + "'")).isEqualTo(1);
		assertThat(count("login_codes")).isEqualTo(1);
	}

	/** The code expires while its exchange has not finished, so nobody else sees the session yet. */
	@Test
	void anExchangeInProgressKeepsItsUser() {
		UUID user = insertUser(now.minus(Duration.ofDays(2)));
		insertCode(user, now);

		transaction.executeWithoutResult(status -> {
			jdbc.update("UPDATE login_codes SET used_at = expires_at - interval '1 millisecond'");
			inAnotherThread(purge::purgeAll);
			insertSession(user, now.plus(Duration.ofDays(30)), null);
		});
		purge.purgeAll();

		assertThat(count("users WHERE id = '" + user + "'")).isEqualTo(1);
		assertThat(count("sessions")).isEqualTo(1);
		assertThat(count("login_codes")).isZero();
	}

	/** The real exchange, which also records the privacy notice, with a purge in the middle. */
	@Test
	void anExchangeRecordsTheNoticeDuringAPurge() throws Exception {
		LoginFlow flow = app();
		String code = flow.code(PERSON);
		jdbc.update("UPDATE users SET created_at = ?", utc(now.minus(Duration.ofDays(2))));
		doAnswer(write -> {
			inAnotherThread(purge::purgeAll);
			return write.callRealMethod();
		}).when(events).write(eq(SecurityEventType.SIGNED_IN), any(), any(), any(), any());

		Phone phone = Phone.of(flow.exchange(code, flow.verifier));

		verify(data).delete(eq(ExpiredRows.UNFINISHED_USERS), any(), anyInt());
		assertThat(jdbc.queryForObject("SELECT privacy_notice_version FROM users WHERE id = ?", String.class,
				phone.user())).isEqualTo(LoginFlow.NOTICE);
		assertThat(count("sessions")).isEqualTo(1);
	}

	@Test
	void aLoginThatArrivesDuringThePurgeCreatesANewUser() throws Exception {
		app().code(PERSON);
		UUID old = jdbc.queryForObject("SELECT id FROM users", UUID.class);
		jdbc.update("DELETE FROM login_codes");
		clock.stopAt(now.plus(Duration.ofHours(24)));
		LoginFlow flow = app();

		CompletableFuture<String> code = transaction.execute(status -> {
			assertThat(data.delete(ExpiredRows.UNFINISHED_USERS, now, 100)).hasSize(1);
			CompletableFuture<String> login = CompletableFuture.supplyAsync(() -> {
				try {
					return flow.code(PERSON);
				}
				catch (Exception ex) {
					throw new IllegalStateException(ex);
				}
			});
			Instant limit = Instant.now().plusSeconds(20);
			while (count("pg_locks WHERE NOT granted") == 0) {
				assertThat(Instant.now()).as("the login waits").isBefore(limit);
			}
			return login;
		});

		Phone phone = Phone.of(flow.exchange(code.get(20, TimeUnit.SECONDS), flow.verifier));
		assertThat(phone.user()).isNotEqualTo(old);
		assertThat(jdbc.queryForList("SELECT id FROM users", UUID.class)).containsExactly(phone.user());
	}

	// When it runs.

	@Test
	void anAuthenticatedRequestPurgesAtMostOncePerHour() throws Exception {
		Phone phone = app().signIn(PERSON, "iPhone 15");
		UUID user = phone.user();

		insertCode(user, now);
		assertThat(call("GET", EVENTS, phone).statusCode()).isEqualTo(200);
		PurgeWorker.await(context);
		assertThat(codesAt(now)).as("the first request").isZero();

		insertCode(user, now);
		phone = requestAt(now.plus(Duration.ofHours(1)).minusMillis(1), phone);
		assertThat(codesAt(now)).as("less than an hour later").isEqualTo(1);

		requestAt(now.plus(Duration.ofHours(1)), phone);
		assertThat(codesAt(now)).as("an hour later").isZero();
	}

	@Test
	void aRequestWithoutAValidTokenNeverPurges() throws Exception {
		UUID user = finishedUser();
		insertCode(user, now);

		for (String token : Arrays.asList(null, "invented")) {
			assertThat(app().call("GET", EVENTS, "", token).statusCode()).isEqualTo(401);
			assertThat(app().call("GET", "/actuator/health", "", token).statusCode()).isEqualTo(200);
		}
		assertThat(app().post(LoginFlow.REFRESH, LoginFlow.refreshBody("app_rt_" + FakeGoogle.random()), null)
			.statusCode()).isEqualTo(401);

		PurgeWorker.await(context);
		assertThat(count("login_codes")).isEqualTo(1);
	}

	@Test
	void recordingAnEventDeletesOnlyTheOldEvents() throws Exception {
		UUID user = finishedUser();
		insertEvent(user, "Vencido", now.minus(Duration.ofDays(90)));
		insertCode(user, now);
		LoginFlow flow = app();

		assertThat(flow.exchange(FakeGoogle.random(), flow.verifier).statusCode()).isEqualTo(400);
		PurgeWorker.await(context);
		assertThat(count("security_events")).as("nothing was recorded").isEqualTo(1);

		app().signIn(PERSON, "iPhone 15");
		PurgeWorker.await(context);
		assertThat(jdbc.queryForList("SELECT device_name FROM security_events", String.class))
			.containsExactly("iPhone 15");
		assertThat(codesAt(now)).as("only the events").isEqualTo(1);
	}

	@Test
	void anEventThatIsRolledBackPurgesNothing() throws Exception {
		UUID user = finishedUser();
		insertEvent(user, "Vencido", now.minus(Duration.ofDays(90)));

		transaction.executeWithoutResult(status -> {
			events.write(SecurityEventType.SIGNED_IN, user, UUID.randomUUID(), new DeviceName("iPhone 15"), now);
			status.setRollbackOnly();
		});

		PurgeWorker.await(context);
		assertThat(count("security_events")).isEqualTo(1);
	}

	@ParameterizedTest
	@ValueSource(strings = { "SECURITY_EVENTS", "SESSIONS" })
	void aFailedPurgeStopsNeitherTheRequestNorTheOthers(ExpiredRows failing, CapturedOutput output) throws Exception {
		Phone phone = app().signIn(PERSON, "iPhone 15");
		insertCode(phone.user(), now);
		PurgeWorker.await(context);
		doThrow(new DataAccessResourceFailureException("invented private text")).when(data)
			.delete(eq(failing), any(), anyInt());

		assertThat(call("GET", EVENTS, phone).statusCode()).isEqualTo(200);

		PurgeWorker.await(context);
		assertThat(codesAt(now)).isZero();
		assertThat(output).contains("The purge of " + failing + " failed with "
				+ DataAccessResourceFailureException.class.getName())
			.doesNotContain("invented private text");
	}

	private LoginFlow app() {
		return new LoginFlow(port, google);
	}

	private HttpResponse<String> call(String method, String path, Phone phone) throws Exception {
		return app().call(method, path, "", phone.accessToken());
	}

	private HttpResponse<String> refresh(Phone phone) throws Exception {
		return app().post(LoginFlow.REFRESH, LoginFlow.refreshBody(phone.refreshToken()), null);
	}

	/** With a new access token, because the old one lasts 15 minutes. */
	private Phone requestAt(Instant instant, Phone phone) throws Exception {
		clock.stopAt(instant);
		Phone renewed = Phone.of(refresh(phone));
		assertThat(call("GET", EVENTS, renewed).statusCode()).isEqualTo(200);
		PurgeWorker.await(context);
		return renewed;
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> events(HttpResponse<String> response) throws Exception {
		return (List<Map<String, Object>>) JSONObjectUtils.parse(response.body()).get("events");
	}

	private static Tuple tuple(String type, String device, int second) {
		return Tuple.tuple(type, device, now.plusSeconds(second).toString());
	}

	/** Fails if the purge waits for this transaction. */
	private static void inAnotherThread(Runnable action) {
		assertThat(CompletableFuture.runAsync(action)).succeedsWithin(Duration.ofSeconds(10));
	}

	/** One row that expires at that instant, and the condition that finds it. */
	private String insertOne(ExpiredRows rows, UUID user, UUID session, Instant date) {
		return switch (rows) {
			case SECURITY_EVENTS -> {
				insertEvent(user, "iPhone 15", date);
				yield "security_events";
			}
			case LOGIN_CODES -> {
				insertCode(user, date);
				yield "login_codes";
			}
			case REAUTHENTICATION_REQUESTS -> {
				jdbc.update("""
						INSERT INTO reauthentication_requests (id, user_id, session_id, request_hash, code_challenge,
						redirect_uri, state, expires_at)
						VALUES (?, ?, ?, ?, repeat('a', 43), 'invented', 'invented', ?)
						""", UUID.randomUUID(), user, session, FakeGoogle.sha256("request"), utc(date));
				yield "reauthentication_requests";
			}
			case REAUTHENTICATION_PERMISSIONS -> {
				jdbc.update("""
						INSERT INTO reauthentication_permissions (id, user_id, session_id, permission_hash, expires_at)
						VALUES (?, ?, ?, ?, ?)
						""", UUID.randomUUID(), user, session, FakeGoogle.sha256("permission"), utc(date));
				yield "reauthentication_permissions";
			}
			case SESSIONS -> "sessions WHERE id = '" + insertSession(user, date, null) + "'";
			case DEMO_USERS -> "users WHERE id = '" + insertDemo(date) + "'";
			case UNFINISHED_USERS -> "users WHERE id = '" + insertUser(date) + "'";
		};
	}

	private UUID insertUser(Instant createdAt) {
		UUID user = UUID.randomUUID();
		jdbc.update("INSERT INTO users (id, name, is_demo, created_at) VALUES (?, 'Persona Inventada', FALSE, ?)", user,
				utc(createdAt));
		insertIdentity(user);
		return user;
	}

	private UUID insertDemo(Instant endsAt) {
		UUID demo = UUID.randomUUID();
		jdbc.update("INSERT INTO users (id, is_demo, expires_at, created_at) VALUES (?, TRUE, ?, ?)", demo, utc(endsAt),
				utc(endsAt.minus(Duration.ofDays(1))));
		return demo;
	}

	private void insertIdentity(UUID user) {
		jdbc.update("INSERT INTO user_identities (id, user_id, provider, sub, email) VALUES (?, ?, 'GOOGLE', ?, ?)",
				UUID.randomUUID(), user, user.toString(), FakeGoogle.EMAIL);
	}

	/** Accepted the notice, so the purge never deletes it. */
	private UUID finishedUser() {
		UUID user = insertUser(now.minus(Duration.ofDays(400)));
		jdbc.update("UPDATE users SET privacy_notice_version = 'invented-1', privacy_notice_accepted_at = now()");
		return user;
	}

	private UUID insertSession(UUID user, Instant expiresAt, Instant revokedAt) {
		UUID session = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO sessions (id, user_id, device_name, started_at, last_used_at, expires_at, revoked_at,
				revocation_reason)
				VALUES (?, ?, 'iPhone 15', ?, ?, ?, ?, ?)
				""", session, user, utc(now), utc(now), utc(expiresAt), revokedAt == null ? null : utc(revokedAt),
				revokedAt == null ? null : "SIGNED_OUT");
		return session;
	}

	private void insertCode(UUID user, Instant expiresAt) {
		jdbc.update("""
				INSERT INTO login_codes (id, user_id, purpose, code_hash, code_challenge, redirect_uri,
				privacy_notice_version, expires_at)
				VALUES (?, ?, 'LOGIN', ?, repeat('a', 43), 'invented', 'invented-1', ?)
				""", UUID.randomUUID(), user, FakeGoogle.sha256(FakeGoogle.random()), utc(expiresAt));
	}

	private void insertEvent(UUID user, String device, Instant occurredAt) {
		jdbc.update("""
				INSERT INTO security_events (id, user_id, session_id, type, device_name, occurred_at)
				VALUES (?, ?, ?, 'SIGNED_IN', ?, ?)
				""", UUID.randomUUID(), user, UUID.randomUUID(), device, utc(occurredAt));
	}

	private int codesAt(Instant expiresAt) {
		return jdbc.queryForObject("SELECT count(*) FROM login_codes WHERE expires_at = ?", Integer.class,
				utc(expiresAt));
	}

	private int count(String from) {
		return jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
