package com.example.starter;

import static com.example.starter.LoginFlow.person;
import static com.example.starter.LoginFlow.returned;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import com.example.starter.LoginFlow.Phone;
import com.example.starter.auth.adapter.FakeGoogle;
import com.example.starter.auth.application.PurgeExpiredData;
import com.example.starter.auth.application.UserStore;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.web.OAuth2LoginAuthenticationFilter;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;

/** The whole login over HTTP, with a real database and an invented Google. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ BackendIntegrationTests.Database.class, FakeGoogle.Setup.class })
@ExtendWith(OutputCaptureExtension.class)
class GoogleLoginTests {

	private static final String SUB = "100000000000000000001";

	private static final String EMAIL = FakeGoogle.EMAIL;

	private static final Set<String> OPEN_HTTP_SESSIONS = ConcurrentHashMap.newKeySet();

	@TestConfiguration(proxyBeanMethods = false)
	static class HttpSessions {

		@Bean
		ServletListenerRegistrationBean<HttpSessionListener> httpSessions() {
			return new ServletListenerRegistrationBean<>(new HttpSessionListener() {

				@Override
				public void sessionCreated(HttpSessionEvent event) {
					OPEN_HTTP_SESSIONS.add(event.getSession().getId());
				}

				@Override
				public void sessionDestroyed(HttpSessionEvent event) {
					OPEN_HTTP_SESSIONS.remove(event.getSession().getId());
				}

			});
		}

	}

	@MockitoSpyBean
	UserStore users;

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
	FakeGoogle.LimitsTime limitsTime;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	MeterRegistry metrics;

	@Autowired
	ApplicationContext context;

	@BeforeEach
	void emptyTables() {
		jdbc.execute("TRUNCATE users, security_events CASCADE");
	}

	@AfterEach
	void resetClock() {
		clock.resume();
		limitsTime.resume();
	}

	@Test
	void aLoginEndsWithTheTokensOfANewSession() throws Exception {
		LoginFlow flow = new LoginFlow(port, google);

		HttpResponse<String> response = flow.exchange(flow.code(person(SUB, EMAIL)), flow.verifier);

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
		assertThat(response.headers().map()).doesNotContainKey("set-cookie");
		Map<String, Object> tokens = JSONObjectUtils.parse(response.body());
		assertThat(tokens).containsOnlyKeys("accessToken", "expiresIn", "refreshToken");
		assertThat(((Number) tokens.get("expiresIn")).intValue()).isEqualTo(900);

		Map<String, Object> user = jdbc.queryForMap("SELECT * FROM users");
		assertThat(user).containsEntry("name", "Persona Inventada")
			.containsEntry("privacy_notice_version", LoginFlow.NOTICE);
		assertThat(jdbc.queryForMap("SELECT user_id, provider, sub, email FROM user_identities")).containsExactlyInAnyOrderEntriesOf(
				Map.of("user_id", user.get("id"), "provider", "GOOGLE", "sub", SUB, "email", EMAIL));
		Map<String, Object> session = jdbc.queryForMap("SELECT * FROM sessions");
		assertThat(session).containsEntry("user_id", user.get("id")).containsEntry("device_name", "iPhone 15");
		assertThat(jdbc.queryForObject("SELECT expires_at = date_trunc('second', started_at) + interval '15 days' FROM sessions",
				Boolean.class))
			.isTrue();

		JWTClaimsSet claims = SignedJWT.parse((String) tokens.get("accessToken")).getJWTClaimsSet();
		assertThat(claims.getSubject()).isEqualTo(user.get("id").toString()).isNotEqualTo(SUB);
		assertThat(claims.getStringClaim("sid")).isEqualTo(session.get("id").toString());
		assertThat(claims.getClaims()).containsEntry("pv", LoginFlow.NOTICE);

		String refreshToken = (String) tokens.get("refreshToken");
		assertThat(refreshToken).matches("app_rt_[A-Za-z0-9_-]{43}");
		assertThat(jdbc.queryForMap("SELECT session_id, token_hash, state FROM refresh_tokens"))
			.containsEntry("session_id", session.get("id"))
			.containsEntry("token_hash", FakeGoogle.sha256(refreshToken))
			.containsEntry("state", "ACTIVE");
		assertThat(jdbc.queryForMap("SELECT user_id, session_id, type, device_name FROM security_events"))
			.containsExactlyInAnyOrderEntriesOf(Map.of("user_id", user.get("id"), "session_id", session.get("id"), "type",
					"SIGNED_IN", "device_name", "iPhone 15"));
	}

	@Test
	void theRequestToGoogleHasItsOwnProtections() throws Exception {
		LoginFlow flow = new LoginFlow(port, google);

		HttpResponse<String> response = flow.get(LoginFlow.START, flow.startParameters());

		assertThat(LoginFlow.location(response)).startsWith("https://accounts.google.com/o/oauth2/v2/auth?");
		Map<String, String> request = FakeGoogle.parameters(LoginFlow.location(response).split("\\?", 2)[1]);
		assertThat(request).containsEntry("response_type", "code")
			.containsEntry("redirect_uri", FakeGoogle.CALLBACK)
			.containsEntry("code_challenge_method", "S256")
			.containsEntry("prompt", "select_account")
			.containsKeys("nonce", "state", "code_challenge");
		assertThat(request.get("scope").split(" ")).containsExactlyInAnyOrder("openid", "profile", "email");
		// Nothing from the app reaches Google.
		assertThat(request.values()).doesNotContain(flow.state, flow.startParameters().get("code_challenge"));
		assertThat(response.headers().allValues("Set-Cookie")).singleElement().satisfies(cookie -> {
			assertThat(cookie).startsWith("__Host-login=");
			assertThat(List.of(cookie.split("; "))).contains("Path=/", "Secure", "HttpOnly", "SameSite=Lax");
		});
	}

	/** This context is not on Render, so every one of these headers comes from the client. */
	@Test
	void outsideRenderAFalseAddressDoesNotAvoidTheLimit() throws Exception {
		limitsTime.stop();
		List<String> destinations = new ArrayList<>();
		for (int i = 1; i <= 11; i++) {
			LoginFlow flow = new LoginFlow(port, google).with("CF-Connecting-IP", "203.0.113." + i)
				.with("X-Forwarded-For", "203.0.113." + i)
				.with("Forwarded", "for=203.0.113." + i);
			destinations.add(LoginFlow.location(flow.get(LoginFlow.START, flow.startParameters())));
		}

		assertThat(destinations.subList(0, 10)).allMatch(address -> address.startsWith("https://accounts.google.com/"));
		assertThat(destinations.getLast()).startsWith(FakeGoogle.APP + "?error=too_many_attempts&");
	}

	@Test
	void theAddressOfTheCallbackIgnoresTheRequest() throws Exception {
		LoginFlow flow = new LoginFlow(port, google);

		HttpResponse<String> response = flow.get(LoginFlow.START, flow.startParameters(), "X-Forwarded-Host",
				"attacker.example", "X-Forwarded-Proto", "https", "Forwarded", "host=attacker.example");

		assertThat(LoginFlow.location(response)).doesNotContain("attacker");
		assertThat(FakeGoogle.parameters(LoginFlow.location(response).split("\\?", 2)[1])).containsEntry("redirect_uri",
				FakeGoogle.CALLBACK);
	}

	@ParameterizedTest
	@CsvSource({ "redirect_uri, exp://192.0.2.99:8081/--/auth", "redirect_uri, exp://192.0.2.10:8081/--/auth/",
			"redirect_uri, exp://192.0.2.10:8081/--/auth?x=1", "redirect_uri, EXP://192.0.2.10:8081/--/auth",
			"redirect_uri, https://attacker.example", "redirect_uri, ", "code_challenge_method, plain",
			"code_challenge_method, s256", "code_challenge_method, ", "code_challenge, short", "code_challenge, ",
			"state, short", "state, ", "privacy_notice_version, with space", "privacy_notice_version, " })
	void anInvalidStartNeverRedirects(String name, String value) throws Exception {
		LoginFlow flow = new LoginFlow(port, google);
		Map<String, String> parameters = flow.startParameters();
		if (value == null) {
			parameters.remove(name);
		}
		else {
			parameters.put(name, value);
		}

		HttpResponse<String> response = flow.get(LoginFlow.START, parameters);

		assertThat(response.statusCode()).isEqualTo(400);
		assertThat(response.headers().map()).doesNotContainKeys("location", "set-cookie");
		ContractTests.assertResponseMatches(LoginFlow.START, response);
	}

	@Test
	void aWrongVerifierIsRejectedAndSpendsTheCode() throws Exception {
		LoginFlow flow = new LoginFlow(port, google);
		String code = flow.code(person(SUB, EMAIL));

		assertRejected(flow.exchange(code, FakeGoogle.random()));
		assertRejected(flow.exchange(code, flow.verifier));
	}

	@Test
	void theChallengeIsNotAcceptedAsVerifier() throws Exception {
		LoginFlow flow = new LoginFlow(port, google);

		assertRejected(flow.exchange(flow.code(person(SUB, EMAIL)), FakeGoogle.challenge(flow.verifier)));
	}

	@Test
	void aMissingVerifierOrDeviceIsRejected() throws Exception {
		LoginFlow flow = new LoginFlow(port, google);
		String code = flow.code(person(SUB, EMAIL));

		assertRejected(flow.exchange("{\"code\":\"" + code + "\",\"deviceName\":\"iPhone 15\"}"));
		assertRejected(flow.exchange(LoginFlow.body(code, flow.verifier, " x")));
		assertRejected(flow.exchange("{\"code\":\"" + code + "\",\"codeVerifier\":\"" + flow.verifier + "\"}"));
		assertRejected(flow.exchange(LoginFlow.body(code, flow.verifier, "x".repeat(61))));
		assertRejected(flow.exchange(LoginFlow.body(code, flow.verifier, "half \\ud83d")));
		// An invalid format does not reach the code, which still works.
		assertThat(flow.exchange(code, flow.verifier).statusCode()).isEqualTo(200);
	}

	@Test
	void aCodeWorksOnlyOnceAndUsingItAgainClosesItsSession() throws Exception {
		Phone other = new LoginFlow(port, google).signIn(person(SUB, EMAIL), "iPad");
		LoginFlow flow = new LoginFlow(port, google);
		String code = flow.code(person(SUB, EMAIL));
		Phone phone = Phone.of(flow.exchange(code, flow.verifier));
		assertThat(sessionsAnswer(phone)).isEqualTo(200);

		HttpResponse<String> again = flow.exchange(code, flow.verifier);

		assertThat(again.statusCode()).isEqualTo(400);
		assertThat(count("sessions")).isEqualTo(2);
		assertThat(sessionsAnswer(phone)).isEqualTo(401);
		assertThat(flow.post(LoginFlow.REFRESH, LoginFlow.refreshBody(phone.refreshToken()), null).statusCode())
			.isEqualTo(401);
		assertThat(sessionsAnswer(other)).isEqualTo(200);
		assertThat(jdbc.queryForObject("SELECT revocation_reason FROM sessions WHERE revoked_at IS NOT NULL",
				String.class))
			.isEqualTo("CODE_REUSE");
		// A third time leaves no other event.
		flow.exchange(code, flow.verifier);
		assertThat(jdbc.queryForList("SELECT session_id FROM security_events WHERE type = 'REFRESH_REUSE_DETECTED'",
				UUID.class))
			.containsExactly(phone.session());
	}

	/** Also after the 60 seconds, while the row exists. */
	@Test
	void anExpiredCodeThatWasUsedStillGivesTheThiefAway() throws Exception {
		Instant now = Instant.parse("2030-01-15T12:00:00Z");
		clock.stopAt(now);
		LoginFlow flow = new LoginFlow(port, google);
		String code = flow.code(person(SUB, EMAIL));
		Phone phone = Phone.of(flow.exchange(code, flow.verifier));
		clock.stopAt(now.plusSeconds(120));

		assertThat(flow.exchange(code, flow.verifier).statusCode()).isEqualTo(400);

		assertThat(sessionsAnswer(phone)).isEqualTo(401);
	}

	/** Otherwise a stolen code would be enough to throw its owner out. */
	@Test
	void withoutTheVerifierAUsedCodeClosesNothing() throws Exception {
		LoginFlow flow = new LoginFlow(port, google);
		String code = flow.code(person(SUB, EMAIL));
		Phone phone = Phone.of(flow.exchange(code, flow.verifier));

		assertThat(flow.exchange(code, FakeGoogle.random()).statusCode()).isEqualTo(400);

		assertThat(sessionsAnswer(phone)).isEqualTo(200);
	}

	@Test
	void simultaneousExchangesOpenOneSessionThatDoesNotSurvive() throws Exception {
		LoginFlow flow = new LoginFlow(port, google);
		String code = flow.code(person(SUB, EMAIL));
		Callable<Integer> exchange = () -> flow.exchange(code, flow.verifier).statusCode();

		assertThat(together(exchange, 5)).containsOnlyOnce(200).containsOnly(200, 400);
		assertThat(count("sessions")).isEqualTo(1);
		assertThat(count("sessions WHERE revocation_reason = 'CODE_REUSE'")).isEqualTo(1);
	}

	@Test
	void aCodeLastsSixtySeconds() throws Exception {
		Instant now = Instant.parse("2030-01-15T12:00:00Z");
		clock.stopAt(now);
		LoginFlow early = new LoginFlow(port, google);
		String inTime = early.code(person(SUB, EMAIL));
		LoginFlow late = new LoginFlow(port, google);
		String expired = late.code(person(SUB, EMAIL));

		clock.stopAt(now.plusSeconds(60).minusMillis(1));
		assertThat(early.exchange(inTime, early.verifier).statusCode()).isEqualTo(200);
		clock.stopAt(now.plusSeconds(60));
		assertThat(late.exchange(expired, late.verifier).statusCode()).isEqualTo(400);
	}

	@Test
	void theSubIdentifiesTheUserAndTheEmailDoesNot() throws Exception {
		new LoginFlow(port, google).code(person(SUB, EMAIL));
		new LoginFlow(port, google).code(person(SUB, FakeGoogle.OTHER_EMAIL));
		assertThat(count("users")).isEqualTo(1);

		new LoginFlow(port, google).code(person("100000000000000000002", EMAIL));
		assertThat(count("users")).isEqualTo(2);
	}

	@ParameterizedTest
	@ValueSource(strings = { "ajena_inventada@gmail.com", "persona_inventada@example.com",
			"persona_inventada@gmail.com.example.com", "x+persona_inventada@gmail.com" })
	void anUnlistedEmailLeavesNoTrace(String email, CapturedOutput output) throws Exception {
		assertUnauthorized(person(SUB, email), output, email);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = "false")
	void anUnverifiedEmailIsNotAuthorized(Boolean verified, CapturedOutput output) throws Exception {
		assertUnauthorized(person(SUB, EMAIL).andThen(claims -> claims.claim("email_verified", verified)), output,
				EMAIL);
	}

	/** The person is known, but the email of the account is no longer in the list. */
	@Test
	void aKnownUserWithAnUnlistedEmailCannotEnter(CapturedOutput output) throws Exception {
		new LoginFlow(port, google).code(person(SUB, EMAIL));
		String unlisted = "ajena_inventada@gmail.com";
		LoginFlow flow = new LoginFlow(port, google).start();

		assertThat(returned(flow.callback(flow.approved(person(SUB, unlisted))))).containsEntry("error",
				"unauthorized_account");

		assertThat(count("login_codes")).isEqualTo(1);
		assertThat(storedEmail(SUB)).isEqualTo(EMAIL);
		assertThat(output).doesNotContain(unlisted, SUB);
	}

	@Test
	void anAuthorizedEmailIgnoresTheCaseAndUsesTheDatabase() throws Exception {
		long connections = databaseConnectionsTaken();

		assertThat(new LoginFlow(port, google).code(person(SUB, "PERSONA_inventada@GMAIL.com"))).hasSize(43);

		assertThat(databaseConnectionsTaken()).isGreaterThan(connections);
	}

	@Test
	void eachLoginUpdatesTheStoredEmailOfThatUserOnly() throws Exception {
		String anotherSub = "100000000000000000002";
		new LoginFlow(port, google).code(person(SUB, EMAIL));
		new LoginFlow(port, google).code(person(anotherSub, EMAIL));

		new LoginFlow(port, google).code(person(SUB, FakeGoogle.OTHER_EMAIL));

		assertThat(storedEmail(SUB)).isEqualTo(FakeGoogle.OTHER_EMAIL);
		assertThat(storedEmail(anotherSub)).isEqualTo(EMAIL);
	}

	@Test
	void simultaneousFirstLoginsCreateOneUser() throws Exception {
		Callable<Integer> login = () -> new LoginFlow(port, google).code(person(SUB, EMAIL)).length();

		assertThat(together(login, 5)).containsOnly(43);
		assertThat(count("users")).isEqualTo(1);
	}

	@Test
	void aPersonWithoutNameGetsAPlaceholder() throws Exception {
		new LoginFlow(port, google).code(claims -> claims.subject(SUB).claim("email", EMAIL));

		assertThat(jdbc.queryForObject("SELECT name FROM users", String.class)).isEqualTo("Usuario");
	}

	@Test
	void aCancelledLoginReturnsToTheApp() throws Exception {
		LoginFlow flow = new LoginFlow(port, google).start();

		HttpResponse<String> response = flow
			.callback(Map.of("state", flow.request.get("state"), "error", "access_denied"));

		assertThat(returned(response)).containsExactlyInAnyOrderEntriesOf(
				Map.of("error", "cancelled", "state", flow.state));
	}

	@Test
	void anyOtherErrorIsAFailureWithoutTheTextOfGoogle(CapturedOutput output) throws Exception {
		LoginFlow flow = new LoginFlow(port, google).start();
		Map<String, String> error = Map.of("state", flow.request.get("state"), "error", "invented_error",
				"error_description", "invented text");
		assertFailed(flow, flow.callback(error));

		flow = new LoginFlow(port, google).start();
		assertFailed(flow, flow.callback(Map.of("state", flow.request.get("state"), "code", "unknown")));

		assertThat(output).contains("Rejected GOOGLE_FAILURE: ").doesNotContain("invented", EMAIL);
	}

	@ParameterizedTest
	@ValueSource(strings = { "nonce", "missing nonce", "aud", "iss", "expired", "missing email", "missing sub", "signature" })
	void anInvalidIdTokenCreatesNothing(String problem) throws Exception {
		LoginFlow flow = new LoginFlow(port, google).start();
		Consumer<JWTClaimsSet.Builder> person = person(SUB, EMAIL).andThen(claims -> {
			switch (problem) {
				case "nonce" -> claims.claim("nonce", "of-another-login");
				case "missing nonce" -> claims.claim("nonce", null);
				case "aud" -> claims.audience("another-client").claim("azp", "another-client");
				case "iss" -> claims.issuer("https://attacker.example");
				case "expired" -> claims.expirationTime(Date.from(Instant.now().minusSeconds(120)));
				case "missing email" -> claims.claim("email", null);
				case "missing sub" -> claims.subject(null);
				default -> {
				}
			}
		});
		String code = problem.equals("signature") ? google.approveWithAnotherKey(flow.request, person)
				: google.approve(flow.request, person);

		assertFailed(flow, flow.callback(Map.of("state", flow.request.get("state"), "code", code)));
		assertThat(count("users")).isZero();
		assertThat(count("login_codes")).isZero();
	}

	@Test
	void anUnknownLoginNeverRedirects() throws Exception {
		LoginFlow flow = new LoginFlow(port, google).start();
		Map<String, String> approved = flow.approved(person(SUB, EMAIL));

		// Another browser, a state that is not the one sent to Google, and no parameters.
		LoginFlow stranger = new LoginFlow(port, google);
		assertUnknown(stranger.callback(approved));
		assertUnknown(stranger.start().callback(approved));
		Map<String, String> wrongState = new HashMap<>(approved);
		wrongState.put("state", flow.state);
		assertUnknown(flow.callback(wrongState));
		assertUnknown(flow.callback(Map.of()));

		// None of them ended the real login, which works once.
		assertThat(returned(flow.callback(approved))).containsKey("code");
		assertUnknown(flow.callback(approved));
	}

	@Test
	void theHttpSessionEndsWithTheLoginWhateverItsResult() throws Exception {
		OPEN_HTTP_SESSIONS.clear();
		LoginFlow flow = new LoginFlow(port, google).start();
		String first = flow.cookie;
		// A new start ends the previous session.
		assertThat(flow.start().cookie).isNotEqualTo(first);
		assertThat(OPEN_HTTP_SESSIONS).hasSize(1);

		flow.callback(flow.approved(person(SUB, EMAIL)));
		assertThat(OPEN_HTTP_SESSIONS).isEmpty();
		for (String error : List.of("access_denied", "invented_error")) {
			flow.start().callback(Map.of("state", flow.request.get("state"), "error", error));
			assertThat(OPEN_HTTP_SESSIONS).as(error).isEmpty();
		}
	}

	@Test
	void aFailureWhenSavingIsLoggedWithoutItsMessage(CapturedOutput output) throws Exception {
		doThrow(new IllegalStateException("invented private text")).when(users).findOrCreate(any(), any());
		LoginFlow flow = new LoginFlow(port, google).start();

		assertFailed(flow, flow.callback(flow.approved(person(SUB, EMAIL))));

		assertThat(output).contains("could not be saved")
			.doesNotContain("invented private text", EMAIL);
	}

	@Test
	void nothingPrivateReachesTheLogsOrTheAddress(CapturedOutput output) throws Exception {
		LoginFlow flow = new LoginFlow(port, google).showing("invented-1").start();
		Map<String, String> approved = flow.approved(person(SUB, EMAIL));
		HttpResponse<String> returned = flow.callback(approved);
		String code = returned(returned).get("code");
		HttpResponse<String> response = flow.exchange(code, flow.verifier);
		flow.exchange(code, flow.verifier);

		assertThat(returned(returned)).containsOnlyKeys("code", "state");
		Map<String, Object> tokens = JSONObjectUtils.parse(response.body());
		assertThat(output.getAll()).doesNotContain(EMAIL, SUB, "Persona Inventada", code, approved.get("code"),
				flow.verifier, flow.state, "invented-1", google.lastIdToken, FakeGoogle.ACCESS_TOKEN,
				(String) tokens.get("accessToken"), (String) tokens.get("refreshToken"));
	}

	@Test
	void theDatabaseKeepsOnlyTheHashOfTheCode() throws Exception {
		String code = new LoginFlow(port, google).showing("invented-1").code(person(SUB, EMAIL));

		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM login_codes");
		assertThat(row).containsEntry("code_hash", FakeGoogle.sha256(code))
			.containsEntry("purpose", "LOGIN")
			.containsEntry("redirect_uri", FakeGoogle.APP)
			.containsEntry("privacy_notice_version", "invented-1")
			.containsEntry("used_at", null);
		assertThat(row.values()).doesNotContain(code);
	}

	/** By default Spring keeps the access token of Google in memory. */
	@Test
	void theTokensOfGoogleAreNotKeptInMemory() {
		assertThat(context.getBeansOfType(OAuth2AuthorizedClientService.class)).isEmpty();
		OAuth2LoginAuthenticationFilter filter = context.getBean(FilterChainProxy.class)
			.getFilterChains()
			.stream()
			.flatMap(chain -> chain.getFilters().stream())
			.filter(OAuth2LoginAuthenticationFilter.class::isInstance)
			.map(OAuth2LoginAuthenticationFilter.class::cast)
			.findFirst()
			.orElseThrow();
		assertThat(ReflectionTestUtils.getField(filter, "authorizedClientRepository").getClass().getSimpleName())
			.isEqualTo("NoAuthorizedClients");
	}

	private double unauthorizedAccounts() {
		return metrics.get("auth.rejections").tag("kind", "UNAUTHORIZED_ACCOUNT").counter().count();
	}

	private int sessionsAnswer(Phone phone) throws Exception {
		return new LoginFlow(port, google).call("GET", "/api/v1/sessions", "", phone.accessToken()).statusCode();
	}

	private void assertUnauthorized(Consumer<JWTClaimsSet.Builder> person, CapturedOutput output, String email)
			throws Exception {
		LoginFlow flow = new LoginFlow(port, google).start();
		Map<String, String> approved = flow.approved(person);
		double rejected = unauthorizedAccounts();
		long connections = databaseConnectionsTaken();

		HttpResponse<String> response = flow.callback(approved);

		// It does not wake up the database either.
		assertThat(databaseConnectionsTaken()).isEqualTo(connections);
		assertThat(returned(response)).containsExactlyInAnyOrderEntriesOf(
				Map.of("error", "unauthorized_account", "state", flow.state));
		assertThat(unauthorizedAccounts()).isEqualTo(rejected + 1);
		for (String table : List.of("users", "user_identities", "login_codes", "security_events")) {
			assertThat(count(table)).as(table).isZero();
		}
		assertThat(output).contains("Rejected UNAUTHORIZED_ACCOUNT: ")
			.doesNotContain(email, SUB, "Persona Inventada", google.lastIdToken);
	}

	private long databaseConnectionsTaken() {
		return metrics.get("hikaricp.connections.acquire").timer().count();
	}

	private String storedEmail(String sub) {
		return jdbc.queryForObject("SELECT email FROM user_identities WHERE sub = ?", String.class, sub);
	}

	private void assertRejected(HttpResponse<String> response) {
		assertThat(response.statusCode()).isEqualTo(400);
		ContractTests.assertResponseMatches(LoginFlow.EXCHANGE, response);
		assertThat(count("sessions")).isZero();
		assertThat(count("security_events")).isZero();
	}

	private static void assertUnknown(HttpResponse<String> response) {
		assertThat(response.statusCode()).isEqualTo(400);
		ContractTests.assertResponseMatches(LoginFlow.CALLBACK, response);
		assertThat(response.headers().map()).doesNotContainKey("location");
	}

	private static void assertFailed(LoginFlow flow, HttpResponse<String> response) {
		assertThat(returned(response)).containsExactlyInAnyOrderEntriesOf(
				Map.of("error", "failed", "state", flow.state));
	}

	private int count(String table) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
	}

	private static <T> List<T> together(Callable<T> action, int times) throws Exception {
		try (var threads = Executors.newFixedThreadPool(times)) {
			List<T> results = new ArrayList<>();
			for (Future<T> future : threads.invokeAll(Collections.nCopies(times, action))) {
				results.add(future.get());
			}
			return results;
		}
	}

}
