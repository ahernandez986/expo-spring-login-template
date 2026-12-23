package com.example.starter.auth.adapter;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import com.github.benmanes.caffeine.cache.Ticker;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.test.context.DynamicPropertyRegistrar;

/** Plays the part of Google, and is as strict as the real one with the client, the address and PKCE. */
public class FakeGoogle implements AutoCloseable {

	public static final String CALLBACK = "http://localhost:8080/api/v1/auth/google/callback";

	public static final String APP = "exp://192.0.2.10:8081/--/auth";

	public static final String OTHER_APP = "exp://192.0.2.11:8081/--/auth";

	/** Gmail does not allow underscores, so these addresses cannot belong to anyone. */
	public static final String EMAIL = "persona_inventada@gmail.com";

	public static final String OTHER_EMAIL = "otra_persona@gmail.com";

	/** The contact that the privacy notice shows. */
	public static final String CONTACT = "contacto_inventado@example.com";

	private static final String CLIENT_ID = "invented-client";

	private static final String CLIENT_SECRET = "invented-client-value";

	/** The access token that the application must never keep or write. */
	public static final String ACCESS_TOKEN = "invented-google-access";

	/** Turns the login on and lets tests move the clock. */
	@TestConfiguration(proxyBeanMethods = false)
	public static class Setup {

		@Bean
		FakeGoogle fakeGoogle() throws Exception {
			return new FakeGoogle();
		}

		/** The names that Render uses, so that application.yml is tested too. */
		@Bean
		DynamicPropertyRegistrar googleVariables() {
			return variables -> {
				variables.add("AUTH_GOOGLE_CLIENT_ID", () -> CLIENT_ID);
				variables.add("AUTH_GOOGLE_CLIENT_SECRET", () -> CLIENT_SECRET);
				variables.add("AUTH_GOOGLE_CALLBACK_URI", () -> CALLBACK);
				variables.add("AUTH_APP_REDIRECT_URIS", () -> APP + ", " + OTHER_APP);
				variables.add("AUTH_ALLOWED_EMAILS", () -> "Persona_Inventada@Gmail.com , " + OTHER_EMAIL);
				variables.add("PRIVACY_CONTACT_EMAIL", () -> CONTACT);
			};
		}

		@Bean
		@Primary
		GoogleLogin loginWithFakeGoogle(FakeGoogle google, @Qualifier("googleLogin") GoogleLogin real) {
			return new GoogleLogin(ClientRegistration.withClientRegistration(real.client())
				.tokenUri(google.address("/token"))
				.jwkSetUri(google.address("/certs"))
				.build(), real.appRedirectUris());
		}

		@Bean
		@Primary
		MovableClock movableClock() {
			return new MovableClock();
		}

		@Bean
		@Primary
		LimitsTime limitsTime() {
			return new LimitsTime();
		}

	}

	/**
	 * The time of the attempt limits. It jumps on every read, so the limits are always recovered and
	 * the other tests can sign in as often as they need. Stopped, the real limits apply.
	 */
	public static class LimitsTime implements Ticker {

		private static final long LONGER_THAN_ANY_LIMIT = Duration.ofHours(2).toNanos();

		private final AtomicLong now = new AtomicLong();

		private volatile boolean stopped;

		/** Forgets the attempts of other tests. */
		public void stop() {
			now.addAndGet(LONGER_THAN_ANY_LIMIT);
			stopped = true;
		}

		public void advance(Duration time) {
			now.addAndGet(time.toNanos());
		}

		public void resume() {
			stopped = false;
		}

		@Override
		public long read() {
			return stopped ? now.get() : now.addAndGet(LONGER_THAN_ANY_LIMIT);
		}

	}

	public static class MovableClock extends Clock {

		private volatile Instant stoppedAt;

		public void stopAt(Instant instant) {
			this.stoppedAt = instant;
		}

		public void resume() {
			this.stoppedAt = null;
		}

		@Override
		public Instant instant() {
			Instant stopped = stoppedAt;
			return stopped == null ? Instant.now() : stopped;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			throw new UnsupportedOperationException();
		}

	}

	private record Approval(Map<String, String> request, String idToken) {
	}

	private final RSAKey key = new RSAKeyGenerator(2048).keyID("google-1").generate();

	private final Map<String, Approval> approvals = new ConcurrentHashMap<>();

	private final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

	public volatile String lastIdToken;

	private FakeGoogle() throws IOException, JOSEException {
		server.createContext("/certs", exchange -> answer(exchange, 200, new JWKSet(key.toPublicJWK()).toString()));
		server.createContext("/token", this::token);
		server.start();
	}

	private String address(String path) {
		return "http://127.0.0.1:" + server.getAddress().getPort() + path;
	}

	/** The person accepts, and Google returns this code to the callback. */
	public String approve(Map<String, String> request, Consumer<JWTClaimsSet.Builder> person) throws JOSEException {
		return approve(request, person, key);
	}

	public String approveWithAnotherKey(Map<String, String> request, Consumer<JWTClaimsSet.Builder> person)
			throws JOSEException {
		return approve(request, person, new RSAKeyGenerator(2048).keyID(key.getKeyID()).generate());
	}

	private String approve(Map<String, String> request, Consumer<JWTClaimsSet.Builder> person, RSAKey signingKey)
			throws JOSEException {
		Instant now = Instant.now();
		JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer("https://accounts.google.com")
			.audience(request.get("client_id"))
			.claim("azp", request.get("client_id"))
			.issueTime(Date.from(now))
			.expirationTime(Date.from(now.plusSeconds(3600)))
			.claim("nonce", request.get("nonce"))
			.claim("email_verified", true);
		person.accept(claims);
		SignedJWT idToken = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(),
				claims.build());
		idToken.sign(new RSASSASigner(signingKey));
		// Not read back from the field, because a simultaneous login may have already replaced it.
		String serialized = idToken.serialize();
		lastIdToken = serialized;
		String code = "google-code/" + UUID.randomUUID();
		approvals.put(code, new Approval(request, serialized));
		return code;
	}

	private void token(HttpExchange exchange) throws IOException {
		Map<String, String> body = parameters(
				new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
		Approval approval = approvals.remove(body.getOrDefault("code", ""));
		String credentials = "Basic " + Base64.getEncoder()
			.encodeToString((CLIENT_ID + ":" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
		if (approval == null || !credentials.equals(exchange.getRequestHeaders().getFirst("Authorization"))
				|| !CALLBACK.equals(body.get("redirect_uri"))
				|| !CALLBACK.equals(approval.request().get("redirect_uri"))
				|| !challenge(body.getOrDefault("code_verifier", ""))
					.equals(approval.request().get("code_challenge"))) {
			answer(exchange, 400, "{\"error\":\"invalid_grant\",\"error_description\":\"invented text from Google\"}");
			return;
		}
		answer(exchange, 200, "{\"access_token\":\"" + ACCESS_TOKEN
				+ "\",\"token_type\":\"Bearer\",\"expires_in\":3599,\"scope\":\"openid\",\"id_token\":\""
				+ approval.idToken() + "\"}");
	}

	private static void answer(HttpExchange exchange, int status, String json) throws IOException {
		byte[] body = json.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, body.length);
		exchange.getResponseBody().write(body);
		exchange.close();
	}

	/** Calculated here, not with the code under test. */
	public static byte[] sha256(String value) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	public static String challenge(String verifier) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(verifier));
	}

	/** 43 characters, valid as a state and as a verifier. */
	public static String random() {
		return challenge(UUID.randomUUID().toString());
	}

	public static Map<String, String> parameters(String query) {
		Map<String, String> parameters = new HashMap<>();
		for (String pair : query.split("&")) {
			String[] parts = pair.split("=", 2);
			parameters.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
					parts.length == 1 ? "" : URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
		}
		return parameters;
	}

	@Override
	public void close() {
		server.stop(0);
	}

}
