package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import com.example.starter.auth.adapter.FakeGoogle;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/** One login, with the parts of the app and of the browser. */
class LoginFlow {

	static final String START = "/api/v1/auth/google/start";

	static final String CALLBACK = "/api/v1/auth/google/callback";

	static final String EXCHANGE = "/api/v1/auth/exchange";

	static final String REFRESH = "/api/v1/auth/refresh";

	static final String DEMO = "/api/v1/auth/demo";

	static final String REAUTH = "/api/v1/auth/reauth";

	static final String REAUTH_START = REAUTH + "/start";

	static final String REAUTH_EXCHANGE = REAUTH + "/exchange";

	static final String ME = "/api/v1/me";

	static final String PERMISSION = "Reauthentication-Permission";

	/** The current version of the privacy notice. */
	static final String NOTICE = "1";

	final String verifier = FakeGoogle.random();

	final String state = FakeGoogle.random();

	/** Sent with every request. */
	private final Map<String, String> headers = new LinkedHashMap<>();

	private final int port;

	private final FakeGoogle google;

	private String notice = NOTICE;

	/** The cookie of the browser, as name=value. */
	String cookie = "";

	/** What the application asked Google. */
	Map<String, String> request;

	LoginFlow(int port, FakeGoogle google) {
		this.port = port;
		this.google = google;
	}

	LoginFlow with(String header, String value) {
		headers.put(header, value);
		return this;
	}

	/** Starts the login after showing another version of the privacy notice. */
	LoginFlow showing(String noticeVersion) {
		notice = noticeVersion;
		return this;
	}

	static Consumer<JWTClaimsSet.Builder> person(String sub, String email) {
		return claims -> claims.subject(sub).claim("email", email).claim("name", "Persona Inventada");
	}

	Map<String, String> startParameters() {
		Map<String, String> parameters = new LinkedHashMap<>();
		parameters.put("redirect_uri", FakeGoogle.APP);
		parameters.put("state", state);
		parameters.put("code_challenge", FakeGoogle.challenge(verifier));
		parameters.put("code_challenge_method", "S256");
		parameters.put("privacy_notice_version", notice);
		return parameters;
	}

	LoginFlow start() throws Exception {
		HttpResponse<String> response = get(START, startParameters());
		assertThat(response.statusCode()).isEqualTo(302);
		request = FakeGoogle.parameters(URI.create(location(response)).getRawQuery());
		cookie = response.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
		return this;
	}

	Map<String, String> approved(Consumer<JWTClaimsSet.Builder> person) throws Exception {
		return Map.of("state", request.get("state"), "code", google.approve(request, person));
	}

	HttpResponse<String> callback(Map<String, String> parameters) throws Exception {
		return get(CALLBACK, parameters);
	}

	/** Completes the login and returns the code that the app receives. */
	String code(Consumer<JWTClaimsSet.Builder> person) throws Exception {
		Map<String, String> returned = returned(start().callback(approved(person)));
		assertThat(returned).containsOnlyKeys("code", "state").containsEntry("state", state);
		return returned.get("code");
	}

	/** What the app sends to ask for a reauthentication. */
	String reauthenticationBody() {
		return "{\"redirectUri\":\"%s\",\"state\":\"%s\",\"codeChallenge\":\"%s\",\"codeChallengeMethod\":\"S256\"}"
			.formatted(FakeGoogle.APP, state, FakeGoogle.challenge(verifier));
	}

	/** The identifier that the browser brings. */
	String requestReauthentication(Phone phone) throws Exception {
		HttpResponse<String> response = post(REAUTH, reauthenticationBody(), phone.accessToken());
		assertThat(response.statusCode()).isEqualTo(200);
		String path = (String) JSONObjectUtils.parse(response.body()).get("startPath");
		assertThat(path).startsWith(REAUTH_START + "?request_id=");
		return path.substring(path.indexOf('=') + 1);
	}

	LoginFlow openReauthentication(String requestId) throws Exception {
		HttpResponse<String> response = get(REAUTH_START, Map.of("request_id", requestId));
		assertThat(response.statusCode()).isEqualTo(302);
		request = FakeGoogle.parameters(URI.create(location(response)).getRawQuery());
		cookie = response.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
		return this;
	}

	String reauthenticationCode(Phone phone, Consumer<JWTClaimsSet.Builder> person) throws Exception {
		Map<String, String> returned = returned(
				openReauthentication(requestReauthentication(phone)).callback(approved(person)));
		assertThat(returned).containsOnlyKeys("code", "state").containsEntry("state", state);
		return returned.get("code");
	}

	HttpResponse<String> exchangeReauthentication(Phone phone, String code, String codeVerifier) throws Exception {
		return post(REAUTH_EXCHANGE, "{\"code\":\"%s\",\"codeVerifier\":\"%s\"}".formatted(code, codeVerifier),
				phone.accessToken());
	}

	/** Reauthenticates and returns the permission. */
	String permission(Phone phone, Consumer<JWTClaimsSet.Builder> person) throws Exception {
		HttpResponse<String> response = exchangeReauthentication(phone, reauthenticationCode(phone, person), verifier);
		assertThat(response.statusCode()).isEqualTo(200);
		return (String) JSONObjectUtils.parse(response.body()).get("permission");
	}

	/** Without the header if the permission is null. */
	HttpResponse<String> deleteAccount(Phone phone, String permission) throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder(address(ME))
			.DELETE()
			.header("Authorization", "Bearer " + phone.accessToken());
		if (permission != null) {
			builder.header(PERMISSION, permission);
		}
		return send(builder);
	}

	static String location(HttpResponse<String> response) {
		return response.headers().firstValue("Location").orElseThrow();
	}

	static Map<String, String> returned(HttpResponse<String> response) {
		assertThat(response.statusCode()).isEqualTo(302);
		assertThat(location(response)).startsWith(FakeGoogle.APP + "?");
		return FakeGoogle.parameters(location(response).substring(FakeGoogle.APP.length() + 1));
	}

	HttpResponse<String> exchange(String code, String codeVerifier) throws Exception {
		return exchange(body(code, codeVerifier, "iPhone 15"));
	}

	static String body(String code, String codeVerifier, String deviceName) {
		return "{\"code\":\"%s\",\"codeVerifier\":\"%s\",\"deviceName\":\"%s\"}".formatted(code, codeVerifier,
				deviceName);
	}

	HttpResponse<String> exchange(String body) throws Exception {
		return send(HttpRequest.newBuilder(address(EXCHANGE))
			.header("Content-Type", "application/json")
			.POST(BodyPublishers.ofString(body)));
	}

	/** What the phone keeps after signing in. */
	record Phone(String accessToken, String refreshToken) {

		static Phone of(HttpResponse<String> response) throws Exception {
			assertThat(response.statusCode()).isEqualTo(200);
			Map<String, Object> tokens = JSONObjectUtils.parse(response.body());
			return new Phone((String) tokens.get("accessToken"), (String) tokens.get("refreshToken"));
		}

		JWTClaimsSet claims() throws Exception {
			return SignedJWT.parse(accessToken).getJWTClaimsSet();
		}

		UUID user() throws Exception {
			return UUID.fromString(claims().getSubject());
		}

		UUID session() throws Exception {
			return UUID.fromString(claims().getStringClaim("sid"));
		}

	}

	Phone signIn(Consumer<JWTClaimsSet.Builder> person, String device) throws Exception {
		return Phone.of(exchange(body(code(person), verifier, device)));
	}

	HttpResponse<String> startDemo(String device) throws Exception {
		return post(DEMO, "{\"deviceName\":\"%s\"}".formatted(device), null);
	}

	static String refreshBody(String refreshToken) {
		return "{\"refreshToken\":\"%s\"}".formatted(refreshToken);
	}

	/** Without a token if it is null. */
	HttpResponse<String> post(String path, String body, String token) throws Exception {
		return call("POST", path, body, token);
	}

	HttpResponse<String> call(String method, String path, String body, String token) throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder(address(path))
			.method(method, body.isEmpty() ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
		if (!body.isEmpty()) {
			builder.header("Content-Type", "application/json");
		}
		if (token != null) {
			builder.header("Authorization", "Bearer " + token);
		}
		return send(builder);
	}

	HttpResponse<String> get(String path, Map<String, String> parameters, String... headers) throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder(address(path + "?" + query(parameters)));
		if (!cookie.isEmpty()) {
			builder.header("Cookie", cookie);
		}
		for (int i = 0; i < headers.length; i += 2) {
			builder.header(headers[i], headers[i + 1]);
		}
		return send(builder);
	}

	static String query(Map<String, String> parameters) {
		return parameters.entrySet()
			.stream()
			.map(entry -> entry.getKey() + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
			.collect(Collectors.joining("&"));
	}

	private URI address(String path) {
		return URI.create("http://localhost:" + port + path);
	}

	private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
		headers.forEach(request::header);
		try (HttpClient client = HttpClient.newHttpClient()) {
			return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
		}
	}

}
