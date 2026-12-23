package com.example.starter.auth.adapter;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistration.ClientSettings;

/**
 * Configuration of the Google login. Without any variable the login is turned off; with only some of
 * them the application does not start.
 *
 * @param client null when the login is turned off
 * @param appRedirectUris the only addresses that can receive a login code
 */
record GoogleLogin(ClientRegistration client, Set<String> appRedirectUris) {

	static final String REGISTRATION_ID = "google";

	static final String START_PATH = "/api/v1/auth/google/start";

	static final String CALLBACK_PATH = "/api/v1/auth/google/callback";

	static GoogleLogin parse(String clientId, String clientSecret, String callbackUri, String appRedirectUris) {
		List<String> values = List.of(clientId, clientSecret, callbackUri, appRedirectUris);
		if (values.stream().allMatch(String::isBlank)) {
			return new GoogleLogin(null, Set.of());
		}
		if (values.stream().anyMatch(String::isBlank)) {
			throw new IllegalStateException("The Google login needs AUTH_GOOGLE_CLIENT_ID, AUTH_GOOGLE_CLIENT_SECRET, "
					+ "AUTH_GOOGLE_CALLBACK_URI and AUTH_APP_REDIRECT_URIS, or none of them to turn it off");
		}
		String callback = callbackUri.strip();
		if (!isCallback(callback)) {
			throw new IllegalStateException(
					"AUTH_GOOGLE_CALLBACK_URI must be the HTTPS address of this API, or localhost, with the path "
							+ CALLBACK_PATH);
		}
		Set<String> addresses = Stream.of(appRedirectUris.split(",", -1)).map(String::strip).collect(Collectors.toUnmodifiableSet());
		if (!addresses.stream().allMatch(GoogleLogin::isPlainAddress)) {
			throw new IllegalStateException(
					"AUTH_APP_REDIRECT_URIS must be complete addresses separated by commas, without query or fragment");
		}
		return new GoogleLogin(client(clientId.strip(), clientSecret.strip(), callback), addresses);
	}

	boolean enabled() {
		return client != null;
	}

	/**
	 * Fixed addresses, from the discovery document of Google, so that starting does not depend on the
	 * network. Without the user info address, only the ID token is read.
	 */
	private static ClientRegistration client(String id, String secret, String callbackUri) {
		return CommonOAuth2Provider.GOOGLE.getBuilder(REGISTRATION_ID)
			.clientId(id)
			.clientSecret(secret)
			.redirectUri(callbackUri)
			.tokenUri("https://oauth2.googleapis.com/token")
			.userInfoUri(null)
			.clientSettings(ClientSettings.builder().requireProofKey(true).build())
			.build();
	}

	private static boolean isCallback(String value) {
		if (!isPlainAddress(value)) {
			return false;
		}
		URI uri = URI.create(value);
		return CALLBACK_PATH.equals(uri.getPath())
				&& ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()) && "localhost".equals(uri.getHost()));
	}

	/** The code and the state are added as the query, so the address cannot have its own. */
	private static boolean isPlainAddress(String value) {
		try {
			URI uri = new URI(value);
			return uri.getScheme() != null && uri.getHost() != null && uri.getRawUserInfo() == null
					&& uri.getRawQuery() == null && uri.getRawFragment() == null;
		}
		catch (URISyntaxException ex) {
			return false;
		}
	}

	/** Records print their fields, and the client contains its secret. */
	@Override
	public String toString() {
		return "GoogleLogin[enabled=" + enabled() + "]";
	}

}
