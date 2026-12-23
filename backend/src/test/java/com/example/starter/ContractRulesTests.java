package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.Request.Method;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Checks the security rules of api/openapi.yaml itself, without the application. */
class ContractRulesTests {

	private static final Set<String> PUBLIC_OPERATIONS = Set.of("GET /actuator/health", "GET /.well-known/jwks.json",
			"GET /api/v1/auth/google/start", "GET /api/v1/auth/google/callback", "POST /api/v1/auth/exchange",
			"POST /api/v1/auth/refresh", "GET /api/v1/auth/reauth/start",
			"GET /api/v1/privacy-notice");

	/** URLs reach logs and the browser history, so none of these is a token. */
	private static final Set<String> URL_PARAMETERS = Set.of("redirect_uri", "state", "code_challenge",
			"code_challenge_method", "privacy_notice_version", "request_id", "code", "error", "id");

	private static final String PROBLEM = "application/problem+json";

	/** 43 characters, like 32 random bytes in base64url. */
	private static final String RANDOM = "x".repeat(43);

	private static final String TOKENS = """
			{"accessToken": "invented", "expiresIn": 900, "refreshToken": "%s"}""".formatted("app_rt_" + RANDOM);

	private static final String ME = """
			{"name": "Persona Inventada", "email": "persona_inventada@gmail.com"}""";

	private static final String KEY = """
			{"kty": "EC", "crv": "P-256", "x": "%1$s", "y": "%1$s", "kid": "one", "use": "sig", "alg": "ES256"}"""
		.formatted(RANDOM);

	private final String contract = read();

	private final OpenApiInteractionValidator validator = OpenApiInteractionValidator
		.createForInlineApiSpecification(contract)
		.build();

	@Test
	void theContractFollowsTheRules() {
		assertThat(violations(contract)).isEmpty();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			operationId: getMe                 | operationId: getMe\\n      security: []              | GET /api/v1/me is public
			operationId: getMe                 | operationId: getMe\\n      security: [{}]            | GET /api/v1/me is public
			operationId: getMe                 | operationId: getMe\\n      security: [{accessToken: []}, {}] | GET /api/v1/me is public
			security:\\n  - accessToken: []\\n |                                                      | GET /api/v1/me is public
			401':                              | 402':                                                | GET /api/v1/me does not declare 401
			429':                              | 428':                                                | GET /api/v1/me does not declare 429
			name: request_id                   | name: access_token                                   | access_token in a URL
			WWW-Authenticate:\\n          required: true | WWW-Authenticate:\\n          required: false | 401 without WWW-Authenticate
			Retry-After:                       | Retry-Later:                                         | 429 without Retry-After
			application/problem+json:          | application/json:                                    | is not Problem Details
			""")
	void brokenRulesAreDetected(String original, String replacement, String violation) {
		String from = original.replace("\\n", "\n");
		String broken = contract.replace(from, replacement == null ? "" : replacement.replace("\\n", "\n"));

		assertThat(broken).isNotEqualTo(contract);
		assertThat(violations(broken)).anyMatch(found -> found.contains(violation));
	}

	@Test
	void validResponsesAreAccepted() {
		assertThat(errors("/api/v1/auth/exchange", Method.POST, tokens(TOKENS).build())).isEmpty();
		assertThat(errors("/.well-known/jwks.json", Method.GET, json("{\"keys\": [" + KEY + "]}"))).isEmpty();
		assertThat(errors("/api/v1/me", Method.GET, json(ME))).isEmpty();
		assertThat(errors("/api/v1/auth/refresh", Method.POST, problem(429, null).withHeader("Retry-After", "60").build()))
			.isEmpty();
		assertThat(errors("/api/v1/me", Method.GET, problem(401, null).withHeader("WWW-Authenticate", "Bearer").build()))
			.isEmpty();
		assertThat(errors("/api/v1/sessions", Method.GET, problem(403, "/problems/privacy-notice-outdated").build()))
			.isEmpty();
		assertThat(errors("/api/v1/me", Method.DELETE, problem(403, "/problems/reauthentication-required").build()))
			.isEmpty();
	}

	@Test
	void privateDataAndMissingHeadersAreRejected() {
		assertThat(errors("/.well-known/jwks.json", Method.GET,
				json("{\"keys\": [" + KEY.replace("}", ", \"d\": \"" + RANDOM + "\"}") + "]}")))
			.isNotEmpty();
		assertThat(errors("/api/v1/me", Method.GET, json(ME.replace("}", ", \"sub\": \"invented\"}")))).isNotEmpty();
		assertThat(errors("/api/v1/auth/exchange", Method.POST, json(TOKENS))).as("no Cache-Control").isNotEmpty();
		assertThat(errors("/api/v1/auth/exchange", Method.POST, tokens(TOKENS.replace("app_rt_", "")).build()))
			.isNotEmpty();
		assertThat(errors("/api/v1/auth/exchange", Method.POST, tokens(TOKENS.replace("900", "901")).build()))
			.isNotEmpty();
		assertThat(errors("/api/v1/auth/refresh", Method.POST, problem(429, null).build())).isNotEmpty();
		assertThat(errors("/api/v1/auth/reauth", Method.POST, problem(503, null).build())).isNotEmpty();
		assertThat(errors("/api/v1/me", Method.GET, problem(401, null).build())).isNotEmpty();
		assertThat(errors("/api/v1/sessions", Method.GET, problem(403, null).build())).as("no type").isNotEmpty();
		assertThat(errors("/api/v1/me", Method.DELETE, problem(403, null).build())).as("no type").isNotEmpty();
		assertThat(errors("/api/v1/me", Method.GET, json("{\"name\": \"Persona Inventada\"}"))).as("no email").isNotEmpty();
		assertThat(errors("/api/v1/me", Method.DELETE, problem(403, "/problems/other").build())).isNotEmpty();
	}

	@ParameterizedTest
	@CsvSource({ "S256, true", "plain, false", "'', false" })
	void onlyTheS256MethodIsAccepted(String method, boolean valid) {
		SimpleRequest.Builder request = SimpleRequest.Builder.get("/api/v1/auth/google/start")
			.withQueryParam("redirect_uri", "exp://192.0.2.1:8081")
			.withQueryParam("state", RANDOM)
			.withQueryParam("code_challenge", RANDOM)
			.withQueryParam("privacy_notice_version", "invented-1");
		if (!method.isEmpty()) {
			request.withQueryParam("code_challenge_method", method);
		}

		assertThat(errors(validator.validateRequest(request.build())).isEmpty()).isEqualTo(valid);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "one\ntwo", "one two", "123456789012345678901" })
	void invalidPrivacyNoticeVersionsAreRejected(String version) {
		assertThat(errors(validator.validateRequest(SimpleRequest.Builder.post("/api/v1/me/privacy-acceptance")
			.withContentType("application/json")
			.withHeader("Authorization", "Bearer invented")
			.withBody("{\"version\": \"" + version.replace("\n", "\\n") + "\"}")
			.build()))).isNotEmpty();
		assertThat(errors(validator.validateRequest(SimpleRequest.Builder.post("/api/v1/me/privacy-acceptance")
			.withContentType("application/json")
			.withHeader("Authorization", "Bearer invented")
			.withBody("{\"version\": \"invented-1\"}")
			.build()))).isEmpty();
	}

	@Test
	void theLoginNeedsThePrivacyNoticeVersion() {
		SimpleRequest request = SimpleRequest.Builder.get("/api/v1/auth/google/start")
			.withQueryParam("redirect_uri", "exp://192.0.2.1:8081")
			.withQueryParam("state", RANDOM)
			.withQueryParam("code_challenge", RANDOM)
			.withQueryParam("code_challenge_method", "S256")
			.build();

		assertThat(errors(validator.validateRequest(request))).singleElement()
			.satisfies(error -> assertThat(error.getMessage()).contains("privacy_notice_version"));
	}

	@ParameterizedTest
	@ValueSource(strings = { "iPhone 15", "iPhone de prueba ñ", "x" })
	void deviceNamesAreAccepted(String name) {
		assertThat(errors(validator.validateRequest(exchange(name)))).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "", " ", " iPhone", "iPhone\\n15", "iPhone\\u0000",
			"1234567890123456789012345678901234567890123456789012345678901" })
	void invalidDeviceNamesAreRejected(String name) {
		assertThat(errors(validator.validateRequest(exchange(name)))).isNotEmpty();
	}

	private static List<String> violations(String contract) {
		SwaggerParseResult parsed = new OpenAPIV3Parser().readContents(contract);
		List<String> violations = new ArrayList<>(parsed.getMessages());
		OpenAPI api = parsed.getOpenAPI();
		api.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
			String name = method + " " + path;
			if (isPublic(api, operation) != PUBLIC_OPERATIONS.contains(name)) {
				violations.add(name + (isPublic(api, operation) ? " is public" : " is not public"));
			}
			for (Parameter parameter : operation.getParameters() == null ? List.<Parameter>of()
					: operation.getParameters()) {
				if (!"header".equals(parameter.getIn()) && !URL_PARAMETERS.contains(parameter.getName())) {
					violations.add(name + " has " + parameter.getName() + " in a URL");
				}
			}
			for (String status : List.of("401", "429")) {
				if (!isPublic(api, operation) && !operation.getResponses().containsKey(status)) {
					violations.add(name + " does not declare " + status);
				}
			}
			operation.getResponses().forEach((status, response) -> check(api, name, status, response, violations));
		}));
		return violations;
	}

	private static boolean isPublic(OpenAPI api, Operation operation) {
		var security = operation.getSecurity() == null ? api.getSecurity() : operation.getSecurity();
		// An empty alternative makes the token optional.
		return security == null || security.isEmpty() || security.stream().anyMatch(Map::isEmpty);
	}

	private static void check(OpenAPI api, String operation, String status, ApiResponse declared,
			List<String> violations) {
		ApiResponse response = declared.get$ref() == null ? declared
				: api.getComponents().getResponses().get(name(declared.get$ref()));
		String where = operation + " " + status;
		// The health check is the only error that is not Problem Details.
		if (!status.matches("[23]..") && !where.equals("GET /actuator/health 503")) {
			if (response.getContent() == null || !response.getContent().keySet().equals(Set.of(PROBLEM))) {
				violations.add(where + " is not Problem Details");
			}
			String header = switch (status) {
				case "401" -> "WWW-Authenticate";
				case "429", "503" -> "Retry-After";
				default -> null;
			};
			Map<String, Header> headers = response.getHeaders() == null ? Map.of() : response.getHeaders();
			if (header != null
					&& (!headers.containsKey(header) || !Boolean.TRUE.equals(headers.get(header).getRequired()))) {
				violations.add(where + " without " + header);
			}
		}
	}

	private static String name(String reference) {
		return reference.substring(reference.lastIndexOf('/') + 1);
	}

	private static SimpleRequest exchange(String deviceName) {
		return SimpleRequest.Builder.post("/api/v1/auth/exchange")
			.withContentType("application/json")
			.withBody("{\"code\": \"%1$s\", \"codeVerifier\": \"%1$s\", \"deviceName\": \"%2$s\"}".formatted(RANDOM, deviceName))
			.build();
	}

	private static SimpleResponse json(String body) {
		return SimpleResponse.Builder.ok().withContentType("application/json").withBody(body).build();
	}

	private static SimpleResponse.Builder tokens(String body) {
		return SimpleResponse.Builder.ok()
			.withContentType("application/json")
			.withHeader("Cache-Control", "no-cache, no-store")
			.withBody(body);
	}

	private static SimpleResponse.Builder problem(int status, String type) {
		return SimpleResponse.Builder.status(status)
			.withContentType(PROBLEM)
			.withBody("{%s\"title\": \"Error\", \"status\": %d}"
				.formatted(type == null ? "" : "\"type\": \"" + type + "\", ", status));
	}

	private List<ValidationReport.Message> errors(String path, Method method, SimpleResponse response) {
		return errors(validator.validateResponse(path, method, response));
	}

	private static List<ValidationReport.Message> errors(ValidationReport report) {
		return report.getMessages()
			.stream()
			.filter(message -> message.getLevel() == ValidationReport.Level.ERROR)
			.toList();
	}

	private static String read() {
		try {
			return Files.readString(Path.of("../api/openapi.yaml"));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
