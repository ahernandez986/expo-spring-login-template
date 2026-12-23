package com.example.starter.auth.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.OctetSequenceKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.FileSystemResource;

@ExtendWith(OutputCaptureExtension.class)
class SigningKeysTests {

	/** Reads the real application.yml, without the settings of the tests. */
	private final ApplicationContextRunner application = new ApplicationContextRunner()
		.withInitializer(context -> {
			try {
				new YamlPropertySourceLoader()
					.load("main", new FileSystemResource("src/main/resources/application.yml"))
					.forEach(context.getEnvironment().getPropertySources()::addLast);
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
		})
		.withUserConfiguration(AccessTokenConfiguration.class);

	@Test
	void theApplicationDoesNotStartWithoutAKey() {
		application.run(context -> assertThat(context).getFailure()
			.rootCause()
			.hasMessageContaining("AUTH_SIGNING_KEYS is missing"));
	}

	@Test
	void aTemporaryKeyNeedsItsSetting(CapturedOutput output) {
		with(Map.of("AUTH_TEMPORARY_KEY_ALLOWED", "true")).run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(output).contains("temporary key");
			assertThat(context.getBean(SigningKeys.class).active().isPrivate()).isTrue();
		});
	}

	@Test
	void theConfiguredKeyWinsOverATemporaryOne() {
		ECKey key = key("one");
		with(Map.of("AUTH_TEMPORARY_KEY_ALLOWED", "true", "AUTH_SIGNING_KEYS", json(key)))
			.run(context -> assertThat(context.getBean(SigningKeys.class).active().getKeyID()).isEqualTo("one"));
	}

	@Test
	void anInvalidSetStopsTheApplicationWithoutShowingIt(CapturedOutput output) {
		ECKey key = key("one");
		String broken = json(key).replace("}]}", "");
		with(Map.of("AUTH_TEMPORARY_KEY_ALLOWED", "true", "AUTH_SIGNING_KEYS", broken)).run(context -> {
			assertThat(context).hasFailed();
			assertThat(context.getStartupFailure()).hasStackTraceContaining("AUTH_SIGNING_KEYS is invalid");
			assertThat(stackTrace(context.getStartupFailure()) + output).doesNotContain(key.getD().toString());
		});
	}

	@Test
	void onlyTheActiveKeyIsPrivateAndNoOtherFieldIsKept() throws Exception {
		ECKey active = new ECKey.Builder(key("new")).x509CertURL(java.net.URI.create("https://example.com")).build();
		SigningKeys keys = SigningKeys.parse(json(key("old").toPublicJWK(), active));

		assertThat(keys.active().getKeyID()).isEqualTo("new");
		assertThat(keys.verification().getKeys()).extracting(JWK::getKeyID).containsExactly("old", "new");
		assertThat(keys.verification().toString(false)).doesNotContain("\"d\"", "x5u");
		assertThat(keys.toString()).doesNotContain(active.getD().toString());
	}

	@Test
	void duringARotationBothKeysArePublished() {
		SigningKeys keys = SigningKeys.parse(json(key("new"), key("old").toPublicJWK()));

		assertThat(new JwksController(keys).jwks().get("keys")).asInstanceOf(InstanceOfAssertFactories.list(Map.class))
			.allSatisfy(key -> assertThat(key).containsOnlyKeys("kty", "crv", "x", "y", "kid", "use", "alg"))
			.extracting(key -> key.get("kid"))
			.containsExactly("new", "old");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource
	void invalidSetsAreRejected(String reason, Supplier<String> set) {
		assertThat(catchThrowable(() -> SigningKeys.parse(set.get()))).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(reason)
			.hasNoCause();
	}

	static Stream<Arguments> invalidSetsAreRejected() {
		return Stream.of(invalid("not a JWK Set", () -> "invented"), //
				invalid("not a JWK Set", () -> "{}"), //
				invalid("private part", () -> "{\"keys\":[]}"),
				invalid("private part", () -> json(key("one").toPublicJWK())),
				invalid("only the active key", () -> json(key("one"), key("two"))),
				invalid("own kid", () -> json(key("one"), key("one").toPublicJWK())), //
				invalid("own kid", () -> json(key(null))), //
				invalid("own kid", () -> json(key(" "))),
				invalid("P-256", () -> json(generate(() -> new ECKeyGenerator(Curve.P_384).keyID("one").generate()))),
				invalid("P-256", () -> json(generate(() -> new RSAKeyGenerator(2048).keyID("one").generate()))),
				invalid("P-256",
						() -> json(key("one"),
								generate(() -> new OctetSequenceKeyGenerator(256).keyID("two").generate()))),
				invalid("ES256",
						() -> json(new ECKey.Builder(key("one")).algorithm(JWSAlgorithm.ES384).build())),
				invalid("ES256", () -> json(new ECKey.Builder(key("one")).keyUse(KeyUse.ENCRYPTION).build())),
				invalid("does not match",
						() -> json(key("one")).replaceFirst("\"d\":\"[^\"]+\"", "\"d\":\"" + key("two").getD() + "\"")));
	}

	private static Arguments invalid(String reason, Supplier<String> set) {
		return Arguments.of(reason, set);
	}

	private ApplicationContextRunner with(Map<String, Object> environment) {
		return application.withInitializer(context -> context.getEnvironment()
			.getPropertySources()
			.addFirst(new MapPropertySource("environment", environment)));
	}

	private static String json(JWK... keys) {
		return new JWKSet(List.of(keys)).toString(false);
	}

	private static ECKey key(String id) {
		return (ECKey) generate(() -> new ECKeyGenerator(Curve.P_256).keyID(id).generate());
	}

	private interface Generator {

		JWK generate() throws JOSEException;

	}

	private static JWK generate(Generator generator) {
		try {
			return generator.generate();
		}
		catch (JOSEException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static String stackTrace(Throwable failure) {
		var text = new java.io.StringWriter();
		failure.printStackTrace(new java.io.PrintWriter(text));
		return text.toString();
	}

}
