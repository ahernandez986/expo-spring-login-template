package com.example.starter.auth.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import com.example.starter.auth.application.AuthorizedEmails;
import com.example.starter.auth.application.PrivacyNotice;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.FileSystemResource;

class GoogleLoginSettingsTests {

	private static final String CALLBACK = "https://api.example.com/api/v1/auth/google/callback";

	private static final String APP = "exp://192.0.2.10:8081/--/auth";

	@Test
	void withoutVariablesTheLoginIsOff() {
		assertThat(GoogleLogin.parse("", " ", "", "").enabled()).isFalse();
	}

	@ParameterizedTest
	@CsvSource({ "'', private-text, " + CALLBACK + ", " + APP, "id, '', " + CALLBACK + ", " + APP,
			"id, private-text, '', " + APP, "id, private-text, " + CALLBACK + ", ''" })
	void aPartialConfigurationDoesNotStart(String id, String secret, String callback, String app) {
		assertThatIllegalStateException().isThrownBy(() -> GoogleLogin.parse(id, secret, callback, app))
			.withMessageContaining("AUTH_GOOGLE_CLIENT_ID")
			.withMessageNotContaining("private-text");
	}

	@ParameterizedTest
	@ValueSource(strings = { "http://api.example.com/api/v1/auth/google/callback", "https://api.example.com/other",
			CALLBACK + "?x=1", "https://user@api.example.com/api/v1/auth/google/callback", "not an address" })
	void theCallbackMustBeOurs(String callback) {
		assertThatIllegalStateException().isThrownBy(() -> GoogleLogin.parse("id", "secret", callback, APP))
			.withMessageContaining("AUTH_GOOGLE_CALLBACK_URI");
	}

	@ParameterizedTest
	@ValueSource(strings = { APP + ",", APP + "?x=1", APP + "#x", "192.0.2.10:8081", "not an address" })
	void theAddressesOfTheAppMustBeComplete(String app) {
		assertThatIllegalStateException().isThrownBy(() -> GoogleLogin.parse("id", "secret", CALLBACK, app))
			.withMessageContaining("AUTH_APP_REDIRECT_URIS");
	}

	@Test
	void theAddressesOfGoogleAreTheOnesItPublishes() {
		var google = GoogleLogin.parse("id", "secret", CALLBACK, APP).client().getProviderDetails();

		assertThat(google.getIssuerUri()).isEqualTo("https://accounts.google.com");
		assertThat(google.getAuthorizationUri()).isEqualTo("https://accounts.google.com/o/oauth2/v2/auth");
		assertThat(google.getTokenUri()).isEqualTo("https://oauth2.googleapis.com/token");
		assertThat(google.getJwkSetUri()).isEqualTo("https://www.googleapis.com/oauth2/v3/certs");
		assertThat(google.getUserInfoEndpoint().getUri()).isNull();
	}

	@Test
	void withoutAListOfEmailsTheApplicationStartsAndNobodyEnters() {
		with(Map.of()).run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context.getBean(AuthorizedEmails.class).include("persona_inventada@gmail.com")).isFalse();
		});
	}

	@Test
	void aWrongListOfEmailsStopsTheStartWithoutRepeatingIt() {
		with(Map.of("AUTH_ALLOWED_EMAILS", "private-text")).run(context -> assertThat(context).getFailure()
			.rootCause()
			.hasMessageContaining("AUTH_ALLOWED_EMAILS")
			.hasMessageNotContaining("private-text"));
	}

	@Test
	void theLoginNeedsTheContactOfThePrivacyNotice() {
		Map<String, Object> google = Map.of("AUTH_GOOGLE_CLIENT_ID", "id", "AUTH_GOOGLE_CLIENT_SECRET", "private-text",
				"AUTH_GOOGLE_CALLBACK_URI", CALLBACK, "AUTH_APP_REDIRECT_URIS", APP);
		with(google).run(context -> assertThat(context).getFailure()
			.rootCause()
			.hasMessageContaining("PRIVACY_CONTACT_EMAIL is missing"));

		Map<String, Object> complete = new HashMap<>(google);
		complete.put("PRIVACY_CONTACT_EMAIL", "contacto_inventado@example.com");
		with(complete).run(context -> assertThat(context.getBean(PrivacyNotice.class).content())
			.contains("contacto_inventado@example.com"));
	}

	/** Reads the real application.yml, without the settings of the tests. */
	private static ApplicationContextRunner with(Map<String, Object> variables) {
		return new ApplicationContextRunner().withInitializer(context -> {
			var sources = context.getEnvironment().getPropertySources();
			sources.addFirst(new MapPropertySource("variables", variables));
			try {
				new YamlPropertySourceLoader()
					.load("main", new FileSystemResource("src/main/resources/application.yml"))
					.forEach(sources::addLast);
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
		}).withUserConfiguration(GoogleLoginConfiguration.class, PrivacyNoticeConfiguration.class);
	}

	@Test
	void theSecretIsNotPrinted() {
		GoogleLogin login = GoogleLogin.parse("id", "private-text", CALLBACK, APP + " , exp://192.0.2.11:8081");

		assertThat(login.appRedirectUris()).containsExactlyInAnyOrder(APP, "exp://192.0.2.11:8081");
		assertThat(login).hasToString("GoogleLogin[enabled=true]");
	}

}
