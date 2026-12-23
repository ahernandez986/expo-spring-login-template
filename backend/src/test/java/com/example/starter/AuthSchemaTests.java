package com.example.starter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.yaml.snakeyaml.Yaml;

/** The rules that the database itself enforces on the auth tables, whatever the application does. */
class AuthSchemaTests {

	private static final OffsetDateTime NOW = OffsetDateTime.of(2030, 1, 15, 12, 0, 0, 0, ZoneOffset.UTC);

	private static final String CHALLENGE = "c".repeat(43);

	private static final String REDIRECT = "exp://192.0.2.10:8081/--/auth";

	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(PostgresImage.NAME);

	private static DriverManagerDataSource dataSource;

	private static JdbcTemplate jdbc;

	@BeforeAll
	static void migrate() {
		POSTGRES.start();
		dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
				POSTGRES.getPassword());
		Flyway.configure().dataSource(dataSource).placeholders(Map.of("app_role", "")).load().migrate();
		jdbc = new JdbcTemplate(dataSource);
	}

	@AfterAll
	static void stopDatabase() {
		POSTGRES.stop();
	}

	@BeforeEach
	void emptyTables() {
		jdbc.execute("TRUNCATE users, security_events CASCADE");
	}

	@Test
	void acceptsARealUserAndADemo() {
		insertUser("Ana Ejemplo", "1.0", NOW, false, null);
		insertUser(null, null, null, false, null);
		insertUser(null, null, null, true, NOW.plusHours(24));

		assertThat(count("users")).isEqualTo(3);
	}

	@Test
	void onlyADemoExpires() {
		assertViolates("users_only_demo_expires", () -> insertUser(null, null, null, true, null));
		assertViolates("users_only_demo_expires", () -> insertUser("Ana", null, null, false, NOW));
	}

	@Test
	void aDemoHasNoNameOrPrivacyNotice() {
		assertViolates("users_demo_has_no_profile", () -> insertUser("Ana", null, null, true, NOW));
		assertViolates("users_demo_has_no_profile", () -> insertUser(null, "1.0", NOW, true, NOW));
	}

	@Test
	void thePrivacyNoticeKeepsItsVersionAndDateTogether() {
		assertViolates("users_privacy_notice_complete", () -> insertUser("Ana", "1.0", null, false, null));
		assertViolates("users_privacy_notice_complete", () -> insertUser("Ana", null, NOW, false, null));
	}

	@Test
	void anIdentityBelongsToOneUserButAnEmailCanRepeat() {
		insertIdentity(user(), "GOOGLE", "sub-1", "ana@example.com");
		UUID other = user();

		insertIdentity(other, "GOOGLE", "sub-2", "ana@example.com");

		assertViolates("user_identities_provider_sub_key",
				() -> insertIdentity(other, "GOOGLE", "sub-1", "luis@example.com"));
		assertViolates("user_identities_provider_known",
				() -> insertIdentity(other, "OTHER", "sub-3", "luis@example.com"));
	}

	@Test
	void deviceNamesHaveTheLengthOfTheContract() {
		UUID user = user();
		insertSession(user, "x");
		insertSession(user, "x".repeat(60));

		assertViolates("sessions_device_name_length", () -> insertSession(user, ""));
		assertViolates("sessions_device_name_length", () -> insertSession(user, "x".repeat(61)));
		assertViolates("security_events_device_name_length",
				() -> insertEvent(user, null, "SIGNED_IN", "x".repeat(61)));
		assertViolates("security_events_device_name_length", () -> insertEvent(user, null, "SIGNED_IN", ""));
	}

	@Test
	void aRevokedSessionHasADateAndAKnownReason() {
		UUID session = insertSession(user(), "iPhone 15");

		for (String reason : List.of("SIGNED_OUT", "CLOSED_BY_USER", "REFRESH_REUSE", "EMAIL_REMOVED")) {
			revoke(session, NOW, reason);
		}

		assertViolates("sessions_revocation_complete", () -> revoke(session, NOW, null));
		assertViolates("sessions_revocation_complete", () -> revoke(session, null, "SIGNED_OUT"));
		assertViolates("sessions_revocation_reason_known", () -> revoke(session, NOW, "OTHER"));
	}

	@Test
	void aSessionHasOneActiveRefreshTokenAndKeepsTheRotatedOnes() {
		UUID session = insertSession(user(), "iPhone 15");
		insertRefreshToken(session, hash(), "ROTATED");
		insertRefreshToken(session, hash(), "ROTATED");
		insertRefreshToken(session, hash(), "REVOKED");
		insertRefreshToken(session, hash(), "ACTIVE");

		assertViolates("refresh_tokens_one_active_per_session_idx",
				() -> insertRefreshToken(session, hash(), "ACTIVE"));
		assertViolates("refresh_tokens_state_known", () -> insertRefreshToken(session, hash(), "OTHER"));
	}

	/** Both transactions pass their own checks; the second must wait for the first and then fail. */
	@Test
	void simultaneousTransactionsCannotLeaveTwoActiveTokens() throws SQLException {
		UUID session = insertSession(user(), "iPhone 15");

		try (Connection first = dataSource.getConnection()) {
			first.setAutoCommit(false);
			try (var insert = first.prepareStatement(
					"INSERT INTO refresh_tokens (id, session_id, token_hash, state, expires_at) VALUES (?, ?, ?, 'ACTIVE', ?)")) {
				insert.setObject(1, UUID.randomUUID());
				insert.setObject(2, session);
				insert.setBytes(3, hash());
				insert.setObject(4, NOW);
				insert.executeUpdate();
			}
			CompletableFuture<Void> second = CompletableFuture
				.runAsync(() -> insertRefreshToken(session, hash(), "ACTIVE"));
			await().atMost(Duration.ofSeconds(20))
				.until(() -> count("pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'") == 1);
			first.commit();

			assertThatThrownBy(second::join).hasCauseInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("refresh_tokens_one_active_per_session_idx");
		}
		assertThat(count("refresh_tokens")).isEqualTo(1);
	}

	@Test
	void hashesAreUniqueAndExactly32Bytes() {
		UUID user = user();
		UUID session = insertSession(user, "iPhone 15");
		byte[] repeated = hash();
		insertRefreshToken(session, repeated, "ROTATED");
		insertCode(user, null, "LOGIN", repeated, "1.0");
		insertRequest(user, session, repeated, null, null);
		insertPermission(user, session, repeated);

		assertViolates("refresh_tokens_hash_key", () -> insertRefreshToken(session, repeated, "ROTATED"));
		assertViolates("login_codes_hash_key", () -> insertCode(user, null, "LOGIN", repeated, "1.0"));
		assertViolates("reauthentication_requests_hash_key", () -> insertRequest(user, session, repeated, null, null));
		assertViolates("reauthentication_permissions_hash_key", () -> insertPermission(user, session, repeated));

		for (byte[] wrong : List.of(new byte[31], new byte[33], "app_rt_".concat("a".repeat(43)).getBytes())) {
			assertViolates("refresh_tokens_hash_length", () -> insertRefreshToken(session, wrong, "ROTATED"));
			assertViolates("login_codes_hash_length", () -> insertCode(user, null, "LOGIN", wrong, "1.0"));
			assertViolates("reauthentication_requests_hash_length",
					() -> insertRequest(user, session, wrong, null, null));
			assertViolates("reauthentication_requests_nonce_length",
					() -> insertRequest(user, session, hash(), wrong, NOW));
			assertViolates("reauthentication_permissions_hash_length", () -> insertPermission(user, session, wrong));
		}
	}

	@Test
	void aLoginCodeCarriesOnlyWhatItsPurposeNeeds() {
		UUID user = user();
		UUID session = insertSession(user, "iPhone 15");
		insertCode(user, null, "LOGIN", hash(), "1.0");
		insertCode(user, session, "REAUTH", hash(), null);

		assertViolates("login_codes_reauth_has_session", () -> insertCode(user, null, "REAUTH", hash(), null));
		assertViolates("login_codes_unused_login_has_no_session",
				() -> insertCode(user, session, "LOGIN", hash(), "1.0"));
		// Once used, it remembers the session that it opened.
		jdbc.update("UPDATE login_codes SET used_at = ?, session_id = ? WHERE purpose = 'LOGIN'", NOW, session);
		assertViolates("login_codes_only_login_has_notice", () -> insertCode(user, null, "LOGIN", hash(), null));
		assertViolates("login_codes_only_login_has_notice",
				() -> insertCode(user, session, "REAUTH", hash(), "1.0"));
		assertViolates("login_codes_purpose_known", () -> insertCode(user, null, "OTHER", hash(), null));
	}

	@Test
	void reauthenticationCannotMixTheSessionOfAnotherUser() {
		UUID owner = user();
		UUID session = insertSession(owner, "iPhone 15");
		UUID intruder = user();

		assertViolates("login_codes_session_of_user", () -> insertCode(intruder, session, "REAUTH", hash(), null));
		assertViolates("reauthentication_requests_session_of_user",
				() -> insertRequest(intruder, session, hash(), null, null));
		assertViolates("reauthentication_permissions_session_of_user",
				() -> insertPermission(intruder, session, hash()));
	}

	@Test
	void openingAReauthenticationRequestUsesItAndSetsItsNonce() {
		UUID user = user();
		UUID session = insertSession(user, "iPhone 15");
		insertRequest(user, session, hash(), hash(), NOW);

		assertViolates("reauthentication_requests_used_with_nonce",
				() -> insertRequest(user, session, hash(), hash(), null));
		assertViolates("reauthentication_requests_used_with_nonce",
				() -> insertRequest(user, session, hash(), null, NOW));
	}

	@ParameterizedTest
	@ValueSource(strings = { "login_codes", "reauthentication_requests" })
	void pkceChallengesHaveTheLengthOfS256(String table) {
		UUID user = user();
		UUID session = insertSession(user, "iPhone 15");
		insertCode(user, null, "LOGIN", hash(), "1.0");
		insertRequest(user, session, hash(), null, null);

		for (int length : new int[] { 42, 44 }) {
			assertThatThrownBy(() -> jdbc.update("UPDATE " + table + " SET code_challenge = ?", "c".repeat(length)))
				.isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining(table + "_challenge_length");
		}
	}

	@Test
	void onlyADeletedAccountLeavesAnAnonymousEvent() {
		UUID user = user();
		UUID session = insertSession(user, "iPhone 15");
		insertEvent(null, null, "ACCOUNT_DELETED", null);
		insertEvent(user, session, "SIGNED_IN", "iPhone 15");

		assertViolates("security_events_only_deletion_is_anonymous",
				() -> insertEvent(user, null, "ACCOUNT_DELETED", null));
		assertViolates("security_events_only_deletion_is_anonymous",
				() -> insertEvent(null, null, "SIGNED_IN", null));
		assertViolates("security_events_deletion_has_no_details",
				() -> insertEvent(null, session, "ACCOUNT_DELETED", null));
		assertViolates("security_events_deletion_has_no_details",
				() -> insertEvent(null, null, "ACCOUNT_DELETED", "iPhone 15"));
		assertViolates("security_events_type_known", () -> insertEvent(user, null, "OTHER", null));
	}

	@Test
	void theEventTypesAreThoseOfTheContractPlusTheDeletedAccount() throws Exception {
		UUID user = user();
		List<String> contract = contractEventTypes();
		assertThat(contract).contains("SIGNED_IN").doesNotContain("ACCOUNT_DELETED");

		contract.forEach(type -> insertEvent(user, null, type, null));

		List<String> known = jdbc.queryForList(
				"""
						SELECT m[1] FROM pg_constraint, regexp_matches(pg_get_constraintdef(oid), '''([A-Z_]+)''', 'g') m
						WHERE conname = 'security_events_type_known'
						""",
				String.class);
		List<String> expected = new ArrayList<>(contract);
		expected.add("ACCOUNT_DELETED");
		assertThat(known).containsExactlyInAnyOrderElementsOf(expected);
	}

	@Test
	void deletingAUserDeletesEverythingOfThatUserAndNothingElse() {
		UUID deleted = userWithEverything("sub-1");
		userWithEverything("sub-2");
		insertEvent(null, null, "ACCOUNT_DELETED", null);
		List<String> tables = jdbc.queryForList(
				"SELECT table_name FROM information_schema.columns WHERE table_schema = 'public' AND column_name = 'user_id'",
				String.class);
		assertThat(tables).containsExactlyInAnyOrder("user_identities", "sessions", "login_codes",
				"reauthentication_requests", "reauthentication_permissions", "security_events");

		jdbc.update("DELETE FROM users WHERE id = ?", deleted);

		for (String table : tables) {
			assertThat(count(table + " WHERE user_id = '" + deleted + "'")).as(table).isZero();
			assertThat(count(table + " WHERE user_id IS NOT NULL")).as(table).isPositive();
		}
		assertThat(count("refresh_tokens")).isEqualTo(1);
		assertThat(count("users")).isEqualTo(1);
		assertThat(count("security_events WHERE type = 'ACCOUNT_DELETED'")).isEqualTo(1);
	}

	@Test
	void purgingASessionKeepsItsEvents() {
		userWithEverything("sub-1");

		jdbc.update("DELETE FROM sessions");

		assertThat(count("refresh_tokens")).isZero();
		assertThat(count("login_codes WHERE purpose = 'REAUTH'")).isZero();
		assertThat(count("reauthentication_requests")).isZero();
		assertThat(count("reauthentication_permissions")).isZero();
		assertThat(count("security_events WHERE session_id IS NOT NULL")).isEqualTo(1);
		assertThat(count("users")).isEqualTo(1);
	}

	/** Version 4 shortens the sessions that were open before it. */
	@Test
	void olderSessionsAlsoEndFifteenDaysAfterTheirLogin() {
		jdbc.execute("CREATE DATABASE before_v4");
		DriverManagerDataSource before = new DriverManagerDataSource(
				POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/before_v4"), POSTGRES.getUsername(),
				POSTGRES.getPassword());
		var flyway = Flyway.configure().dataSource(before).placeholders(Map.of("app_role", ""));
		flyway.target("3").load().migrate();
		JdbcTemplate old = new JdbcTemplate(before);
		UUID user = UUID.randomUUID();
		old.update("INSERT INTO users (id, is_demo, created_at) VALUES (?, FALSE, ?)", user, NOW);
		OffsetDateTime login = NOW.plusNanos(900_000_000);
		UUID session = oldSession(old, user, login, NOW.plusDays(40));
		UUID demo = oldSession(old, user, login, NOW.plusHours(24));

		flyway.target("4").load().migrate();

		for (String ends : List.of("SELECT expires_at FROM sessions WHERE id = ?",
				"SELECT expires_at FROM refresh_tokens WHERE session_id = ?")) {
			assertThat(old.queryForObject(ends, OffsetDateTime.class, session)).isEqualTo(NOW.plusDays(15));
			assertThat(old.queryForObject(ends, OffsetDateTime.class, demo)).isEqualTo(NOW.plusHours(24));
		}
	}

	private static UUID oldSession(JdbcTemplate old, UUID user, OffsetDateTime login, OffsetDateTime end) {
		UUID id = UUID.randomUUID();
		old.update("""
				INSERT INTO sessions (id, user_id, device_name, started_at, last_used_at, expires_at)
				VALUES (?, ?, 'iPhone 15', ?, ?, ?)
				""", id, user, login, login, end);
		old.update("INSERT INTO refresh_tokens (id, session_id, token_hash, state, expires_at) VALUES (?, ?, ?, 'ACTIVE', ?)",
				UUID.randomUUID(), id, hash(), end);
		return id;
	}

	/** Exact lists, so that a review sees any new column. Those that accept null end in "?". */
	@ParameterizedTest
	@CsvSource({
			"users, 'id name? privacy_notice_version? privacy_notice_accepted_at? is_demo expires_at? created_at'",
			"user_identities, 'id user_id provider sub email'",
			"sessions, 'id user_id device_name started_at last_used_at expires_at revoked_at? revocation_reason?'",
			"refresh_tokens, 'id session_id token_hash state expires_at'",
			"login_codes, 'id user_id session_id? purpose code_hash code_challenge redirect_uri privacy_notice_version? expires_at used_at?'",
			"reauthentication_requests, 'id user_id session_id request_hash code_challenge redirect_uri state nonce_hash? expires_at used_at?'",
			"reauthentication_permissions, 'id user_id session_id permission_hash expires_at used_at?'",
			"security_events, 'id user_id? session_id? type device_name? occurred_at'" })
	void tablesHaveOnlyTheseColumns(String table, String columns) {
		assertThat(jdbc.queryForList(
				"""
						SELECT column_name || CASE is_nullable WHEN 'YES' THEN '?' ELSE '' END
						FROM information_schema.columns WHERE table_schema = 'public' AND table_name = ?
						""",
				String.class, table))
			.containsExactlyInAnyOrder(columns.split(" "));
	}

	@Test
	void theEmailIsStoredOnceAndNoColumnHoldsAnIpOrAPlainToken() {
		assertThat(jdbc.queryForList(
				"SELECT table_name FROM information_schema.columns WHERE table_schema = 'public' AND column_name LIKE '%email%'",
				String.class))
			.containsExactly("user_identities");
		assertThat(jdbc.queryForList(
				"""
						SELECT table_name || '.' || column_name FROM information_schema.columns
						WHERE table_schema = 'public' AND (data_type IN ('inet', 'cidr')
							OR column_name ~ '(^|_)(ip|address|token|nonce|permission|code|secret)$'
							OR (column_name LIKE '%hash' AND data_type <> 'bytea'))
						""",
				String.class))
			.isEmpty();
	}

	/** ADR 0012. The purge searches by date, except refresh tokens, which go with their session. */
	@ParameterizedTest
	@CsvSource({ "users, expires_at", "sessions, expires_at", "sessions, revoked_at", "login_codes, expires_at",
			"reauthentication_requests, expires_at", "reauthentication_permissions, expires_at",
			"security_events, occurred_at", "refresh_tokens, session_id", "sessions, user_id",
			"user_identities, user_id", "security_events, 'user_id, occurred_at DESC'" })
	void everyMeasuredIndexExists(String table, String column) {
		assertThat(jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE schemaname = 'public' AND tablename = ?",
				String.class, table))
			.anyMatch(index -> index.startsWith("CREATE INDEX") && index.contains("(" + column + ")"));
	}

	private static UUID userWithEverything(String sub) {
		UUID user = user();
		insertIdentity(user, "GOOGLE", sub, "ana@example.com");
		UUID session = insertSession(user, "iPhone 15");
		insertRefreshToken(session, hash(), "ACTIVE");
		insertCode(user, null, "LOGIN", hash(), "1.0");
		insertCode(user, session, "REAUTH", hash(), null);
		insertRequest(user, session, hash(), null, null);
		insertPermission(user, session, hash());
		insertEvent(user, session, "SIGNED_IN", "iPhone 15");
		return user;
	}

	private static UUID user() {
		return insertUser("Ana Ejemplo", "1.0", NOW, false, null);
	}

	private static UUID insertUser(String name, String notice, OffsetDateTime acceptedAt, boolean demo,
			OffsetDateTime expiresAt) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO users (id, name, privacy_notice_version, privacy_notice_accepted_at, is_demo, expires_at,
					created_at) VALUES (?, ?, ?, ?, ?, ?, ?)
				""", id, name, notice, acceptedAt, demo, expiresAt, NOW);
		return id;
	}

	private static void insertIdentity(UUID user, String provider, String sub, String email) {
		jdbc.update("INSERT INTO user_identities (id, user_id, provider, sub, email) VALUES (?, ?, ?, ?, ?)",
				UUID.randomUUID(), user, provider, sub, email);
	}

	private static UUID insertSession(UUID user, String deviceName) {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO sessions (id, user_id, device_name, started_at, last_used_at, expires_at)
				VALUES (?, ?, ?, ?, ?, ?)
				""", id, user, deviceName, NOW, NOW, NOW.plusDays(30));
		return id;
	}

	private static void revoke(UUID session, OffsetDateTime at, String reason) {
		jdbc.update("UPDATE sessions SET revoked_at = ?, revocation_reason = ? WHERE id = ?", at, reason, session);
	}

	private static void insertRefreshToken(UUID session, byte[] hash, String state) {
		jdbc.update("INSERT INTO refresh_tokens (id, session_id, token_hash, state, expires_at) VALUES (?, ?, ?, ?, ?)",
				UUID.randomUUID(), session, hash, state, NOW.plusDays(30));
	}

	private static void insertCode(UUID user, UUID session, String purpose, byte[] hash, String notice) {
		jdbc.update("""
				INSERT INTO login_codes (id, user_id, session_id, purpose, code_hash, code_challenge, redirect_uri,
					privacy_notice_version, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", UUID.randomUUID(), user, session, purpose, hash, CHALLENGE, REDIRECT, notice, NOW.plusSeconds(60));
	}

	private static void insertRequest(UUID user, UUID session, byte[] hash, byte[] nonceHash, OffsetDateTime usedAt) {
		jdbc.update("""
				INSERT INTO reauthentication_requests (id, user_id, session_id, request_hash, code_challenge, redirect_uri,
					state, nonce_hash, expires_at, used_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", UUID.randomUUID(), user, session, hash, CHALLENGE, REDIRECT, "s".repeat(43), nonceHash,
				NOW.plusMinutes(5), usedAt);
	}

	private static void insertPermission(UUID user, UUID session, byte[] hash) {
		jdbc.update("""
				INSERT INTO reauthentication_permissions (id, user_id, session_id, permission_hash, expires_at)
				VALUES (?, ?, ?, ?, ?)
				""", UUID.randomUUID(), user, session, hash, NOW.plusMinutes(5));
	}

	private static void insertEvent(UUID user, UUID session, String type, String deviceName) {
		jdbc.update("""
				INSERT INTO security_events (id, user_id, session_id, type, device_name, occurred_at)
				VALUES (?, ?, ?, ?, ?, ?)
				""", UUID.randomUUID(), user, session, type, deviceName, NOW);
	}

	/** Any 32 bytes that do not repeat; no test needs the value behind them. */
	private static byte[] hash() {
		byte[] hash = new byte[32];
		System.arraycopy(UUID.randomUUID().toString().getBytes(), 0, hash, 0, 32);
		return hash;
	}

	private static int count(String from) {
		return jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
	}

	private static void assertViolates(String constraint, ThrowingCallable statement) {
		assertThatThrownBy(statement).isInstanceOf(DataIntegrityViolationException.class)
			.hasMessageContaining("\"" + constraint + "\"");
	}

	@SuppressWarnings("unchecked")
	private static List<String> contractEventTypes() throws Exception {
		Object node = new Yaml().load(Files.readString(Path.of("../api/openapi.yaml")));
		for (String key : List.of("components", "schemas", "SecurityEvent", "properties", "type", "enum")) {
			node = ((Map<String, Object>) node).get(key);
		}
		return (List<String>) node;
	}

}
