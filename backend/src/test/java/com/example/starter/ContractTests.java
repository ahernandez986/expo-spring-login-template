package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.Request;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import com.example.apiprobe.ApiProbe;
import com.example.starter.auth.adapter.FakeGoogle;
import com.example.starter.auth.application.AccessTokenSigner;
import com.example.starter.auth.domain.AccessTokenClaims;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import io.swagger.v3.parser.OpenAPIV3Parser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.server.PathContainer;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping;
import org.springframework.web.util.pattern.PathPatternParser;

/** Compares the running API with api/openapi.yaml, in both directions. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ BackendIntegrationTests.Database.class, ApiProbe.class, FakeGoogle.Setup.class })
@ExtendWith(OutputCaptureExtension.class)
class ContractTests {

	private static final Path CONTRACT = Path.of("../api/openapi.yaml");

	/**
	 * A successful request for every operation, with only what the contract requires. A new operation
	 * fails the tests until it has one. The parts of a login work once, so each request is new.
	 */
	private Map<String, Callable<Example>> examples() {
		Map<String, Callable<Example>> examples = new HashMap<>(Map.of("GET /actuator/health",
			() -> new Example("GET", "/actuator/health", ""), "GET /.well-known/jwks.json",
			() -> new Example("GET", "/.well-known/jwks.json", ""), "GET " + LoginFlow.START, () -> {
				LoginFlow flow = new LoginFlow(port, google);
				return new Example("GET", LoginFlow.START + "?" + LoginFlow.query(flow.startParameters()), "");
			}, "GET " + LoginFlow.CALLBACK, () -> {
				LoginFlow flow = new LoginFlow(port, google).start();
				return new Example("GET", LoginFlow.CALLBACK + "?" + LoginFlow.query(flow.approved(PERSON)), "",
						flow.cookie);
			}, "POST " + LoginFlow.EXCHANGE, () -> {
				LoginFlow flow = new LoginFlow(port, google);
				return new Example("POST", LoginFlow.EXCHANGE,
						LoginFlow.body(flow.code(PERSON), flow.verifier, "iPhone 15"));
			}, "POST " + LoginFlow.REFRESH,
			() -> new Example("POST", LoginFlow.REFRESH, LoginFlow.refreshBody(phone().refreshToken())),
			"POST /api/v1/auth/logout", () -> new Example("POST", "/api/v1/auth/logout", phone()),
			"GET /api/v1/sessions", () -> new Example("GET", "/api/v1/sessions", phone()),
			"DELETE /api/v1/sessions/{id}",
			() -> new Example("DELETE", "/api/v1/sessions/" + phone().session(), phone()),
			"POST /api/v1/sessions/revoke-others",
			() -> new Example("POST", "/api/v1/sessions/revoke-others", phone())));
		examples.put("GET /api/v1/security-events", () -> new Example("GET", "/api/v1/security-events", phone()));
		examples.put("GET /api/v1/privacy-notice", () -> new Example("GET", "/api/v1/privacy-notice", ""));
		examples.put("GET /api/v1/me", () -> new Example("GET", "/api/v1/me", phone()));
		examples.put("POST /api/v1/me/privacy-acceptance", () -> new Example("POST", "/api/v1/me/privacy-acceptance",
				"{\"version\":\"" + LoginFlow.NOTICE + "\"}", "", phone().accessToken()));
		examples.put("POST " + LoginFlow.DEMO,
				() -> new Example("POST", LoginFlow.DEMO, "{\"deviceName\":\"iPhone 15\"}"));
		examples.put("POST " + LoginFlow.REAUTH, () -> new Example("POST", LoginFlow.REAUTH,
				new LoginFlow(port, google).reauthenticationBody(), "", phone().accessToken()));
		examples.put("GET " + LoginFlow.REAUTH_START, () -> new Example("GET", LoginFlow.REAUTH_START + "?request_id="
				+ new LoginFlow(port, google).requestReauthentication(phone()), ""));
		examples.put("POST " + LoginFlow.REAUTH_EXCHANGE, () -> {
			LoginFlow flow = new LoginFlow(port, google);
			LoginFlow.Phone phone = phone();
			return new Example("POST", LoginFlow.REAUTH_EXCHANGE, "{\"code\":\"%s\",\"codeVerifier\":\"%s\"}"
				.formatted(flow.reauthenticationCode(phone, PERSON), flow.verifier), "", phone.accessToken());
		});
		examples.put("DELETE " + LoginFlow.ME, () -> {
			LoginFlow.Phone phone = phone();
			return new Example("DELETE", LoginFlow.ME, "", "", phone.accessToken(),
					Map.of(LoginFlow.PERMISSION, new LoginFlow(port, google).permission(phone, PERSON)));
		});
		return examples;
	}

	private LoginFlow.Phone phone() throws Exception {
		return new LoginFlow(port, google).signIn(PERSON, "iPhone 15");
	}

	private static final Consumer<JWTClaimsSet.Builder> PERSON = LoginFlow.person("100000000000000000001",
			FakeGoogle.EMAIL);

	/** Operations that answer with a redirect. */
	private static final Set<String> REDIRECTS = Set.of("GET " + LoginFlow.START, "GET " + LoginFlow.CALLBACK,
			"GET " + LoginFlow.REAUTH_START);

	/** Operations that a filter of Spring Security answers, so they are not in the list of routes. */
	private static final Set<String> FILTERS = Set.of("GET " + LoginFlow.CALLBACK);

	/**
	 * Operations of the contract that no task has built yet. Remove each one in the task that builds
	 * it; the tests fail if it stays.
	 */
	private static final Set<String> NOT_BUILT = Set.of();

	/** Routes that clients do not use. */
	private static final Set<String> INTERNAL_ROUTES = Set.of("ANY /error", "GET /actuator",
			"GET /actuator/health/**");

	private static final Set<String> PROBE_ROUTES = Set.of("GET /probe/failure", "GET /probe/denied",
			"POST /probe/input");

	/** The only routes that answer without an access token, and what they say to an empty request. */
	private static final Map<String, Integer> PUBLIC_ROUTES = Map.of("GET /actuator/health", 200,
			"GET /actuator/health/liveness", 200, "GET /.well-known/jwks.json", 200, "GET /api/v1/privacy-notice", 200, "GET " + LoginFlow.START, 400,
			"GET " + LoginFlow.CALLBACK, 400, "POST " + LoginFlow.EXCHANGE, 400, "POST " + LoginFlow.REFRESH, 400,
			"POST " + LoginFlow.DEMO, 400, "GET " + LoginFlow.REAUTH_START, 400);

	private record Example(String method, String path, String body, String cookie, String token,
			Map<String, String> headers) {

		Example(String method, String path, String body, String cookie, String token) {
			this(method, path, body, cookie, token, Map.of());
		}

		Example(String method, String path, String body) {
			this(method, path, body, "", null);
		}

		Example(String method, String path, String body, String cookie) {
			this(method, path, body, cookie, null);
		}

		Example(String method, String path, LoginFlow.Phone phone) {
			this(method, path, "", "", phone.accessToken());
		}

	}

	private final OpenApiInteractionValidator validator = validator();

	private String lastBody;

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	ApiProbe probe;

	@Autowired
	AccessTokenSigner signer;

	@Autowired
	FakeGoogle google;

	@Test
	void routesAndContractDescribeTheSameOperations() {
		Set<String> undocumented = routes();
		undocumented.removeAll(operations());
		Set<String> missing = operations();
		missing.removeAll(routes());
		assertThat(missing).as("operations that a filter answers").containsAll(FILTERS);
		missing.removeAll(FILTERS);

		assertThat(missing).as("operations without a route").isEqualTo(NOT_BUILT);
		// The probe routes prove that an undocumented route is detected.
		undocumented.removeAll(INTERNAL_ROUTES);
		assertThat(undocumented).containsExactlyInAnyOrderElementsOf(PROBE_ROUTES);
		assertThat(context.getBeansOfType(RouterFunction.class)).as("routes this test cannot list").isEmpty();
	}

	/**
	 * Filters, such as the Google callback, answer without a route that the previous test can list.
	 * The token is valid because accepting 401 would hide a built route.
	 */
	@Test
	void operationsNotBuiltDoNotAnswer() throws Exception {
		for (String operation : NOT_BUILT) {
			String[] parts = operation.split(" ");

			assertThat(send(new Example(parts[0], concrete(parts[1]), ""), "*/*", token()).statusCode()).as(operation).isIn(404, 405);
		}
	}

	@Test
	void everyRouteNeedsATokenExceptAClosedList() throws Exception {
		Set<String> routes = routes();
		routes.addAll(NOT_BUILT);
		routes.addAll(List.of("GET /missing", "GET /actuator/env", "GET /actuator/health/readiness",
				"POST /actuator/health", "POST /.well-known/jwks.json", "GET /.well-known/jwks.json/", "GET /login", "POST /login",
				"GET /logout", "POST /logout"));
		routes.addAll(List.of("POST " + LoginFlow.START, "POST " + LoginFlow.CALLBACK, "GET " + LoginFlow.CALLBACK + "/",
				"GET " + LoginFlow.EXCHANGE, "GET " + LoginFlow.REFRESH, "GET " + LoginFlow.DEMO, "GET /oauth2/authorization/google", "GET /login/oauth2/code/google"));
		routes.removeAll(PUBLIC_ROUTES.keySet());
		assertThat(routes).contains("ANY /error", "GET /actuator", "GET /actuator/health/**", "GET /probe/failure");

		// Past our tolerance of 30 seconds, but within the 60 that Spring Security allows by default.
		String expired = token(Instant.now().minus(Duration.ofMinutes(15)).minusSeconds(40));
		for (String route : routes) {
			String[] parts = route.split(" ");
			Example example = new Example(parts[0].equals("ANY") ? "GET" : parts[0], concrete(parts[1]), "");

			for (String token : Arrays.asList(null, "invented", token() + "x", expired)) {
				HttpResponse<String> response = send(example, "*/*", token);

				assertThat(response.statusCode()).as(route).isEqualTo(401);
				assertThat(response.headers().allValues("WWW-Authenticate")).containsExactly("Bearer");
				assertThat(response.headers().map()).doesNotContainKey("set-cookie");
				assertThat(errors(validator.validateResponse("/api/v1/me", Request.Method.GET, simple(response))))
					.isEmpty();
			}
		}
		for (var route : PUBLIC_ROUTES.entrySet()) {
			String[] parts = route.getKey().split(" ");
			// An app whose token expired can still sign in.
			for (String token : Arrays.asList(null, expired)) {
				assertThat(send(new Example(parts[0], parts[1], ""), "*/*", token).statusCode()).as(route.getKey())
					.isEqualTo(route.getValue());
			}
		}
	}

	/** Browsers send cookies on their own; ignoring them is what makes CSRF protection unnecessary. */
	@Test
	void aTokenInTheUrlOrACookieIsIgnored() throws Exception {
		assertThat(send(new Example("GET", "/missing?access_token=" + token(), ""), "*/*").statusCode()).isEqualTo(401);
		for (String name : List.of("access_token", "Authorization", "JSESSIONID")) {
			HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/probe/input"))
				.header("Cookie", name + "=" + token())
				.POST(BodyPublishers.noBody())
				.build();
			try (HttpClient client = HttpClient.newHttpClient()) {
				assertThat(client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).as(name).isEqualTo(401);
			}
		}
		assertThat(send(new Example("GET", "/missing", ""), "*/*", token()).headers().map()).doesNotContainKey("set-cookie");
	}

	@Test
	void thePublishedKeysArePublicAndVerifyTheTokens() throws Exception {
		JWKSet published = JWKSet.parse(send(examples().get("GET /.well-known/jwks.json").call(), "*/*").body());

		assertThat(published.getKeys()).isNotEmpty().noneMatch(JWK::isPrivate);
		SignedJWT token = SignedJWT.parse(token());
		assertThat(token.verify(new ECDSAVerifier(published.getKeyByKeyId(token.getHeader().getKeyID()).toECKey())))
			.isTrue();
	}

	@Test
	void everyOperationAnswersAsTheContractSays() throws Exception {
		Set<String> built = operations();
		built.removeAll(NOT_BUILT);
		assertThat(examples().keySet()).isEqualTo(built);

		for (var entry : examples().entrySet()) {
			String[] operation = entry.getKey().split(" ");
			boolean redirects = REDIRECTS.contains(entry.getKey());
			// Only a browser opens the redirects, and they have no JSON.
			for (String accept : redirects ? List.of("*/*") : List.of("*/*", "application/json")) {
				Example example = entry.getValue().call();
				assertThat(example.method()).isEqualTo(operation[0]);
				assertThat(PathPatternParser.defaultInstance.parse(operation[1])
					.matches(PathContainer.parsePath(URI.create(example.path()).getPath()))).as(entry.getKey()).isTrue();

				HttpResponse<String> response = send(example, accept);

				if (redirects) {
					assertThat(response.statusCode()).as(entry.getKey()).isEqualTo(302);
				}
				else {
					assertThat(response.statusCode()).as(entry.getKey()).isBetween(200, 299);
				}
				assertMatchesContract(response);
				if (response.statusCode() == 204) {
					// Without a body there is no format to ask for.
					break;
				}
			}
		}
	}

	@Test
	void unavailableHealthMatchesTheContractWithoutDetails() throws Exception {
		probe.down.set(true);
		try {
			HttpResponse<String> response = send(new Example("GET", "/actuator/health", ""), "*/*");

			assertThat(response.statusCode()).isEqualTo(503);
			assertThat(response.body()).contains("DOWN").doesNotContain(ApiProbe.PRIVATE_TEXT);
			assertMatchesContract(response);
		}
		finally {
			probe.down.set(false);
		}
	}

	@ParameterizedTest
	@CsvSource({ "403, GET, /probe/denied, ''", //
			"404, GET, /missing, ''", //
			"404, GET, /actuator/env, ''", //
			"404, GET, /error, ''", //
			"405, POST, /actuator/health, ''", //
			"400, POST, /probe/input, '{\"number\": \"invented private text\"}'", //
			"400, POST, /probe/input, '{'", //
			"500, GET, /probe/failure, ''" })
	void errorsAreProblemDetailsWithoutPrivateText(int status, String method, String path, String body)
			throws Exception {
		for (String accept : List.of("*/*", "application/json", "text/html")) {
			HttpResponse<String> response = send(new Example(method, path, body), accept, token());

			assertThat(response.statusCode()).isEqualTo(status);
			assertThat(response.headers().firstValue("Content-Type")).hasValue("application/problem+json");
			assertThat(response.body()).contains("\"status\":" + status).doesNotContain(ApiProbe.PRIVATE_TEXT, "Exception");
			// Every operation shares the same error response, so any of them can validate it.
			assertThat(errors(validator.validateResponse("/actuator/health", Request.Method.GET, simple(response))))
				.isEmpty();
		}
	}

	@Test
	void unexpectedErrorsAreLoggedWithoutTheirMessages(CapturedOutput output) throws Exception {
		send(new Example("GET", "/probe/failure", ""), "*/*", token());

		assertThat(output).contains("java.lang.IllegalStateException", "java.lang.IllegalArgumentException",
				"ApiProbe.fail")
			.doesNotContain(ApiProbe.PRIVATE_TEXT);
	}

	@ParameterizedTest
	@CsvSource({ "200, application/vnd.spring-boot.actuator.v3+json, {}",
			"200, application/vnd.spring-boot.actuator.v3+json, '{\"status\": \"INVENTED\", \"groups\": []}'",
			"200, application/vnd.spring-boot.actuator.v3+json, '{\"status\": \"UP\", \"groups\": [], \"undocumented\": 1}'",
			"200, text/plain, '{\"status\": \"UP\", \"groups\": []}'", //
			"500, application/json, '{\"title\": \"Error\", \"status\": 500}'",
			"500, application/problem+json, '{\"status\": 500}'" })
	void responsesThatBreakTheContractAreDetected(int status, String contentType, String body) {
		SimpleResponse response = SimpleResponse.Builder.status(status)
			.withContentType(contentType)
			.withBody(body)
			.build();

		assertThat(errors(validator.validateResponse("/actuator/health", Request.Method.GET, response))).isNotEmpty();
	}

	/** For the errors that need an invalid request, which the contract would reject. */
	static void assertResponseMatches(String path, HttpResponse<String> response) {
		assertResponseMatches(path, response.request().method(), response);
	}

	/** For an answer that several operations share. */
	static void assertResponseMatches(String path, String method, HttpResponse<String> response) {
		assertThat(errors(validator().validateResponse(path, Request.Method.valueOf(method), simple(response)))).isEmpty();
	}

	private static OpenApiInteractionValidator validator() {
		try {
			return OpenApiInteractionValidator.createForInlineApiSpecification(Files.readString(CONTRACT)).build();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static Set<String> operations() {
		Set<String> operations = new TreeSet<>();
		new OpenAPIV3Parser().read(CONTRACT.toString())
			.getPaths()
			.forEach((path, item) -> item.readOperationsMap()
				.keySet()
				.forEach(method -> operations.add(method + " " + path)));
		return operations;
	}

	private Set<String> routes() {
		Set<String> routes = new TreeSet<>();
		for (var mapping : context.getBeansOfType(RequestMappingInfoHandlerMapping.class).values()) {
			for (RequestMappingInfo info : mapping.getHandlerMethods().keySet()) {
				Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
				for (String path : info.getPatternValues()) {
					if (methods.isEmpty()) {
						routes.add("ANY " + path);
					}
					methods.forEach(method -> routes.add(method + " " + path));
				}
			}
		}
		return routes;
	}

	private String token() {
		return token(Instant.now());
	}

	private String token(Instant issuedAt) {
		return signer.sign(AccessTokenClaims.forUser(UUID.randomUUID(), UUID.randomUUID(), LoginFlow.NOTICE, issuedAt.plusSeconds(86_400), issuedAt));
	}

	private static String concrete(String path) {
		return path.replace("{id}", "00000000-0000-0000-0000-000000000000").replace("/**", "/other");
	}

	private HttpResponse<String> send(Example example, String accept) throws Exception {
		return send(example, accept, example.token());
	}

	private HttpResponse<String> send(Example example, String accept, String token) throws Exception {
		lastBody = example.body();
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + example.path()))
			.header("Accept", accept);
		if (token != null) {
			request.header("Authorization", "Bearer " + token);
		}
		if (!example.cookie().isEmpty()) {
			request.header("Cookie", example.cookie());
		}
		example.headers().forEach(request::header);
		if (example.body().isEmpty()) {
			request.method(example.method(), BodyPublishers.noBody());
		}
		else {
			request.header("Content-Type", "application/json")
				.method(example.method(), BodyPublishers.ofString(example.body()));
		}
		try (HttpClient client = HttpClient.newHttpClient()) {
			return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
		}
	}

	private void assertMatchesContract(HttpResponse<String> response) {
		HttpRequest request = response.request();
		SimpleRequest.Builder sent = new SimpleRequest.Builder(request.method(), request.uri().getPath());
		request.headers().map().forEach(sent::withHeader);
		if (request.uri().getRawQuery() != null) {
			FakeGoogle.parameters(request.uri().getRawQuery()).forEach(sent::withQueryParam);
		}
		if (request.method().equals("POST")) {
			sent.withBody(lastBody);
		}
		assertThat(errors(validator.validate(sent.build(), simple(response)))).isEmpty();
	}

	private static SimpleResponse simple(HttpResponse<String> response) {
		SimpleResponse.Builder builder = SimpleResponse.Builder.status(response.statusCode()).withBody(response.body());
		response.headers().map().forEach(builder::withHeader);
		return builder.build();
	}

	private static List<ValidationReport.Message> errors(ValidationReport report) {
		return report.getMessages()
			.stream()
			.filter(message -> message.getLevel() == ValidationReport.Level.ERROR)
			.toList();
	}

}
