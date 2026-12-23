package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import com.example.starter.LoginFlow.Phone;
import com.example.starter.auth.adapter.FakeGoogle;
import com.example.starter.auth.application.AccessTokenSigner;
import com.example.starter.auth.application.PurgeExpiredData;
import com.example.starter.auth.domain.AccessTokenClaims;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.parser.OpenAPIV3Parser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The privacy notice, its acceptance and what the API refuses without it. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ BackendIntegrationTests.Database.class, FakeGoogle.Setup.class })
@ExtendWith(OutputCaptureExtension.class)
class PrivacyNoticeTests {

	private static final Instant NOW = Instant.parse("2030-01-15T12:00:00Z");

	private static final Consumer<JWTClaimsSet.Builder> PERSON = LoginFlow.person("100000000000000000001",
			FakeGoogle.EMAIL);

	private static final Consumer<JWTClaimsSet.Builder> OTHER = LoginFlow.person("100000000000000000002",
			FakeGoogle.OTHER_EMAIL);

	private static final String NOTICE = "/api/v1/privacy-notice";

	private static final String ME = "/api/v1/me";

	private static final String ACCEPTANCE = "/api/v1/me/privacy-acceptance";

	private static final String SESSIONS = "/api/v1/sessions";

	private static final String OLD = "invented-0";

	/** It would use the database while these tests count the connections. */
	@MockitoBean
	PurgeExpiredData purge;

	@LocalServerPort
	int port;

	@Autowired
	FakeGoogle google;

	@Autowired
	FakeGoogle.MovableClock clock;

	@Autowired
	FakeGoogle.LimitsTime limitsTime;

	@Autowired
	AccessTokenSigner signer;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	MeterRegistry metrics;

	@BeforeEach
	void start() {
		jdbc.execute("TRUNCATE users, security_events CASCADE");
		clock.stopAt(NOW);
	}

	@AfterEach
	void resume() {
		clock.resume();
		limitsTime.resume();
	}

	@Test
	void anyoneReadsTheNoticeWithoutWakingUpTheDatabase() throws Exception {
		long connections = connectionsTaken();

		// Also an app whose token no longer works.
		for (String token : new String[] { null, "invented" }) {
			HttpResponse<String> response = app().call("GET", NOTICE, "", token);

			assertThat(response.statusCode()).isEqualTo(200);
			ContractTests.assertResponseMatches(NOTICE, response);
			Map<String, Object> notice = JSONObjectUtils.parse(response.body());
			assertThat(notice).containsEntry("version", LoginFlow.NOTICE);
			assertThat((String) notice.get("content")).startsWith("# Aviso de privacidad")
				.contains("Versión " + LoginFlow.NOTICE + " ·", FakeGoogle.CONTACT)
				.doesNotContain("{{");
		}
		assertThat(connectionsTaken()).isEqualTo(connections);
	}

	// The acceptance during the login.

	@Test
	void onlyTheExchangeAcceptsTheNotice() throws Exception {
		LoginFlow flow = app();
		String code = flow.code(PERSON);
		assertThat(accepted()).containsOnly(new Accepted(null, null));
		assertThat(flow.exchange(code, FakeGoogle.random()).statusCode()).isEqualTo(400);
		assertThat(accepted()).containsOnly(new Accepted(null, null));
		clock.stopAt(NOW.plusSeconds(5));

		Phone phone = app().signIn(PERSON, "iPhone 15");

		assertThat(accepted()).containsExactly(new Accepted(LoginFlow.NOTICE, NOW.plusSeconds(5)));
		assertThat(phone.claims().getStringClaim("pv")).isEqualTo(LoginFlow.NOTICE);
		assertThat(call("GET", SESSIONS, phone).statusCode()).isEqualTo(200);
	}

	@Test
	void anAcceptedVersionKeepsItsDate() throws Exception {
		Phone phone = app().signIn(PERSON, "iPhone 15");
		clock.stopAt(NOW.plusSeconds(60));

		phone = app().signIn(PERSON, "iPad");
		assertThat(accept(phone, LoginFlow.NOTICE).statusCode()).isEqualTo(204);

		assertThat(accepted()).containsExactly(new Accepted(LoginFlow.NOTICE, NOW));
	}

	@Test
	void aLoginWithAnotherVersionContinuesWithoutAcceptingIt() throws Exception {
		Phone phone = app().showing(OLD).signIn(PERSON, "iPhone 15");

		assertThat(accepted()).containsExactly(new Accepted(null, null));
		assertThat(phone.claims().getClaims()).doesNotContainKey("pv");
		assertOutdated(call("GET", SESSIONS, phone));
	}

	/** Such as a second phone that had the old notice open. */
	@Test
	void aLoginWithAnOldVersionKeepsTheCurrentOneAccepted() throws Exception {
		app().signIn(PERSON, "iPhone 15");

		Phone phone = app().showing(OLD).signIn(PERSON, "iPad");

		assertThat(accepted()).containsExactly(new Accepted(LoginFlow.NOTICE, NOW));
		assertThat(phone.claims().getStringClaim("pv")).isEqualTo(LoginFlow.NOTICE);
	}

	@Test
	void aLoginAcceptsAVersionThatChanged() throws Exception {
		app().signIn(PERSON, "iPhone 15");
		acceptedBefore();

		app().signIn(PERSON, "iPhone 15");

		assertThat(accepted()).containsExactly(new Accepted(LoginFlow.NOTICE, NOW));
	}

	@Test
	void simultaneousExchangesAcceptOnce() throws Exception {
		LoginFlow one = app();
		LoginFlow two = app();
		String first = one.code(PERSON);
		String second = two.code(PERSON);

		try (var threads = Executors.newFixedThreadPool(2)) {
			List<Future<HttpResponse<String>>> responses = List.of(
					threads.submit(() -> one.exchange(first, one.verifier)),
					threads.submit(() -> two.exchange(second, two.verifier)));
			for (Future<HttpResponse<String>> response : responses) {
				assertThat(Phone.of(response.get()).claims().getStringClaim("pv")).isEqualTo(LoginFlow.NOTICE);
			}
		}
		assertThat(accepted()).containsExactly(new Accepted(LoginFlow.NOTICE, NOW));
	}

	// What the API refuses.

	/** The contract decides which operations need the current notice, also those that are not built yet. */
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = OLD)
	void onlyWhatTheContractSaysWorksWithoutTheCurrentNotice(String version) throws Exception {
		List<String> refused = new ArrayList<>();
		List<String> allowed = new ArrayList<>();
		for (var path : new OpenAPIV3Parser().read(Path.of("../api/openapi.yaml").toString()).getPaths().entrySet()) {
			for (var entry : path.getValue().readOperationsMap().entrySet()) {
				Operation operation = entry.getValue();
				if (operation.getSecurity() != null && operation.getSecurity().isEmpty()) {
					continue;
				}
				String name = entry.getKey() + " " + path.getKey();
				boolean needsNotice = operation.getResponses().containsKey("403") && "#/components/responses/PrivacyNoticeOutdated"
					.equals(operation.getResponses().get("403").get$ref());
				(needsNotice ? refused : allowed).add(name);
				HttpResponse<String> response = app().call(entry.getKey().name(),
						path.getKey().replace("{id}", UUID.randomUUID().toString()), "", token(version));

				if (needsNotice) {
					assertOutdated(response);
				}
				else {
					// Deleting the account has a refusal of its own.
					assertThat(response.statusCode()).as(name).isIn(200, 204, 400, 401, 403);
					assertThat(response.body()).as(name).doesNotContain("privacy-notice-outdated");
				}
			}
		}
		assertThat(refused).hasSize(4);
		assertThat(allowed).containsExactlyInAnyOrder("GET " + ME, "DELETE " + ME, "POST " + ACCEPTANCE,
				"POST /api/v1/auth/logout", "POST /api/v1/auth/reauth", "POST /api/v1/auth/reauth/exchange");
		// A route that a later task adds is refused until someone decides otherwise.
		assertOutdated(app().call("GET", "/missing", "", token(version)));
		assertThat(app().call("POST", ME, "", token(version)).statusCode()).isEqualTo(403);
	}

	@Test
	void theRefusalDoesNotUseTheDatabaseButCountsForTheLimit() throws Exception {
		limitsTime.stop();
		String token = token(OLD);
		long connections = connectionsTaken();
		int refused = 0;
		HttpResponse<String> response = app().call("GET", SESSIONS, "", token);
		while (response.statusCode() == 403 && refused < 1000) {
			refused++;
			response = app().call("GET", SESSIONS, "", token);
		}

		assertThat(refused).isPositive();
		assertThat(response.statusCode()).isEqualTo(429);
		assertThat(connectionsTaken()).isEqualTo(connections);
	}

	@Test
	void onlyADemoIsExempt() throws Exception {
		String demo = signer.sign(
				AccessTokenClaims.forDemo(UUID.randomUUID(), UUID.randomUUID(), NOW.plus(Duration.ofHours(1)), NOW));

		assertThat(app().call("GET", "/missing", "", demo).statusCode()).isEqualTo(404);

		HttpResponse<String> response = app().call("POST", ACCEPTANCE, version(LoginFlow.NOTICE), demo);
		assertThat(response.statusCode()).isEqualTo(403);
		assertThat(response.body()).doesNotContain("privacy-notice-outdated");
		ContractTests.assertResponseMatches(ACCEPTANCE, response);
	}

	// A new version, with sessions open.

	@Test
	void afterANewVersionTheUserAcceptsItAndRefreshes() throws Exception {
		Phone phone = withOldNotice("iPhone 15");
		assertOutdated(call("GET", SESSIONS, phone));
		assertThat(me(phone)).extracting("privacyNotice")
			.isEqualTo(Map.of("version", OLD, "acceptedAt", NOW.minusSeconds(60).toString()));

		assertThat(accept(phone, LoginFlow.NOTICE).statusCode()).isEqualTo(204);

		assertThat(accepted()).containsExactly(new Accepted(LoginFlow.NOTICE, NOW));
		assertOutdated(call("GET", SESSIONS, phone));
		Phone renewed = refresh(phone);
		assertThat(call("GET", SESSIONS, renewed).statusCode()).isEqualTo(200);
	}

	@Test
	void rejectingANewVersionOnlyClosesTheSession() throws Exception {
		Phone phone = withOldNotice("iPhone 15");

		assertThat(call("POST", "/api/v1/auth/logout", phone).statusCode()).isEqualTo(204);

		assertThat(call("GET", ME, phone).statusCode()).isEqualTo(401);
		assertThat(accepted()).containsExactly(new Accepted(OLD, NOW.minusSeconds(60)));
	}

	@Test
	void aVersionThatIsNotTheCurrentOneIsNotAccepted() throws Exception {
		Phone phone = withOldNotice("iPhone 15");

		HttpResponse<String> response = accept(phone, "invented-2");

		assertThat(response.statusCode()).isEqualTo(409);
		ContractTests.assertResponseMatches(ACCEPTANCE, response);
		assertThat(accepted()).containsExactly(new Accepted(OLD, NOW.minusSeconds(60)));
	}

	@ParameterizedTest
	@ValueSource(strings = { "{}", "{", "{\"version\":null}", "{\"version\":\"\"}", "{\"version\":\"one two\"}",
			"{\"version\":\"123456789012345678901\"}" })
	void anInvalidAcceptanceIsRejected(String body) throws Exception {
		Phone phone = withOldNotice("iPhone 15");

		HttpResponse<String> response = app().call("POST", ACCEPTANCE, body, phone.accessToken());

		assertThat(response.statusCode()).isEqualTo(400);
		ContractTests.assertResponseMatches(ACCEPTANCE, response);
	}

	@Test
	void aLargeAcceptanceIsRejected() throws Exception {
		Phone phone = withOldNotice("iPhone 15");

		HttpResponse<String> response = accept(phone, "x".repeat(4096));

		assertThat(response.statusCode()).isEqualTo(413);
		ContractTests.assertResponseMatches(ACCEPTANCE, response);
	}

	// The profile.

	@Test
	void eachUserSeesAndChangesOnlyTheirOwnProfile() throws Exception {
		Phone phone = withOldNotice("iPhone 15");
		clock.stopAt(NOW.plusSeconds(1));
		Phone other = app().signIn(OTHER, "Ajeno");

		HttpResponse<String> response = app().call("GET", ME + "?userId=" + other.user(), "", phone.accessToken());

		ContractTests.assertResponseMatches(ME, response);
		assertThat(JSONObjectUtils.parse(response.body()))
			.isEqualTo(Map.of("name", "Persona Inventada", "email", FakeGoogle.EMAIL, "demo", false, "privacyNotice",
					Map.of("version", OLD, "acceptedAt", NOW.minusSeconds(60).toString())));
		assertThat(me(other)).containsEntry("email", FakeGoogle.OTHER_EMAIL)
			.containsEntry("privacyNotice",
					Map.of("version", LoginFlow.NOTICE, "acceptedAt", NOW.plusSeconds(1).toString()));

		jdbc.update("UPDATE users SET privacy_notice_version = ?", OLD);
		assertThat(accept(other, LoginFlow.NOTICE).statusCode()).isEqualTo(204);
		assertThat(jdbc.queryForObject("SELECT privacy_notice_version FROM users WHERE id = ?", String.class,
				phone.user())).isEqualTo(OLD);
	}

	@Test
	void whatHasNoValueIsAbsent() throws Exception {
		Phone unfinished = app().showing(OLD).signIn(PERSON, "iPhone 15");
		assertThat(me(unfinished)).containsOnlyKeys("name", "email", "demo");

		UUID demo = UUID.randomUUID();
		UUID session = UUID.randomUUID();
		Instant ends = NOW.plus(Duration.ofHours(1));
		jdbc.update("INSERT INTO users (id, is_demo, expires_at, created_at) VALUES (?, TRUE, ?, ?)", demo, utc(ends),
				utc(NOW));
		jdbc.update("""
				INSERT INTO sessions (id, user_id, device_name, started_at, last_used_at, expires_at)
				VALUES (?, ?, 'iPhone 15', ?, ?, ?)
				""", session, demo, utc(NOW), utc(NOW), utc(ends));
		HttpResponse<String> response = app().call("GET", ME, "",
				signer.sign(AccessTokenClaims.forDemo(demo, session, ends, NOW)));

		ContractTests.assertResponseMatches(ME, response);
		assertThat(JSONObjectUtils.parse(response.body())).isEqualTo(Map.of("demo", true, "demoEndsAt", ends.toString()));
	}

	/** RA-02: a valid token whose session is closed, as after a restart. */
	@Test
	void aClosedSessionNeitherReadsNorAccepts() throws Exception {
		Phone reader = withOldNotice("iPhone 15");
		Phone writer = refresh(app().showing(OLD).signIn(PERSON, "iPad"));
		jdbc.update("UPDATE sessions SET revoked_at = now(), revocation_reason = 'SIGNED_OUT'");

		assertThat(call("GET", ME, reader).statusCode()).isEqualTo(401);
		assertThat(accept(writer, LoginFlow.NOTICE).statusCode()).isEqualTo(401);

		assertThat(accepted()).containsExactly(new Accepted(OLD, NOW.minusSeconds(60)));
	}

	@Test
	void nothingPrivateReachesTheLogs(CapturedOutput output) throws Exception {
		Phone phone = app().showing("invented-shown").signIn(PERSON, "iPhone 15");
		me(phone);
		accept(phone, "invented-sent");
		accept(phone, LoginFlow.NOTICE);

		assertThat(output.getAll()).doesNotContain(FakeGoogle.EMAIL, "Persona Inventada", "invented-shown",
				"invented-sent", phone.accessToken());
	}

	private record Accepted(String version, Instant date) {
	}

	private List<Accepted> accepted() {
		return jdbc.query("SELECT privacy_notice_version, privacy_notice_accepted_at FROM users", (row, index) -> {
			OffsetDateTime date = row.getObject(2, OffsetDateTime.class);
			return new Accepted(row.getString(1), date == null ? null : date.toInstant());
		});
	}

	/** As if the notice had changed after everyone accepted it. */
	private void acceptedBefore() {
		jdbc.update("UPDATE users SET privacy_notice_version = ?, privacy_notice_accepted_at = ?", OLD,
				utc(NOW.minusSeconds(60)));
	}

	private Phone withOldNotice(String device) throws Exception {
		Phone phone = app().signIn(PERSON, device);
		acceptedBefore();
		return refresh(phone);
	}

	private String token(String version) {
		return signer.sign(AccessTokenClaims.forUser(UUID.randomUUID(), UUID.randomUUID(), version, NOW.plusSeconds(86_400), NOW));
	}

	private Map<String, Object> me(Phone phone) throws Exception {
		HttpResponse<String> response = call("GET", ME, phone);
		assertThat(response.statusCode()).isEqualTo(200);
		ContractTests.assertResponseMatches(ME, response);
		return JSONObjectUtils.parse(response.body());
	}

	private HttpResponse<String> accept(Phone phone, String version) throws Exception {
		return app().call("POST", ACCEPTANCE, version(version), phone.accessToken());
	}

	private static String version(String version) {
		return "{\"version\":\"" + version + "\"}";
	}

	private HttpResponse<String> call(String method, String path, Phone phone) throws Exception {
		return app().call(method, path, "", phone.accessToken());
	}

	private Phone refresh(Phone phone) throws Exception {
		return Phone.of(app().post(LoginFlow.REFRESH, LoginFlow.refreshBody(phone.refreshToken()), null));
	}

	private static void assertOutdated(HttpResponse<String> response) throws Exception {
		assertThat(response.statusCode()).isEqualTo(403);
		assertThat(JSONObjectUtils.parse(response.body())).containsEntry("type", "/problems/privacy-notice-outdated");
		// Every operation that needs the notice shares this answer.
		ContractTests.assertResponseMatches("/api/v1/sessions/revoke-others", "POST", response);
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

	private LoginFlow app() {
		return new LoginFlow(port, google);
	}

	private long connectionsTaken() {
		return metrics.get("hikaricp.connections.acquire").timer().count();
	}

}
