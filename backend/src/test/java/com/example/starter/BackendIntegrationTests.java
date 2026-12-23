package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.starter.auth.adapter.FakeGoogle;
import com.example.starter.auth.application.AccessTokenSigner;
import com.example.starter.auth.application.PurgeExpiredData;
import com.example.starter.auth.domain.AccessTokenClaims;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BackendIntegrationTests {

	@TestConfiguration(proxyBeanMethods = false)
	static class Database {

		@Bean
		@ServiceConnection
		PostgreSQLContainer postgres() {
			return new PostgreSQLContainer(PostgresImage.NAME);
		}

	}

	/** It would delete closed sessions and use the database while these tests look at both. */
	@MockitoBean
	PurgeExpiredData purge;

	@LocalServerPort
	int port;

	@Autowired
	AccessTokenSigner signer;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	MeterRegistry metrics;

	@Test
	void healthIsUpAndHidesDetails() throws Exception {
		HttpResponse<String> response = get("/actuator/health");

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).contains("\"status\":\"UP\"").doesNotContain("components", "PostgreSQL");
	}

	/** Anyone can ask, and each query would keep Neon awake. */
	@Test
	void healthDoesNotUseTheDatabase() throws Exception {
		long connections = metrics.get("hikaricp.connections.acquire").timer().count();

		for (String path : List.of("/actuator/health", "/actuator/health/liveness")) {
			assertThat(get(path).statusCode()).isEqualTo(200);
		}

		assertThat(metrics.get("hikaricp.connections.acquire").timer().count()).isEqualTo(connections);
	}

	@Test
	void livenessIsPublicBecauseRenderChecksIt() throws Exception {
		assertThat(get("/actuator/health/liveness").statusCode()).isEqualTo(200);
	}

	/** This context has no Google variables. */
	@Test
	void withoutGoogleVariablesTheLoginIsOff() throws Exception {
		LoginFlow flow = new LoginFlow(port, null);
		HttpResponse<String> response = flow.get(LoginFlow.START, flow.startParameters());

		assertThat(response.statusCode()).isEqualTo(503);
		assertThat(response.headers().firstValue("Retry-After")).hasValue("3600");
		ContractTests.assertResponseMatches(LoginFlow.START, response);
		assertThat(response.headers().map()).doesNotContainKey("set-cookie");
		assertThat(get(LoginFlow.CALLBACK + "?state=x&code=x").statusCode()).isEqualTo(400);

		UUID user = UUID.randomUUID();
		jdbc.update("INSERT INTO users (id, name, is_demo, created_at) VALUES (?, 'Persona Inventada', FALSE, now())", user);
		String code = FakeGoogle.random();
		jdbc.update("""
				INSERT INTO login_codes (id, user_id, purpose, code_hash, code_challenge, redirect_uri,
				privacy_notice_version, expires_at)
				VALUES (?, ?, 'LOGIN', ?, ?, ?, 'invented-1', now() + interval '1 minute')
				""", UUID.randomUUID(), user, FakeGoogle.sha256(code), FakeGoogle.challenge(flow.verifier),
				FakeGoogle.APP);
		assertThat(flow.exchange(code, flow.verifier).statusCode()).isEqualTo(400);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM login_codes WHERE used_at IS NULL", Integer.class))
			.isEqualTo(1);
	}

	@Test
	void withTheLoginOffNobodyReauthenticates() throws Exception {
		LoginFlow flow = new LoginFlow(port, null);
		UUID user = UUID.randomUUID();
		UUID session = UUID.randomUUID();
		jdbc.update("INSERT INTO users (id, name, is_demo, created_at) VALUES (?, 'Persona Inventada', FALSE, now())", user);
		jdbc.update("""
				INSERT INTO sessions (id, user_id, device_name, started_at, last_used_at, expires_at)
				VALUES (?, ?, 'iPhone 15', now(), now(), now() + interval '1 day')
				""", session, user);
		String token = signer
			.sign(AccessTokenClaims.forUser(user, session, LoginFlow.NOTICE, Instant.now().plusSeconds(86_400), Instant.now()));

		for (HttpResponse<String> response : List.of(flow.post(LoginFlow.REAUTH, flow.reauthenticationBody(), token),
				flow.get(LoginFlow.REAUTH_START, Map.of("request_id", FakeGoogle.random())))) {
			assertThat(response.statusCode()).isEqualTo(503);
			assertThat(response.headers().firstValue("Retry-After")).hasValue("3600");
			ContractTests.assertResponseMatches(response.request().uri().getPath(), response);
		}
		assertThat(jdbc.queryForObject("SELECT count(*) FROM reauthentication_requests", Integer.class)).isZero();
	}

	@Test
	void withTheLoginOffAGoogleUserDoesNotRefreshButKeepsTheSession() throws Exception {
		String token = "app_rt_" + FakeGoogle.random();
		UUID user = UUID.randomUUID();
		UUID session = UUID.randomUUID();
		jdbc.update("INSERT INTO users (id, name, is_demo, created_at) VALUES (?, 'Persona Inventada', FALSE, now())", user);
		jdbc.update("""
				INSERT INTO sessions (id, user_id, device_name, started_at, last_used_at, expires_at)
				VALUES (?, ?, 'iPhone 15', now(), now(), now() + interval '30 days')
				""", session, user);
		jdbc.update("""
				INSERT INTO refresh_tokens (id, session_id, token_hash, state, expires_at)
				VALUES (?, ?, ?, 'ACTIVE', now() + interval '30 days')
				""", UUID.randomUUID(), session, FakeGoogle.sha256(token));
		jdbc.update("INSERT INTO user_identities (id, user_id, provider, sub, email) VALUES (?, ?, 'GOOGLE', ?, ?)",
				UUID.randomUUID(), user, user.toString(), FakeGoogle.EMAIL);

		HttpResponse<String> response = new LoginFlow(port, null).post(LoginFlow.REFRESH, LoginFlow.refreshBody(token),
				null);

		assertThat(response.statusCode()).isEqualTo(401);
		ContractTests.assertResponseMatches(LoginFlow.REFRESH, response);
		assertThat(jdbc.queryForObject("SELECT revoked_at IS NULL FROM sessions WHERE id = ?", Boolean.class, session))
			.isTrue();
	}

	/** Whoever clones the repository can try the application without a Google client. */
	@Test
	void theDemoWorksWithTheLoginOff() throws Exception {
		LoginFlow app = new LoginFlow(port, null);
		LoginFlow.Phone demo = LoginFlow.Phone.of(app.startDemo("iPhone 15"));

		LoginFlow.Phone renewed = LoginFlow.Phone
			.of(app.post(LoginFlow.REFRESH, LoginFlow.refreshBody(demo.refreshToken()), null));

		assertThat(app.call("GET", "/api/v1/me", "", renewed.accessToken()).statusCode()).isEqualTo(200);
	}

	@Test
	void baselineMigrationRunsOnPostgres18() {
		assertThat(jdbc.queryForObject("SELECT current_setting('server_version_num')::int / 10000", Integer.class))
			.isEqualTo(18);
		assertThat(jdbc.queryForObject("SELECT success FROM flyway_schema_history WHERE version = '1'", Boolean.class))
			.isTrue();
		assertThat(jdbc.queryForObject("SELECT obj_description('public'::regnamespace)", String.class))
			.isEqualTo("Mi App");
	}

	private HttpResponse<String> get(String path) throws Exception {
		try (HttpClient client = HttpClient.newHttpClient()) {
			HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
			return client.send(request, HttpResponse.BodyHandlers.ofString());
		}
	}

}
