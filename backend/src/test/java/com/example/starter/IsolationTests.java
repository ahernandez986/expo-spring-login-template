package com.example.starter;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

import com.example.starter.LoginFlow.Phone;
import com.example.starter.auth.adapter.FakeGoogle;
import com.example.starter.auth.application.PurgeExpiredData;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.parser.OpenAPIV3Parser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Nobody reaches the data of another user (API1:2023, BOLA). Every operation of the contract that
 * needs a token must have an attack here, so a new one without it fails. The public ones do not
 * know the user, and the tests of the login cover the secrets that some of them accept.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ BackendIntegrationTests.Database.class, FakeGoogle.Setup.class })
class IsolationTests {

	private static final String SUB = "100000000000000000001";

	private static final String OTHER_SUB = "100000000000000000002";

	private static final String SESSIONS = "/api/v1/sessions";

	private static final String EVENTS = "/api/v1/security-events";

	private static final String ACCEPTANCE = "/api/v1/me/privacy-acceptance";

	private static final String LOGOUT = "/api/v1/auth/logout";

	private static final String OLD_NOTICE = "invented-0";

	/** Tables without a user_id: the first two are compared in another way, and the rest have no personal data. */
	private static final Set<String> WITHOUT_USER_ID = Set.of("users", "refresh_tokens", "event_publication",
			"flyway_schema_history");

	/** One user with everything that the attacks try to reach. The secrets of a demo are invented. */
	private record Person(boolean demo, String name, String device, Phone phone, String reauthenticationCode,
			String verifier, String permission) {
	}

	private interface Attack {

		void run(Person attacker, Person victim) throws Exception;

	}

	/** What each attack sends, by operation of the contract. */
	private final Map<String, Attack> attacks = new TreeMap<>(Map.ofEntries(
			entry("GET " + LoginFlow.ME, this::readTheProfile),
			entry("DELETE " + LoginFlow.ME, this::deleteTheAccount),
			entry("POST " + ACCEPTANCE, this::acceptTheNotice),
			entry("GET " + SESSIONS, this::listTheSessions),
			entry("DELETE " + SESSIONS + "/{id}", this::closeTheSession),
			entry("POST " + SESSIONS + "/revoke-others", this::closeTheOtherSessions),
			entry("GET " + EVENTS, this::listTheEvents),
			entry("POST " + LOGOUT, this::signOut),
			entry("POST " + LoginFlow.REAUTH, this::askForAReauthentication),
			entry("POST " + LoginFlow.REAUTH_EXCHANGE, this::exchangeTheCode)));

	/** The operations that the current attack sent with the data of the victim. */
	private final Set<String> attacked = new TreeSet<>();

	/** What no answer to the attacker can contain. */
	private final Set<String> secretsOfTheVictim = new TreeSet<>();

	/** It could delete rows while these tests compare them. */
	@MockitoBean
	PurgeExpiredData purge;

	@LocalServerPort
	int port;

	@Autowired
	FakeGoogle google;

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void everyOperationWithATokenHasAnAttack() {
		Set<String> withToken = new TreeSet<>();
		new OpenAPIV3Parser().read("../api/openapi.yaml")
			.getPaths()
			.forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
				if (needsAToken(operation)) {
					withToken.add(method + " " + path);
				}
			}));

		assertThat(attacks.keySet()).isEqualTo(withToken);
	}

	/** A new table without a user_id must say here how its rows are compared. */
	@Test
	void everyTableIsCompared() {
		assertThat(jdbc.queryForList("""
				SELECT table_name FROM information_schema.tables
				WHERE table_schema = 'public' AND table_type = 'BASE TABLE'""", String.class))
			.filteredOn(table -> !tablesWithUserId().contains(table))
			.containsExactlyInAnyOrderElementsOf(WITHOUT_USER_ID);
	}

	@ParameterizedTest(name = "attacker is a demo: {0}, victim is a demo: {1}")
	@CsvSource({ "false, false", "true, false", "false, true", "true, true" })
	void nobodyReachesTheDataOfAnother(boolean attackerIsDemo, boolean victimIsDemo) throws Exception {
		for (var attack : attacks.entrySet()) {
			jdbc.execute("TRUNCATE users, security_events CASCADE");
			Person attacker = person(attackerIsDemo, SUB, FakeGoogle.EMAIL, "Persona Propia", "Atacante");
			Person victim = person(victimIsDemo, OTHER_SUB, FakeGoogle.OTHER_EMAIL, "Persona Ajena", "Victima");
			jdbc.update("UPDATE users SET privacy_notice_version = ? WHERE NOT is_demo", OLD_NOTICE);
			Map<String, List<String>> before = rowsOf(victim);
			rememberSecrets(victim, before);
			attacked.clear();

			attack.getValue().run(attacker, victim);

			assertThat(attacked).as("what the attack sent").containsExactly(attack.getKey());
			assertThat(rowsOf(victim)).as(attack.getKey()).isEqualTo(before);
			// A session closed only in memory would leave the rows as they were.
			assertThat(call("GET", LoginFlow.ME, victim).statusCode()).as(attack.getKey()).isEqualTo(200);
			assertThat(app().post(LoginFlow.REFRESH, LoginFlow.refreshBody(victim.phone().refreshToken()), null)
				.statusCode()).as(attack.getKey()).isEqualTo(200);
		}
	}

	// The attacks. Each one also checks that the operation works for its own user.

	private void readTheProfile(Person attacker, Person victim) throws Exception {
		Map<String, Object> profile = JSONObjectUtils.parse(read(LoginFlow.ME, attacker, victim));

		assertThat(profile).containsEntry("demo", attacker.demo());
		assertThat(profile.get("name")).isEqualTo(attacker.name());
		assertThat(profile.get("email")).isEqualTo(attacker.demo() ? null : FakeGoogle.EMAIL);
	}

	private void listTheSessions(Person attacker, Person victim) throws Exception {
		assertThat(read(SESSIONS, attacker, victim)).contains(attacker.phone().session().toString());
	}

	private void listTheEvents(Person attacker, Person victim) throws Exception {
		assertThat(read(EVENTS, attacker, victim)).contains(attacker.device());
	}

	private String read(String path, Person attacker, Person victim) throws Exception {
		HttpResponse<String> response = attack("GET", path, "", attacker, victim);
		assertThat(response.statusCode()).isEqualTo(200);
		return response.body();
	}

	private void closeTheSession(Person attacker, Person victim) throws Exception {
		UUID unknown = UUID.randomUUID();
		UUID foreign = victim.phone().session();

		HttpResponse<String> ofTheVictim = attack("DELETE", SESSIONS + "/{id}", "", attacker, victim);
		HttpResponse<String> ofNobody = call("DELETE", SESSIONS + "/" + unknown, attacker);

		assertThat(ofTheVictim.statusCode()).isEqualTo(404);
		assertThat(ofNobody.statusCode()).isEqualTo(404);
		// The answer does not reveal that the session exists.
		assertThat(ofTheVictim.body().replace(foreign.toString(), "id"))
			.isEqualTo(ofNobody.body().replace(unknown.toString(), "id"));
		ContractTests.assertResponseMatches(SESSIONS + "/" + foreign, ofTheVictim);
		assertThat(call("DELETE", SESSIONS + "/" + attacker.phone().session(), attacker).statusCode()).isEqualTo(204);
	}

	private void closeTheOtherSessions(Person attacker, Person victim) throws Exception {
		assertThat(attack("POST", SESSIONS + "/revoke-others", "", attacker, victim).statusCode()).isEqualTo(204);

		assertThat(call("GET", SESSIONS, attacker).body()).contains(attacker.phone().session().toString())
			.doesNotContain(attacker.device() + " 2");
	}

	private void signOut(Person attacker, Person victim) throws Exception {
		assertThat(attack("POST", LOGOUT, "", attacker, victim).statusCode()).isEqualTo(204);

		assertThat(call("GET", LoginFlow.ME, attacker).statusCode()).isEqualTo(401);
	}

	private void acceptTheNotice(Person attacker, Person victim) throws Exception {
		HttpResponse<String> response = attack("POST", ACCEPTANCE, "{\"version\":\"" + LoginFlow.NOTICE + "\"}",
				attacker, victim);

		assertThat(response.statusCode()).isEqualTo(attacker.demo() ? 403 : 204);
		assertThat(jdbc.queryForObject("SELECT privacy_notice_version FROM users WHERE id = ?", String.class,
				attacker.phone().user())).isEqualTo(attacker.demo() ? null : LoginFlow.NOTICE);
	}

	private void askForAReauthentication(Person attacker, Person victim) throws Exception {
		assertThat(attack("POST", LoginFlow.REAUTH, app().reauthenticationBody(), attacker, victim).statusCode())
			.isEqualTo(attacker.demo() ? 403 : 200);
	}

	/** The attacker even has the verifier. */
	private void exchangeTheCode(Person attacker, Person victim) throws Exception {
		String body = "{\"code\":\"%s\",\"codeVerifier\":\"%s\"}";

		assertThat(attack("POST", LoginFlow.REAUTH_EXCHANGE,
				body.formatted(victim.reauthenticationCode(), victim.verifier()), attacker, victim)
			.statusCode()).isEqualTo(attacker.demo() ? 403 : 400);
		assertThat(app()
			.exchangeReauthentication(attacker.phone(), attacker.reauthenticationCode(), attacker.verifier())
			.statusCode()).isEqualTo(attacker.demo() ? 403 : 200);
	}

	private void deleteTheAccount(Person attacker, Person victim) throws Exception {
		assertThat(attack("DELETE", LoginFlow.ME, "", attacker, victim).statusCode()).isEqualTo(403);

		assertThat(call("GET", LoginFlow.ME, attacker).statusCode()).isEqualTo(200);
		assertThat(app().deleteAccount(attacker.phone(), attacker.permission()).statusCode())
			.isEqualTo(attacker.demo() ? 403 : 204);
	}

	/**
	 * Sends the operation with the token of the attacker and everything of the victim: the id of the
	 * route, the permission, and the user and the session as parameters and as fields of the body.
	 */
	private HttpResponse<String> attack(String method, String path, String body, Person attacker, Person victim)
			throws Exception {
		UUID user = victim.phone().user();
		UUID session = victim.phone().session();
		String address = path.replace("{id}", session.toString())
				+ "?userId=%1$s&user_id=%1$s&sessionId=%2$s&session_id=%2$s".formatted(user, session);
		String fields = body.isEmpty() ? ""
				: "{\"userId\":\"%s\",\"sessionId\":\"%s\",".formatted(user, session) + body.substring(1);
		attacked.add(method + " " + path);

		HttpResponse<String> response = app().with(LoginFlow.PERMISSION, victim.permission())
			.call(method, address, fields, attacker.phone().accessToken());

		// An error repeats the path that the attacker sent.
		String answer = path.contains("{id}") ? response.body().replace(session.toString(), "id") : response.body();
		assertThat(answer).doesNotContain(secretsOfTheVictim);
		return response;
	}

	/** The identifiers of every row, also of the tables of later modules. */
	private void rememberSecrets(Person victim, Map<String, List<String>> rows) throws Exception {
		secretsOfTheVictim.clear();
		secretsOfTheVictim.addAll(List.of(victim.device(), FakeGoogle.OTHER_EMAIL, OTHER_SUB, "Persona Ajena"));
		for (List<String> table : rows.values()) {
			for (String row : table) {
				secretsOfTheVictim.add((String) JSONObjectUtils.parse(row).get("id"));
			}
		}
		assertThat(secretsOfTheVictim).contains(victim.phone().user().toString(), victim.phone().session().toString());
	}

	// The two users.

	private Person person(boolean demo, String sub, String email, String name, String device) throws Exception {
		if (demo) {
			return new Person(true, null, device, Phone.of(app().startDemo(device)), FakeGoogle.random(),
					FakeGoogle.random(), FakeGoogle.random());
		}
		Consumer<JWTClaimsSet.Builder> person = LoginFlow.person(sub, email).andThen(claims -> claims.claim("name", name));
		app().signIn(person, device + " 2");
		Phone phone = app().signIn(person, device);
		String permission = app().permission(phone, person);
		app().requestReauthentication(phone);
		LoginFlow pending = app();
		return new Person(false, name, device, phone, pending.reauthenticationCode(phone, person), pending.verifier,
				permission);
	}

	/** Every table with a user_id, also the ones of later modules. */
	private Map<String, List<String>> rowsOf(Person person) throws Exception {
		UUID user = person.phone().user();
		Map<String, List<String>> rows = new TreeMap<>();
		for (String table : tablesWithUserId()) {
			rows.put(table, rows(table, "user_id = ?", user));
		}
		assertThat(rows).containsKeys("sessions", "security_events", "reauthentication_permissions");
		if (!person.demo()) {
			assertThat(rows).as("the victim has something to lose in every table")
				.allSatisfy((table, found) -> assertThat(found).as(table).isNotEmpty());
		}
		rows.put("users", rows("users", "id = ?", user));
		rows.put("refresh_tokens",
				rows("refresh_tokens", "session_id IN (SELECT id FROM sessions WHERE user_id = ?)", user));
		assertThat(List.of(rows.get("users"), rows.get("refresh_tokens"))).doesNotContain(List.of());
		return rows;
	}

	private List<String> tablesWithUserId() {
		return jdbc.queryForList("""
				SELECT table_name FROM information_schema.columns
				WHERE table_schema = 'public' AND column_name = 'user_id'""", String.class);
	}

	private List<String> rows(String table, String condition, UUID user) {
		return jdbc.queryForList("SELECT to_jsonb(t)::text FROM " + table + " t WHERE " + condition + " ORDER BY 1",
				String.class, user);
	}

	private static boolean needsAToken(Operation operation) {
		return operation.getSecurity() == null || !operation.getSecurity().isEmpty();
	}

	private HttpResponse<String> call(String method, String path, Person person) throws Exception {
		return app().call(method, path, "", person.phone().accessToken());
	}

	private LoginFlow app() {
		return new LoginFlow(port, google);
	}

}
