package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import com.example.starter.LoginFlow.Phone;
import com.example.starter.auth.UserDeletedEvent;
import com.example.starter.auth.adapter.FakeGoogle;
import com.example.starter.auth.application.PurgeExpiredData;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Reauthentication and account deletion over HTTP, with a real database. LimitTests covers the attempts. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ BackendIntegrationTests.Database.class, FakeGoogle.Setup.class, AccountDeletionTests.Deletions.class })
@ExtendWith(OutputCaptureExtension.class)
class AccountDeletionTests {

	private static final String SUB = "100000000000000000001";

	private static final String OTHER_SUB = "100000000000000000002";

	private static final Consumer<JWTClaimsSet.Builder> PERSON = LoginFlow.person(SUB, FakeGoogle.EMAIL);

	private static final Consumer<JWTClaimsSet.Builder> OTHER = LoginFlow.person(OTHER_SUB, FakeGoogle.OTHER_EMAIL);

	private static final String REQUIRED = "/problems/reauthentication-required";

	/** What another module would receive. */
	@TestConfiguration(proxyBeanMethods = false)
	static class Deletions {

		/** Static, because Spring wraps this class. */
		static final List<UUID> USERS = new CopyOnWriteArrayList<>();

		static volatile boolean failing;

		@TransactionalEventListener
		void on(UserDeletedEvent event) {
			USERS.add(event.userId());
		}

		/** The last moment when the transaction can fail, after every step of the deletion. */
		@TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
		void beforeCommit(UserDeletedEvent event) {
			if (failing) {
				throw new IllegalStateException("invented private text");
			}
		}

	}

	/** It would delete the expired rows while these tests look at them. */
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

	/** The present, because Google and Spring Security do not use the clock of the tests. */
	private Instant now;

	@BeforeEach
	void emptyTables() {
		jdbc.execute("TRUNCATE users, security_events CASCADE");
		Deletions.USERS.clear();
		Deletions.failing = false;
		now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
		clock.stopAt(now);
	}

	@AfterEach
	void resetClock() {
		clock.resume();
	}

	// Reauthentication.

	@Test
	void aRecentLoginGivesAPermissionOfFiveMinutes() throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		HttpResponse<String> asked = app.post(LoginFlow.REAUTH, app.reauthenticationBody(), phone.accessToken());
		assertThat(asked.headers().firstValue("Cache-Control")).hasValue("no-store");

		String code = app.reauthenticationCode(phone, PERSON);
		assertThat(count("reauthentication_permissions")).as("the login alone grants nothing").isZero();
		assertThat(eventTypes()).containsExactly("SIGNED_IN");
		HttpResponse<String> response = app.exchangeReauthentication(phone, code, app.verifier);

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
		assertThat(JSONObjectUtils.parse(response.body())).containsOnlyKeys("permission", "expiresIn")
			.containsEntry("expiresIn", 300L);
		assertThat(jdbc.queryForMap("SELECT * FROM security_events WHERE type = 'REAUTHENTICATED'"))
			.containsEntry("user_id", phone.user())
			.containsEntry("session_id", phone.session())
			.containsEntry("device_name", "iPhone 15");
		assertThat(app.call("GET", "/api/v1/security-events", "", phone.accessToken()).body())
			.contains("REAUTHENTICATED");
		assertThat(count("users")).isEqualTo(1);
		assertThat(count("sessions")).isEqualTo(1);
	}

	/** An account of someone else, authorized or not, with a user or without one. */
	@ParameterizedTest
	@CsvSource({ OTHER_SUB + ", " + FakeGoogle.OTHER_EMAIL, OTHER_SUB + ", " + FakeGoogle.EMAIL,
			"100000000000000000003, desconocida_inventada@gmail.com" })
	void anotherGoogleAccountChangesNothing(String sub, String email) throws Exception {
		Phone phone = signIn();
		signInOther();
		String before = everything();

		LoginFlow app = app();
		HttpResponse<String> back = app.openReauthentication(app.requestReauthentication(phone))
			.callback(app.approved(LoginFlow.person(sub, email)));

		assertThat(LoginFlow.returned(back)).isEqualTo(Map.of("error", "unauthorized_account", "state", app.state));
		assertThat(everything()).isEqualTo(before);
	}

	/** Neither the email nor the list matter: only the sub does. */
	@Test
	void whoeverLostTheirAuthorizationCanStillDeleteTheirAccount() throws Exception {
		Phone phone = signIn();
		String permission = app().permission(phone, LoginFlow.person(SUB, "correo_retirado@gmail.com"));

		assertThat(jdbc.queryForObject("SELECT email FROM user_identities", String.class)).isEqualTo(FakeGoogle.EMAIL);
		assertThat(app().deleteAccount(phone, permission).statusCode()).isEqualTo(204);
	}

	@ParameterizedTest
	@CsvSource({ "299, true", "300, false" })
	void theLoginMustBeRecent(int seconds, boolean accepted) throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		HttpResponse<String> back = app.openReauthentication(app.requestReauthentication(phone))
			.callback(app.approved(PERSON.andThen(claims -> claims.issueTime(Date.from(now.minusSeconds(seconds))))));

		assertReturned(back, accepted);
	}

	/** The nonce of the browser is right, but it is not the one of the request. */
	@Test
	void theNonceMustBeTheOneOfTheRequest() throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		app.openReauthentication(app.requestReauthentication(phone));
		jdbc.update("UPDATE reauthentication_requests SET nonce_hash = sha256('another')");

		assertReturned(app.callback(app.approved(PERSON)), false);
	}

	@Test
	void anIdTokenWithAnotherNonceIsRejected() throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		app.openReauthentication(app.requestReauthentication(phone));

		assertReturned(app.callback(app.approved(PERSON.andThen(claims -> claims.claim("nonce", FakeGoogle.random())))),
				false);
	}

	@Test
	void aCancelledLoginChangesNothingAndTheRequestDoesNotOpenAgain() throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		String request = app.requestReauthentication(phone);
		app.openReauthentication(request);

		Map<String, String> back = LoginFlow
			.returned(app.callback(Map.of("state", app.request.get("state"), "error", "access_denied")));

		assertThat(back).isEqualTo(Map.of("error", "cancelled", "state", app.state));
		assertThat(count("login_codes WHERE purpose = 'REAUTH'")).isZero();
		assertThat(eventTypes()).containsExactly("SIGNED_IN");
		assertDoesNotOpen(request);
	}

	@Test
	void aRequestOpensOnceDuringTenMinutes() throws Exception {
		Phone phone = signIn();
		String used = app().requestReauthentication(phone);
		String expired = app().requestReauthentication(phone);
		clock.stopAt(now.plus(Duration.ofMinutes(10)).minusMillis(1));
		app().openReauthentication(used);

		assertDoesNotOpen(used);
		assertDoesNotOpen(FakeGoogle.random());
		assertDoesNotOpen("invented");
		clock.stopAt(now.plus(Duration.ofMinutes(10)));
		assertDoesNotOpen(expired);
	}

	@ParameterizedTest
	@CsvSource({ "599, true", "600, false" })
	void googleMustReturnBeforeTheRequestExpires(int seconds, boolean accepted) throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		app.openReauthentication(app.requestReauthentication(phone));
		// Instead of moving the clock, because the test cannot sign a token of the future.
		jdbc.update("UPDATE reauthentication_requests SET expires_at = expires_at - make_interval(secs => ?)", seconds);

		assertReturned(app.callback(app.approved(PERSON)), accepted);
	}

	/** Changed in the database, because the list in memory would reject the token before (RA-02). */
	@ParameterizedTest
	@ValueSource(strings = { "revoked_at = started_at, revocation_reason = 'SIGNED_OUT'", "expires_at = started_at" })
	void aClosedSessionStopsEveryStep(String closed) throws Exception {
		Phone phone = signIn();
		String unopened = app().requestReauthentication(phone);
		LoginFlow waiting = app();
		waiting.openReauthentication(waiting.requestReauthentication(phone));
		jdbc.update("UPDATE sessions SET " + closed);

		assertDoesNotOpen(unopened);
		assertReturned(waiting.callback(waiting.approved(PERSON)), false);
	}

	@ParameterizedTest
	@ValueSource(strings = { "request", "exchange", "delete" })
	void afterARestartTheTokenOfAClosedSessionIsRejected(String step) throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		String code = app.reauthenticationCode(phone, PERSON);
		String permission = app().permission(phone, PERSON);
		jdbc.update("UPDATE sessions SET revoked_at = started_at, revocation_reason = 'SIGNED_OUT'");
		String before = everything();

		HttpResponse<String> response = switch (step) {
			case "request" -> app.post(LoginFlow.REAUTH, app.reauthenticationBody(), phone.accessToken());
			case "exchange" -> app.exchangeReauthentication(phone, code, app.verifier);
			default -> app.deleteAccount(phone, permission);
		};

		assertThat(response.statusCode()).isEqualTo(401);
		ContractTests.assertResponseMatches(response.request().uri().getPath(), response);
		assertThat(everything()).isEqualTo(before);
	}

	@Test
	void onlyTheSameSessionExchangesTheCode() throws Exception {
		Phone phone = signIn();
		Phone sameUser = signIn();
		Phone stranger = signInOther();
		LoginFlow app = app();
		String code = app.reauthenticationCode(phone, PERSON);

		assertInvalid(app.exchangeReauthentication(sameUser, code, app.verifier));
		assertInvalid(app.exchangeReauthentication(stranger, code, app.verifier));

		// The attempts of others do not spend it.
		assertThat(app.exchangeReauthentication(phone, code, app.verifier).statusCode()).isEqualTo(200);
		assertInvalid(app.exchangeReauthentication(phone, code, app.verifier));
	}

	@Test
	void withoutTheVerifierTheCodeIsSpentAndGrantsNothing() throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		String code = app.reauthenticationCode(phone, PERSON);

		assertInvalid(app.exchangeReauthentication(phone, code, FakeGoogle.random()));
		assertInvalid(app.exchangeReauthentication(phone, code, app.verifier));

		assertThat(count("reauthentication_permissions")).isZero();
		assertThat(eventTypes()).containsExactly("SIGNED_IN");
	}

	/** Rejected by its format, so the code still works. */
	@Test
	void anExchangeWithoutAVerifierDoesNotSpendTheCode() throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		String code = app.reauthenticationCode(phone, PERSON);

		assertInvalid(app.post(LoginFlow.REAUTH_EXCHANGE, "{\"code\":\"" + code + "\"}", phone.accessToken()));
		assertInvalid(app.exchangeReauthentication(phone, code, "short"));

		assertThat(app.exchangeReauthentication(phone, code, app.verifier).statusCode()).isEqualTo(200);
	}

	@Test
	void theCodeLastsSixtySeconds() throws Exception {
		Phone phone = signIn();
		LoginFlow inTime = app();
		String code = inTime.reauthenticationCode(phone, PERSON);
		LoginFlow late = app();
		String lateCode = late.reauthenticationCode(phone, PERSON);

		clock.stopAt(now.plusSeconds(60).minusMillis(1));
		assertThat(inTime.exchangeReauthentication(phone, code, inTime.verifier).statusCode()).isEqualTo(200);
		clock.stopAt(now.plusSeconds(60));
		assertInvalid(late.exchangeReauthentication(phone, lateCode, late.verifier));
	}

	/** Each kind of code has its own route. */
	@Test
	void aLoginDoesNotGrantAPermissionAndAReauthenticationDoesNotOpenASession() throws Exception {
		Phone phone = signIn();
		LoginFlow login = app();
		String loginCode = login.code(PERSON);
		LoginFlow reauthentication = app();
		String reauthenticationCode = reauthentication.reauthenticationCode(phone, PERSON);

		assertInvalid(login.exchangeReauthentication(phone, loginCode, login.verifier));
		assertThat(reauthentication.exchange(reauthenticationCode, reauthentication.verifier).statusCode())
			.isEqualTo(400);

		assertThat(count("sessions")).isEqualTo(1);
		assertThat(count("reauthentication_permissions")).isZero();
	}

	@ParameterizedTest
	@ValueSource(strings = { "{}", "{", "address", "state", "challenge", "method" })
	void anInvalidRequestIsRejected(String wrong) throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		String valid = app.reauthenticationBody();
		String body = switch (wrong) {
			case "address" -> valid.replace(FakeGoogle.APP, FakeGoogle.APP + "/other");
			case "state" -> valid.replace(app.state, "short");
			case "challenge" -> valid.replace(FakeGoogle.challenge(app.verifier), "short");
			case "method" -> valid.replace("S256", "plain");
			default -> wrong;
		};

		HttpResponse<String> response = app.post(LoginFlow.REAUTH, body, phone.accessToken());

		assertThat(response.statusCode()).isEqualTo(400);
		ContractTests.assertResponseMatches(LoginFlow.REAUTH, response);
		assertThat(count("reauthentication_requests")).isZero();
	}

	@Test
	void aDemoNeitherReauthenticatesNorDeletesItself() throws Exception {
		Phone demo = Phone.of(app().startDemo("iPhone 15"));
		String before = everything();
		LoginFlow app = app();

		for (HttpResponse<String> response : List.of(
				app.post(LoginFlow.REAUTH, app.reauthenticationBody(), demo.accessToken()),
				app.exchangeReauthentication(demo, FakeGoogle.random(), app.verifier), app.deleteAccount(demo, null),
				app.deleteAccount(demo, FakeGoogle.random()))) {
			assertThat(response.statusCode()).isEqualTo(403);
			assertThat(response.body()).doesNotContain("\"type\"");
			ContractTests.assertResponseMatches(response.request().uri().getPath(), response);
		}
		assertThat(everything()).isEqualTo(before);
	}

	// Deletion.

	@Test
	void theDeletionTakesEverythingOfTheUserAndNothingOfAnother() throws Exception {
		Phone phone = withEverything(PERSON);
		Phone tablet = signIn();
		Phone stranger = withEverything(OTHER);
		String permission = app().permission(phone, PERSON);
		String ofTheOther = everythingOf(stranger);

		assertThat(app().deleteAccount(phone, permission).statusCode()).isEqualTo(204);

		assertThat(everything()).as("nothing names the user")
			.doesNotContain(phone.user().toString(), SUB, FakeGoogle.EMAIL);
		assertThat(everythingOf(stranger)).isEqualTo(ofTheOther);
		assertThat(jdbc.queryForMap("SELECT * FROM security_events WHERE type = 'ACCOUNT_DELETED'"))
			.containsEntry("user_id", null)
			.containsEntry("session_id", null)
			.containsEntry("device_name", null)
			.hasEntrySatisfying("occurred_at", date -> assertThat(date).isNotNull());
		assertThat(Deletions.USERS).containsExactly(phone.user());

		for (Phone deleted : List.of(phone, tablet)) {
			// A route that does not ask the database, so only the list in memory can reject the token.
			assertThat(app().call("GET", "/missing", "", deleted.accessToken()).statusCode()).isEqualTo(401);
			assertThat(app().post(LoginFlow.REFRESH, LoginFlow.refreshBody(deleted.refreshToken()), null).statusCode())
				.isEqualTo(401);
		}
		assertThat(app().call("GET", "/missing", "", stranger.accessToken()).statusCode()).isEqualTo(404);
		assertThat(me(stranger)).isEqualTo(200);
		// The app retries because it lost the answer.
		assertThat(app().deleteAccount(phone, permission).statusCode()).isEqualTo(401);
		assertThat(count("security_events WHERE type = 'ACCOUNT_DELETED'")).isEqualTo(1);

		Phone back = signIn();
		assertThat(back.user()).isNotEqualTo(phone.user());
		assertThat(me(back)).isEqualTo(200);
	}

	/** The list in memory is empty, so only the database knows that the user is gone. */
	@Test
	void afterARestartARetryHasNoEffect() throws Exception {
		Phone phone = signIn();
		jdbc.update("DELETE FROM users");

		assertThat(app().deleteAccount(phone, FakeGoogle.random()).statusCode()).isEqualTo(401);

		assertThat(count("security_events")).isZero();
		assertThat(Deletions.USERS).isEmpty();
	}

	@Test
	void withoutAPermissionThatWorksNothingIsDeleted() throws Exception {
		Phone phone = signIn();
		Phone sameUser = signIn();
		Phone stranger = signInOther();
		String permission = app().permission(phone, PERSON);
		String used = app().permission(phone, PERSON);
		jdbc.update("UPDATE reauthentication_permissions SET used_at = ? WHERE permission_hash = ?",
				Timestamp.from(now), FakeGoogle.sha256(used));
		String before = everything();

		for (String wrong : new String[] { null, "", "invented", FakeGoogle.random(), used }) {
			assertRequired(app().deleteAccount(phone, wrong));
		}
		assertRequired(app().deleteAccount(sameUser, permission));
		assertRequired(app().deleteAccount(stranger, permission));
		clock.stopAt(now.plus(Duration.ofMinutes(5)));
		assertRequired(app().deleteAccount(phone, permission));
		assertThat(everything()).isEqualTo(before);
		assertThat(me(phone)).isEqualTo(200);

		clock.stopAt(now.plus(Duration.ofMinutes(5)).minusMillis(1));
		assertThat(app().deleteAccount(phone, permission).statusCode()).isEqualTo(204);
		assertThat(me(stranger)).isEqualTo(200);
	}

	@Test
	void ifTheTransactionFailsTheAccountStaysAndThePermissionStillWorks() throws Exception {
		Phone phone = signIn();
		String permission = app().permission(phone, PERSON);
		String before = everything();
		Deletions.failing = true;

		assertThat(app().deleteAccount(phone, permission).statusCode()).isEqualTo(500);

		Deletions.failing = false;
		assertThat(everything()).isEqualTo(before);
		assertThat(Deletions.USERS).isEmpty();
		assertThat(me(phone)).isEqualTo(200);
		assertThat(app().deleteAccount(phone, permission).statusCode()).isEqualTo(204);
	}

	// Simultaneous actions. The other one holds its first row, and then needs the next one.

	@Test
	void twoDeletionsLeaveOneEvent() throws Exception {
		Phone phone = signIn();
		String permission = app().permission(phone, PERSON);

		List<Integer> answers = during("SELECT id FROM sessions FOR UPDATE", "SELECT 1",
				List.of(() -> app().deleteAccount(phone, permission), () -> app().deleteAccount(phone, permission)));

		assertThat(answers).containsExactlyInAnyOrder(204, 401);
		assertThat(count("security_events WHERE type = 'ACCOUNT_DELETED'")).isEqualTo(1);
		assertThat(Deletions.USERS).hasSize(1);
	}

	/** Closing a session, or detecting a reused token, writes an event that needs the user. */
	@Test
	void aSessionThatIsClosingDoesNotBlockTheDeletion() throws Exception {
		Phone phone = signIn();
		Phone closing = signIn();
		String permission = app().permission(phone, PERSON);

		assertThat(during("SELECT id FROM sessions WHERE id = '" + closing.session() + "' FOR UPDATE", """
				INSERT INTO security_events (id, user_id, type, occurred_at)
				SELECT gen_random_uuid(), id, 'SIGNED_OUT', now() FROM users
				""", List.of(() -> app().deleteAccount(phone, permission)))).containsExactly(204);
		assertNobody();
	}

	@Test
	void aLoginThatIsFinishingDoesNotBlockTheDeletion() throws Exception {
		Phone phone = signIn();
		String permission = app().permission(phone, PERSON);

		assertThat(during("UPDATE user_identities SET email = email", """
				INSERT INTO login_codes (id, user_id, purpose, code_hash, code_challenge, redirect_uri,
				                         privacy_notice_version, expires_at)
				SELECT gen_random_uuid(), id, 'LOGIN', sha256('invented'), repeat('a', 43), 'invented', '1', now()
				FROM users
				""", List.of(() -> app().deleteAccount(phone, permission)))).containsExactly(204);
		assertNobody();
	}

	@Test
	void anExchangeInProgressDoesNotBlockTheDeletion() throws Exception {
		Phone phone = signIn();
		String permission = app().permission(phone, PERSON);
		app().code(PERSON);

		assertThat(during("UPDATE login_codes SET used_at = now() WHERE used_at IS NULL", """
				INSERT INTO sessions (id, user_id, device_name, started_at, last_used_at, expires_at)
				SELECT gen_random_uuid(), id, 'iPad', now(), now(), now() + interval '30 days' FROM users
				""", List.of(() -> app().deleteAccount(phone, permission)))).containsExactly(204);
		assertNobody();
	}

	/** The purge locks the session and then deletes what hangs from it. */
	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void aPurgeDoesNotBlockAReauthentication(boolean exchanging) throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		String code = exchanging ? app.reauthenticationCode(phone, PERSON) : null;
		Map<String, String> approved = exchanging ? null
				: app.openReauthentication(app.requestReauthentication(phone)).approved(PERSON);

		List<Integer> answers = during("SELECT id FROM sessions FOR UPDATE", "DELETE FROM sessions", List
			.of(() -> exchanging ? app.exchangeReauthentication(phone, code, app.verifier) : app.callback(approved)));

		assertThat(answers).containsExactly(exchanging ? 401 : 302);
		assertThat(count("login_codes WHERE purpose = 'REAUTH'")).isZero();
		assertThat(count("reauthentication_permissions")).isZero();
	}

	@Test
	void nothingPrivateReachesTheLogs(CapturedOutput output) throws Exception {
		Phone phone = signIn();
		LoginFlow app = app();
		String request = app.requestReauthentication(phone);
		app.openReauthentication(request);
		app.callback(app.approved(OTHER));
		LoginFlow second = app();
		String code = second.reauthenticationCode(phone, PERSON);
		String permission = (String) JSONObjectUtils
			.parse(second.exchangeReauthentication(phone, code, second.verifier).body())
			.get("permission");
		app().deleteAccount(phone, permission);

		assertThat(output.getAll()).contains("OTHER_ACCOUNT")
			.doesNotContain(request, code, permission, second.verifier, phone.accessToken(), SUB, OTHER_SUB,
					FakeGoogle.EMAIL, FakeGoogle.OTHER_EMAIL, google.lastIdToken, phone.user().toString());
	}

	private LoginFlow app() {
		return new LoginFlow(port, google);
	}

	private Phone signIn() throws Exception {
		return app().signIn(PERSON, "iPhone 15");
	}

	private Phone signInOther() throws Exception {
		return app().signIn(OTHER, "iPad");
	}

	/** A user with rows in every table: codes of both kinds, a request, a permission and a closed session. */
	private Phone withEverything(Consumer<JWTClaimsSet.Builder> person) throws Exception {
		Phone closed = app().signIn(person, "iPhone 12");
		app().post("/api/v1/auth/logout", "", closed.accessToken());
		Phone phone = app().signIn(person, "iPhone 15");
		app().code(person);
		app().requestReauthentication(phone);
		app().reauthenticationCode(phone, person);
		app().permission(phone, person);
		return phone;
	}

	private int me(Phone phone) throws Exception {
		return app().call("GET", LoginFlow.ME, "", phone.accessToken()).statusCode();
	}

	private void assertReturned(HttpResponse<String> back, boolean accepted) {
		Map<String, String> returned = LoginFlow.returned(back);
		if (accepted) {
			assertThat(returned).containsOnlyKeys("code", "state");
		}
		else {
			assertThat(returned).containsOnlyKeys("error", "state").containsEntry("error", "failed");
		}
		assertThat(count("login_codes WHERE purpose = 'REAUTH'")).isEqualTo(accepted ? 1 : 0);
	}

	private void assertDoesNotOpen(String request) throws Exception {
		HttpResponse<String> response = app().get(LoginFlow.REAUTH_START, Map.of("request_id", request));
		assertThat(response.statusCode()).isEqualTo(400);
		assertThat(response.headers().map()).doesNotContainKeys("location", "set-cookie");
		ContractTests.assertResponseMatches(LoginFlow.REAUTH_START, response);
	}

	private static void assertInvalid(HttpResponse<String> response) {
		assertThat(response.statusCode()).isEqualTo(400);
		ContractTests.assertResponseMatches(LoginFlow.REAUTH_EXCHANGE, response);
	}

	private static void assertRequired(HttpResponse<String> response) throws Exception {
		assertThat(response.statusCode()).isEqualTo(403);
		assertThat(JSONObjectUtils.parse(response.body())).containsEntry("type", REQUIRED);
		ContractTests.assertResponseMatches(LoginFlow.ME, response);
	}

	private void assertNobody() {
		for (String table : List.of("users", "sessions", "login_codes", "user_identities")) {
			assertThat(count(table)).as(table).isZero();
		}
		assertThat(eventTypes()).containsExactly("ACCOUNT_DELETED");
	}

	private int count(String from) {
		return jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
	}

	private List<String> eventTypes() {
		return jdbc.queryForList("SELECT type FROM security_events ORDER BY occurred_at", String.class);
	}

	private static final List<String> TABLES = List.of("users", "user_identities", "sessions", "refresh_tokens",
			"security_events", "login_codes", "reauthentication_permissions");

	/** Every row, except for the requests, which a finished login always uses. */
	private String everything() {
		StringBuilder rows = new StringBuilder();
		TABLES.forEach(table -> rows.append(table)
			.append(jdbc.queryForList("SELECT to_jsonb(t)::text FROM " + table + " t ORDER BY id", String.class)));
		return rows.toString();
	}

	private String everythingOf(Phone phone) throws Exception {
		StringBuilder rows = new StringBuilder();
		UUID user = phone.user();
		for (String table : List.of("user_identities", "sessions", "security_events", "login_codes",
				"reauthentication_requests", "reauthentication_permissions")) {
			List<String> found = jdbc.queryForList(
					"SELECT to_jsonb(t)::text FROM " + table + " t WHERE user_id = ? ORDER BY id", String.class, user);
			assertThat(found).as(table).isNotEmpty();
			rows.append(found);
		}
		rows.append(jdbc.queryForList("SELECT to_jsonb(t)::text FROM refresh_tokens t WHERE session_id IN "
				+ "(SELECT id FROM sessions WHERE user_id = ?) ORDER BY id", String.class, user));
		return rows.append(jdbc.queryForList("SELECT to_jsonb(t)::text FROM users t WHERE id = ?", String.class, user))
			.toString();
	}

	/**
	 * Another transaction runs its first statement, waits until every action waits for it, and then
	 * runs the second one. In the wrong order it would be a deadlock, and PostgreSQL would cancel one.
	 */
	private List<Integer> during(String first, String second, List<Callable<HttpResponse<String>>> actions)
			throws Exception {
		try (Connection holder = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(),
				postgres.getPassword()); var threads = Executors.newFixedThreadPool(actions.size())) {
			holder.setAutoCommit(false);
			List<Future<HttpResponse<String>>> futures;
			try (Statement statement = holder.createStatement()) {
				statement.execute(first);
				futures = actions.stream().map(threads::submit).toList();
				Instant limit = Instant.now().plusSeconds(20);
				int waiting = 0;
				while (waiting < actions.size()) {
					assertThat(Instant.now()).as("every action waits").isBefore(limit);
					Thread.sleep(10);
					try (ResultSet row = statement.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted")) {
						row.next();
						waiting = row.getInt(1);
					}
				}
				statement.execute(second);
				holder.commit();
			}
			finally {
				holder.rollback();
			}
			List<Integer> answers = new ArrayList<>();
			for (Future<HttpResponse<String>> future : futures) {
				answers.add(future.get().statusCode());
			}
			return answers;
		}
	}

}
