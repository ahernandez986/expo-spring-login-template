package com.example.starter.auth.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.starter.auth.application.RecentRevocations;
import com.example.starter.auth.application.RefreshTokenFormat;
import com.example.starter.auth.domain.AccessTokenClaims;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSObject;
import com.nimbusds.jose.Payload;
import com.nimbusds.jose.crypto.ECDSASigner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.FileSystemResource;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/** The values of application.yml that make the login the one of this application. */
class AuthSettingsTests {

	private static final Path MAIN = Path.of("src/main/resources/application.yml");

	private static final String RANDOM = "x".repeat(43);

	/** A token of a session opened before these values moved to the configuration. */
	@Test
	void theTokensAlreadyIssuedKeepWorking() {
		with(Map.of()).run(context -> {
			long now = context.getBean(Clock.class).instant().getEpochSecond();
			Map<String, Object> claims = Map.of("iss", "starter", "aud", "starter-api", "sub",
					UUID.randomUUID().toString(), "sid", UUID.randomUUID().toString(), "demo", false, "iat", now, "nbf",
					now, "exp", now + 900);
			var key = context.getBean(SigningKeys.class).active();
			JWSObject token = new JWSObject(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(key.getKeyID()).build(),
					new Payload(claims));
			token.sign(new ECDSASigner(key));

			assertThat(context.getBean(JwtDecoder.class).decode(token.serialize())).isNotNull();
			assertThat(context.getBean(RefreshTokenFormat.class).matches("app_rt_" + RANDOM)).isTrue();
		});
	}

	@ParameterizedTest
	@CsvSource({ "auth.tokens.issuer, ''", "auth.tokens.issuer, ' '", "auth.tokens.issuer, Private Text",
			"auth.tokens.issuer, https://example.com", "auth.tokens.issuer, -private", "auth.tokens.audience, ''",
			"auth.tokens.audience, private_text", "auth.tokens.refresh-prefix, ''", "auth.tokens.refresh-prefix, p",
			"auth.tokens.refresh-prefix, 1private", "auth.tokens.refresh-prefix, private_",
			"auth.tokens.refresh-prefix, privatetext", "auth.tokens.refresh-prefix, '.*'" })
	void anEmptyOrWrongNameStopsTheStart(String setting, String value) {
		with(Map.of(setting, value)).run(context -> assertThat(context).getFailure()
			.rootCause()
			.hasMessageStartingWith(setting + " must have")
			.hasMessageNotContaining("rivate"));
	}

	@ParameterizedTest
	@CsvSource({ "routes.login-start.per-address, 0, per-address must be", "routes.refresh.global, 29, global cannot",
			"routes.demo.period, 86400, every period", "routes.demo.period, 10ms, every period",
			"routes.demo.period, 59s, every period", "routes.demo.period, 25h, every period",
			"routes.demo.period, '', every period", "sessions.refresh.attempts, 0, attempts must be",
			"sessions.requests.period, 0, every period", "sessions.reauthentication.period, -10m, every period" })
	void aWrongLimitStopsTheStart(String setting, String value, String reason) {
		with(Map.of("auth.limits." + setting, value)).run(context -> assertThat(context).getFailure()
			.rootCause()
			.hasMessageStartingWith("auth.limits is invalid: " + reason));
	}

	/** Spring would read milliseconds, which leaves almost no limit. */
	@Test
	void aPeriodWithoutAUnitIsInMinutes() {
		with(Map.of("auth.limits.routes.demo.period", "10", "auth.limits.sessions.refresh.period", "20"))
			.run(context -> {
				AttemptLimitSettings limits = context.getBean(AttemptLimitSettings.class);
				assertThat(limits.routes().get(PublicRoute.DEMO).period()).isEqualTo(Duration.ofMinutes(10));
				assertThat(limits.sessions().refresh().period()).isEqualTo(Duration.ofMinutes(20));
			});
	}

	/** Spring would otherwise ignore a name with a typing error, and the limit with it. */
	@ParameterizedTest
	@ValueSource(strings = { "routes.other.per-address", "routes.demo.per-adress", "sessions.other.attempts", "other" })
	void anUnknownLimitStopsTheStart(String setting) {
		with(Map.of("auth.limits." + setting, "1")).run(context -> assertThat(context).hasFailed());
	}

	@ParameterizedTest
	@CsvSource({ "issuer:, auth.tokens.issuer", "audience:, auth.tokens.audience",
			"refresh-prefix:, auth.tokens.refresh-prefix", "login-start: { per, routes needs LOGIN_START",
			"login-exchange: { per, routes needs LOGIN_EXCHANGE",
			"reauthentication-start: { per, routes needs REAUTHENTICATION_START",
			"refresh: { per, routes needs REFRESH", "demo: { per, routes needs DEMO",
			"refresh: { attempts, sessions needs refresh", "reauthentication: { attempts, sessions needs refresh",
			"requests: { attempts, sessions needs refresh" })
	void aMissingValueStopsTheStart(String line, String reason) throws Exception {
		String complete = Files.readString(MAIN);
		String without = complete.replaceAll("(?m)^ +" + Pattern.quote(line) + ".*\\R", "");
		assertThat(without).isNotEqualTo(complete);
		Path file = Files.createTempFile("application", ".yml");
		try {
			Files.writeString(file, without);

			with(file, Map.of()).run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining(reason));
		}
		finally {
			Files.delete(file);
		}
	}

	/** Two applications never share a key. If it happened, their names would still keep them apart. */
	@Test
	void theTokenOfAnotherApplicationIsRejected() {
		SigningKeys keys = SigningKeys.temporary();
		TokenIdentity own = new TokenIdentity("invented-app", "invented-app-api");
		Clock clock = Clock.systemUTC();
		JwtDecoder decoder = AccessTokenConfiguration.decoder(keys, own, clock, new RecentRevocations(clock));

		for (TokenIdentity other : List.of(new TokenIdentity("other-app", "invented-app-api"),
				new TokenIdentity("invented-app", "other-app-api"))) {
			String token = token(keys, other, clock);

			assertThatExceptionOfType(BadJwtException.class).isThrownBy(() -> decoder.decode(token));
		}
		assertThat(decoder.decode(token(keys, own, clock))).isNotNull();
	}

	/** The contract, the app and gitleaks cannot read application.yml. */
	@Test
	void everyoneKnowsTheSamePrefix() throws Exception {
		String prefix = binder().bind("auth.tokens.refresh-prefix", String.class).get();
		String pattern = "^" + prefix + "_rt_[A-Za-z0-9_-]{43}$";

		assertThat(Files.readString(Path.of("../api/openapi.yaml"))).contains("pattern: '" + pattern + "'");
		assertThat(Files.readString(Path.of("../mobile/src/session/session.ts"))).contains("/" + pattern + "/");

		String gitleaks = Files.readString(Path.of("../.gitleaks.toml"));
		Matcher rule = Pattern.compile("regex = '''(.+_.+)'''\\Rkeywords = \\[(.+)]").matcher(gitleaks);
		assertThat(rule.find()).isTrue();
		assertThat(prefix + "_rt_" + RANDOM).containsPattern(rule.group(1));
		assertThat(rule.group(2)).contains("\"" + prefix + "_rt_\"");
	}

	/** The approved limits, as the application reads them. */
	static AttemptLimitSettings limits() {
		return binder().bind("auth.limits", AttemptLimitSettings.class).get();
	}

	private static String token(SigningKeys keys, TokenIdentity identity, Clock clock) {
		return new JwtAccessTokenSigner(keys, identity).sign(AccessTokenClaims.forUser(UUID.randomUUID(),
				UUID.randomUUID(), "invented-1", clock.instant().plusSeconds(3600), clock.instant()));
	}

	private static Binder binder() {
		MutablePropertySources sources = new MutablePropertySources();
		load(MAIN, sources);
		return new Binder(ConfigurationPropertySources.from(sources));
	}

	private static void load(Path file, MutablePropertySources sources) {
		try {
			new YamlPropertySourceLoader().load("main", new FileSystemResource(file)).forEach(sources::addLast);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static ApplicationContextRunner with(Map<String, Object> values) {
		return with(MAIN, values);
	}

	/** Reads the real application.yml, without the settings of the tests. */
	private static ApplicationContextRunner with(Path file, Map<String, Object> values) {
		return new ApplicationContextRunner().withInitializer(context -> {
			var sources = context.getEnvironment().getPropertySources();
			sources.addFirst(new MapPropertySource("key", Map.of("AUTH_TEMPORARY_KEY_ALLOWED", "true")));
			sources.addFirst(new MapPropertySource("values", values));
			load(file, sources);
		}).withUserConfiguration(AccessTokenConfiguration.class, AttemptLimitsConfiguration.class);
	}

}
