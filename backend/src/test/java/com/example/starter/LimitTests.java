package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.ByteArrayInputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import com.example.starter.LoginFlow.Phone;
import com.example.starter.auth.adapter.FakeGoogle;
import com.example.starter.auth.application.PurgeExpiredData;
import com.nimbusds.jwt.JWTClaimsSet;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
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

/** The limits of attempts and of size over HTTP, with the address that the proxy of Render writes. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "RENDER=true")
@Import({ BackendIntegrationTests.Database.class, FakeGoogle.Setup.class })
@ExtendWith(OutputCaptureExtension.class)
class LimitTests {

	private static final Consumer<JWTClaimsSet.Builder> PERSON = LoginFlow.person("100000000000000000001",
			FakeGoogle.EMAIL);

	private static final String SESSIONS = "/api/v1/sessions";

	private static final String CLIENT = "198.51.100.7";

	private static final String PROXY_HEADER = "CF-Connecting-IP";

	private final AtomicInteger clients = new AtomicInteger();

	/** It would delete closed sessions and use the database while these tests look at both. */
	@MockitoBean
	PurgeExpiredData purge;

	@LocalServerPort
	int port;

	@Autowired
	FakeGoogle google;

	@Autowired
	FakeGoogle.LimitsTime time;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	MeterRegistry metrics;

	@BeforeEach
	void startWithoutAttempts() {
		jdbc.execute("TRUNCATE users, security_events CASCADE");
		time.stop();
	}

	@AfterEach
	void resumeTime() {
		time.resume();
	}

	@Test
	void oneAddressCannotStartManyLogins() throws Exception {
		assertThat(acceptedStarts(CLIENT, 10)).isEqualTo(10);

		// The browser is waiting, so it returns to the app, which explains it.
		LoginFlow flow = from(CLIENT);
		double before = rejections("TOO_MANY_ATTEMPTS");
		HttpResponse<String> rejected = start(flow);
		assertThat(LoginFlow.returned(rejected)).isEqualTo(
				Map.of("error", "too_many_attempts", "retry_after", "60", "state", flow.state));
		assertThat(rejected.headers().map()).doesNotContainKey("set-cookie");
		assertThat(rejections("TOO_MANY_ATTEMPTS")).isEqualTo(before + 1);
		assertThat(reachesGoogle(start(from("198.51.100.8")))).isTrue();

		time.advance(Duration.ofSeconds(60));
		assertThat(acceptedStarts(CLIENT, 3)).isEqualTo(1);
	}

	@Test
	void anIpv6NetworkSharesItsLimit() throws Exception {
		for (int i = 1; i <= 10; i++) {
			assertThat(reachesGoogle(start(from("2001:db8:0:1::" + i)))).isTrue();
		}

		assertThat(reachesGoogle(start(from("2001:db8:0:1:aaaa::1")))).isFalse();
		assertThat(reachesGoogle(start(from("2001:db8:0:2::1")))).isTrue();
	}

	/** RA-03. The client writes the beginning of this header. */
	@Test
	void falseForwardedAddressesDoNotAvoidTheLimitOfTheAddress() throws Exception {
		int accepted = 0;
		for (int i = 1; i <= 20; i++) {
			LoginFlow flow = from(CLIENT).with("X-Forwarded-For", "203.0.113." + i)
				.with("True-Client-IP", "203.0.113." + i)
				.with("Forwarded", "for=203.0.113." + i);
			accepted += reachesGoogle(start(flow)) ? 1 : 0;
		}
		assertThat(accepted).isEqualTo(10);
	}

	/** RA-03. Even if every address were false. */
	@Test
	void manyAddressesDoNotAvoidTheGlobalLimit() throws Exception {
		int accepted = 0;
		for (int i = 1; i <= 70; i++) {
			accepted += reachesGoogle(start(fromAnyone().with("X-Forwarded-For", "203.0.113." + i))) ? 1 : 0;
		}
		assertThat(accepted).isEqualTo(60);
		assertThat(LoginFlow.returned(start(fromAnyone()))).containsEntry("retry_after", "10");
	}

	@Test
	void anAddressOverItsLimitDoesNotSpendTheGlobalOne() throws Exception {
		assertThat(acceptedStarts(CLIENT, 80)).isEqualTo(10);

		assertThat(reachesGoogle(start(fromAnyone()))).isTrue();
	}

	@Test
	void anAddressStartsThreeDemosPerHour() throws Exception {
		for (int i = 0; i < 3; i++) {
			assertThat(from(CLIENT).startDemo("iPhone 15").statusCode()).isEqualTo(200);
		}
		long connections = connectionsTaken();
		assertRejected(from(CLIENT).startDemo("iPhone 15"), "3600");
		assertThat(connectionsTaken()).isEqualTo(connections);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isEqualTo(3);

		time.advance(Duration.ofMinutes(59));
		assertRejected(from(CLIENT).startDemo("iPhone 15"), "60");
		time.advance(Duration.ofMinutes(1));
		assertThat(from(CLIENT).startDemo("iPhone 15").statusCode()).isEqualTo(200);
	}

	@Test
	void everyoneTogetherStartsTwentyDemosPerHour() throws Exception {
		for (int i = 0; i < 20; i++) {
			assertThat(fromAnyone().startDemo("iPhone 15").statusCode()).isEqualTo(200);
		}
		long connections = connectionsTaken();
		assertRejected(fromAnyone().startDemo("iPhone 15"), "180");
		assertThat(connectionsTaken()).isEqualTo(connections);
	}

	@Test
	void theFormatIsCheckedBeforeCounting() throws Exception {
		// More than the largest limit by address, which is the one of refresh.
		for (int i = 0; i < 31; i++) {
			assertThat(from(CLIENT).get(LoginFlow.START, Map.of("state", "x")).statusCode()).isEqualTo(400);
			assertThat(from(CLIENT).exchange("{}").statusCode()).isEqualTo(400);
			assertThat(refresh(from(CLIENT), "invented").statusCode()).isEqualTo(400);
			assertThat(from(CLIENT).startDemo("").statusCode()).isEqualTo(400);
		}

		assertThat(start(from(CLIENT)).statusCode()).isEqualTo(302);
		assertThat(from(CLIENT).exchange(FakeGoogle.random(), FakeGoogle.random()).statusCode()).isEqualTo(400);
		assertThat(refresh(from(CLIENT), unknownToken()).statusCode()).isEqualTo(401);
		assertThat(from(CLIENT).startDemo("iPhone 15").statusCode()).isEqualTo(200);
	}

	@Test
	void aRejectedExchangeNeitherUsesTheCodeNorTheDatabase() throws Exception {
		LoginFlow flow = from(CLIENT);
		String code = flow.code(PERSON);
		for (int i = 0; i < 10; i++) {
			assertThat(from(CLIENT).exchange(FakeGoogle.random(), flow.verifier).statusCode()).isEqualTo(400);
		}
		long connections = connectionsTaken();

		assertRejected(flow.exchange(code, flow.verifier), "60");

		assertThat(connectionsTaken()).isEqualTo(connections);
		time.advance(Duration.ofSeconds(60));
		assertThat(flow.exchange(code, flow.verifier).statusCode()).isEqualTo(200);
	}

	@Test
	void refreshesAreLimitedBeforeUsingTheDatabase() throws Exception {
		for (int i = 0; i < 30; i++) {
			assertThat(refresh(from(CLIENT), unknownToken()).statusCode()).isEqualTo(401);
		}
		long connections = connectionsTaken();
		assertRejected(refresh(from(CLIENT), unknownToken()), "20");
		assertThat(connectionsTaken()).isEqualTo(connections);

		for (int i = 0; i < 90; i++) {
			assertThat(refresh(fromAnyone(), unknownToken()).statusCode()).isEqualTo(401);
		}
		connections = connectionsTaken();
		assertRejected(refresh(fromAnyone(), unknownToken()), "5");
		assertThat(connectionsTaken()).isEqualTo(connections);
	}

	@Test
	void aSessionCannotRefreshManyTimesFromManyAddresses() throws Exception {
		Phone phone = refreshed(signIn(), 10);

		assertRejected(refresh(fromAnyone(), phone.refreshToken()), "60");

		// The token was not used, so the app can try again.
		time.advance(Duration.ofSeconds(60));
		assertThat(refresh(fromAnyone(), phone.refreshToken()).statusCode()).isEqualTo(200);
	}

	@Test
	void aReusedTokenClosesTheSessionEvenOverTheLimit() throws Exception {
		Phone stolen = signIn();
		Phone last = refreshed(stolen, 10);
		assertThat(refresh(fromAnyone(), last.refreshToken()).statusCode()).isEqualTo(429);

		assertThat(refresh(fromAnyone(), stolen.refreshToken()).statusCode()).isEqualTo(401);

		assertThat(jdbc.queryForObject("SELECT revocation_reason FROM sessions", String.class))
			.isEqualTo("REFRESH_REUSE");
		assertThat(refresh(fromAnyone(), last.refreshToken()).statusCode()).isEqualTo(401);
	}

	/** Otherwise whoever steals a token could keep the owner from closing that session. */
	@Test
	void aSessionOverItsLimitDoesNotStopTheOthersOfTheUser() throws Exception {
		Phone stolen = signIn();
		Phone owner = signIn();
		for (int i = 0; i < 60; i++) {
			assertThat(fromAnyone().call("GET", SESSIONS, "", stolen.accessToken()).statusCode()).isEqualTo(200);
		}
		long connections = connectionsTaken();
		assertRejected(fromAnyone().call("GET", SESSIONS, "", stolen.accessToken()), "1");
		assertThat(connectionsTaken()).isEqualTo(connections);

		assertThat(fromAnyone().call("DELETE", SESSIONS + "/" + stolen.session(), "", owner.accessToken()).statusCode())
			.isEqualTo(204);
	}

	@Test
	void aSessionAsksForFiveReauthentications() throws Exception {
		Phone phone = signIn();
		Phone other = signIn();
		for (int i = 0; i < 5; i++) {
			assertThat(askToReauthenticate(phone).statusCode()).isEqualTo(200);
		}
		long connections = connectionsTaken();
		assertRejected(askToReauthenticate(phone), "120");
		assertThat(connectionsTaken()).isEqualTo(connections);
		assertThat(askToReauthenticate(other).statusCode()).isEqualTo(200);

		time.advance(Duration.ofSeconds(120));
		assertThat(askToReauthenticate(phone).statusCode()).isEqualTo(200);
	}

	/** Public, so it is limited before using the database, and apart from the login. */
	@Test
	void oneAddressCannotOpenManyReauthentications() throws Exception {
		Map<String, String> unknown = Map.of("request_id", FakeGoogle.random());
		assertThat(acceptedStarts(CLIENT, 11)).isEqualTo(10);
		for (int i = 0; i < 10; i++) {
			assertThat(from(CLIENT).get(LoginFlow.REAUTH_START, unknown).statusCode()).isEqualTo(400);
		}
		long connections = connectionsTaken();
		assertRejected(from(CLIENT).get(LoginFlow.REAUTH_START, unknown), "60");
		assertThat(connectionsTaken()).isEqualTo(connections);

		int answered = 0;
		for (int i = 0; i < 60; i++) {
			answered += fromAnyone().get(LoginFlow.REAUTH_START, unknown).statusCode() == 400 ? 1 : 0;
		}
		assertThat(answered).as("the global limit").isEqualTo(50);
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void aBodyOfMoreThanFourKilobytesIsRejected(boolean withLength) throws Exception {
		Phone phone = signIn();
		String body = LoginFlow.refreshBody(phone.refreshToken());
		String largest = body + " ".repeat(4096 - body.length());

		HttpResponse<String> rejected = send(largest + " ", withLength);
		assertThat(rejected.statusCode()).isEqualTo(413);
		ContractTests.assertResponseMatches(LoginFlow.REFRESH, rejected);

		// Rejected before using the token.
		assertThat(send(largest, withLength).statusCode()).isEqualTo(200);
	}

	/** The connection stays open, so an answer proves that the rest was not awaited. */
	@ParameterizedTest
	@ValueSource(strings = { LoginFlow.EXCHANGE, LoginFlow.REFRESH, LoginFlow.DEMO, LoginFlow.REAUTH,
			LoginFlow.REAUTH_EXCHANGE })
	void theRestOfALargeBodyIsNotAwaited(String path) throws Exception {
		assertThat(statusOf(path, "Transfer-Encoding: chunked", "2000\r\n" + "x".repeat(5000))).contains(" 413");
		assertThat(statusOf(path, "Content-Length: 1000000", "x")).contains(" 413");
	}

	@Test
	void aFalseLengthOrACutBodyIsAMistakeOfTheClient() throws Exception {
		// Only the declared part is read.
		assertThat(statusOf(LoginFlow.REFRESH, "Content-Length: 10", "x".repeat(5000))).contains(" 400");
		assertThat(statusOf(LoginFlow.REFRESH, "Transfer-Encoding: chunked", "invented\r\n")).contains(" 400");
	}

	/** Whoever decides them: a filter, Spring Security or a controller. Nothing says who sent them. */
	@Test
	void everyRejectionIsCountedByItsKind(CapturedOutput output) throws Exception {
		Phone phone = signIn();
		Phone demo = Phone.of(fromAnyone().startDemo("iPhone 15"));
		String unknown = unknownToken();
		String code = FakeGoogle.random();

		assertCounts("LOGIN", 400, () -> fromAnyone().exchange(code, code));
		assertCounts("LOGIN", 400, () -> fromAnyone().callback(Map.of("state", code, "code", code)));
		assertCounts("REFRESH", 401, () -> refresh(fromAnyone(), unknown));
		assertCounts("REFRESH", 400, () -> refresh(fromAnyone(), "invented"));
		assertCounts("REAUTHENTICATION", 400,
				() -> fromAnyone().get(LoginFlow.REAUTH_START, Map.of("request_id", code)));
		assertCounts("REAUTHENTICATION", 400, () -> fromAnyone().exchangeReauthentication(phone, code, code));
		assertCounts("UNAUTHENTICATED", 401, () -> fromAnyone().call("GET", SESSIONS, "", null));
		assertCounts("UNAUTHENTICATED", 401, () -> fromAnyone().call("GET", SESSIONS, "", "invented"));
		assertCounts("FORBIDDEN", 403, () -> fromAnyone().deleteAccount(demo, null));
		for (int i = 0; i < 30; i++) {
			refresh(from(CLIENT), unknown);
		}
		await().untilAsserted(() -> assertThat(rejections("REFRESH")).isGreaterThanOrEqualTo(32));
		assertCounts("TOO_MANY_ATTEMPTS", 429, () -> refresh(from(CLIENT), unknown));
	}

	/** They return to the app with a 302, so the status says nothing. */
	@Test
	void whatIsRejectedOnTheWayBackFromGoogleAlsoCounts() throws Exception {
		Phone phone = signIn();
		assertCounts("OTHER_ACCOUNT", 302, () -> comesBack(phone,
				LoginFlow.person("100000000000000000002", FakeGoogle.OTHER_EMAIL)));
		assertCounts("REAUTHENTICATION", 302, () -> comesBack(phone,
				PERSON.andThen(claims -> claims.issueTime(Date.from(Instant.now().minusSeconds(400))))));
		assertCounts("GOOGLE_FAILURE", 302,
				() -> comesBack(phone, PERSON.andThen(claims -> claims.claim("nonce", "of-another-login"))));
		assertCounts("UNAUTHORIZED_ACCOUNT", 302, () -> {
			LoginFlow flow = fromAnyone().start();
			return flow.callback(flow.approved(LoginFlow.person("100000000000000000003", "ajena_inventada@gmail.com")));
		});
		LoginFlow flow = fromAnyone().start();
		double before = totalRejections();
		flow.callback(Map.of("state", flow.request.get("state"), "error", "access_denied"));
		assertThat(totalRejections()).as("a cancelled login rejects nobody").isEqualTo(before);
	}

	private HttpResponse<String> comesBack(Phone phone, Consumer<JWTClaimsSet.Builder> person) throws Exception {
		LoginFlow flow = fromAnyone();
		return flow.openReauthentication(flow.requestReauthentication(phone)).callback(flow.approved(person));
	}

	@Test
	void theLinesOfTheRejectionsSayNothingAboutThePerson(CapturedOutput output) throws Exception {
		Phone phone = signIn();
		Phone demo = Phone.of(fromAnyone().startDemo("iPhone 15"));
		String unknown = unknownToken();
		String code = FakeGoogle.random();
		refresh(fromAnyone(), unknown);
		fromAnyone().exchange(code, code);
		fromAnyone().call("GET", SESSIONS, "", "invented");
		fromAnyone().deleteAccount(demo, null);

		assertThat(output.getAll()).contains("Rejected REFRESH: ")
			.doesNotContain(unknown, code, phone.accessToken(), demo.accessToken(), phone.user().toString(),
					phone.session().toString(), demo.user().toString());
	}

	private void assertCounts(String kind, int status, Callable<HttpResponse<String>> request) throws Exception {
		double before = totalRejections();
		double beforeKind = rejections(kind);
		assertThat(request.call().statusCode()).isEqualTo(status);
		// The counter changes after the answer leaves.
		await().untilAsserted(() -> assertThat(rejections(kind)).isEqualTo(beforeKind + 1));
		assertThat(totalRejections()).isEqualTo(before + 1);
	}

	private double totalRejections() {
		return metrics.get("auth.rejections").counters().stream().mapToDouble(Counter::count).sum();
	}

	@Test
	void noAddressReachesTheLogs(CapturedOutput output) throws Exception {
		acceptedStarts(CLIENT, 12);
		refresh(from(CLIENT), unknownToken());
		send("x".repeat(5000), false);

		assertThat(output.getAll()).doesNotContain(CLIENT);
	}

	private LoginFlow from(String address) {
		return new LoginFlow(port, google).with(PROXY_HEADER, address);
	}

	private LoginFlow fromAnyone() {
		return from("192.0.2." + clients.incrementAndGet());
	}

	private Phone signIn() throws Exception {
		return fromAnyone().signIn(PERSON, "iPhone 15");
	}

	private Phone refreshed(Phone phone, int times) throws Exception {
		Phone last = phone;
		for (int i = 0; i < times; i++) {
			last = Phone.of(refresh(fromAnyone(), last.refreshToken()));
		}
		return last;
	}

	private int acceptedStarts(String address, int times) throws Exception {
		int accepted = 0;
		for (int i = 0; i < times; i++) {
			accepted += reachesGoogle(start(from(address))) ? 1 : 0;
		}
		return accepted;
	}

	/** Over the limit, the start also redirects, but to the app. */
	private static boolean reachesGoogle(HttpResponse<String> response) {
		assertThat(response.statusCode()).isEqualTo(302);
		return !LoginFlow.location(response).startsWith(FakeGoogle.APP);
	}

	private double rejections(String kind) {
		return metrics.get("auth.rejections").tag("kind", kind).counter().count();
	}

	private static HttpResponse<String> start(LoginFlow flow) throws Exception {
		return flow.get(LoginFlow.START, flow.startParameters());
	}

	private static HttpResponse<String> refresh(LoginFlow flow, String token) throws Exception {
		return flow.post(LoginFlow.REFRESH, LoginFlow.refreshBody(token), null);
	}

	private HttpResponse<String> askToReauthenticate(Phone phone) throws Exception {
		LoginFlow flow = fromAnyone();
		return flow.post(LoginFlow.REAUTH, flow.reauthenticationBody(), phone.accessToken());
	}

	private static String unknownToken() {
		return "app_rt_" + FakeGoogle.random();
	}

	private static void assertRejected(HttpResponse<String> response, String retryAfter) {
		assertThat(response.statusCode()).isEqualTo(429);
		assertThat(response.headers().allValues("Retry-After")).containsExactly(retryAfter);
		ContractTests.assertResponseMatches(response.request().uri().getPath(), response);
	}

	private HttpResponse<String> send(String body, boolean withLength) throws Exception {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + LoginFlow.REFRESH))
			.version(HttpClient.Version.HTTP_1_1)
			.header("Content-Type", "application/json")
			.POST(withLength ? BodyPublishers.ofByteArray(bytes)
					: BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes)))
			.build();
		try (HttpClient client = HttpClient.newHttpClient()) {
			return client.send(request, HttpResponse.BodyHandlers.ofString());
		}
	}

	/** The first line of the answer to a body that HttpClient would not send. */
	private String statusOf(String path, String header, String body) throws Exception {
		try (Socket socket = new Socket("localhost", port)) {
			socket.setSoTimeout(5000);
			socket.getOutputStream()
				.write(String.join("\r\n", List.of("POST " + path + " HTTP/1.1", "Host: localhost",
						"Content-Type: application/json", header, "", body))
					.getBytes(StandardCharsets.US_ASCII));
			byte[] answer = socket.getInputStream().readNBytes(16);
			return new String(answer, StandardCharsets.US_ASCII);
		}
	}

	private long connectionsTaken() {
		return metrics.get("hikaricp.connections.acquire").timer().count();
	}

}
