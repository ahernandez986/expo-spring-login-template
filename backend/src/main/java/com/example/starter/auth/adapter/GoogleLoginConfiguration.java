package com.example.starter.auth.adapter;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;

import com.example.starter.auth.adapter.PendingLogin.LoginError;
import com.example.starter.auth.adapter.PendingLogin.Purpose.Reauthenticate;
import com.example.starter.auth.adapter.PendingLogin.Purpose.SignIn;
import com.example.starter.auth.adapter.RejectionLog.Rejection;
import com.example.starter.auth.application.AuthorizedEmails;
import com.example.starter.auth.application.FinishLogin;
import com.example.starter.auth.application.GoogleAccount;
import com.example.starter.auth.application.Reauthentication;
import com.example.starter.auth.application.Reauthentication.Outcome;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.client.RestClient;

/** Completes the login with Google and returns to the app with a one-time code (docs/adr/0004). */
@Configuration(proxyBeanMethods = false)
class GoogleLoginConfiguration {

	private static final Logger LOG = LoggerFactory.getLogger(GoogleLoginConfiguration.class);

	@Bean
	GoogleLogin googleLogin(@Value("${auth.google.client-id}") String clientId,
			@Value("${auth.google.client-secret}") String clientSecret,
			@Value("${auth.google.callback-uri}") String callbackUri,
			@Value("${auth.app-redirect-uris}") String appRedirectUris) {
		return GoogleLogin.parse(clientId, clientSecret, callbackUri, appRedirectUris);
	}

	@Bean
	AuthorizedEmails authorizedEmails(@Value("${auth.allowed-emails}") String list) {
		return AuthorizedEmails.parse(list);
	}

	@Bean
	PendingLoginRepository pendingLoginRepository() {
		return new PendingLoginRepository();
	}

	/** Only the callback. Every other route belongs to SecurityConfiguration. */
	@Bean
	@Order(1)
	@ConditionalOnWebApplication(type = Type.SERVLET)
	SecurityFilterChain googleCallback(HttpSecurity http, GoogleLogin google, PendingLoginRepository pendingLogins,
			FinishLogin finishLogin, Reauthentication reauthentication, RejectionLog rejections) throws Exception {
		SecurityConfiguration.stateless(http)
			.securityMatchers(routes -> routes.requestMatchers(HttpMethod.GET, GoogleLogin.CALLBACK_PATH))
			.authorizeHttpRequests(requests -> requests.anyRequest().denyAll())
			// With the login turned off, no login can be known.
			.exceptionHandling(errors -> errors.authenticationEntryPoint(
					(request, response, ex) -> response.sendError(HttpStatus.BAD_REQUEST.value())));
		if (google.enabled()) {
			http.oauth2Login(login -> login.loginProcessingUrl(GoogleLogin.CALLBACK_PATH)
				.clientRegistrationRepository(new InMemoryClientRegistrationRepository(google.client()))
				.authorizedClientRepository(new NoAuthorizedClients())
				.authorizationEndpoint(endpoint -> endpoint.authorizationRequestRepository(pendingLogins))
				.tokenEndpoint(endpoint -> endpoint.accessTokenResponseClient(tokenClient()))
				.successHandler((request, response, authentication) -> returnToApp(finishLogin, reauthentication,
						rejections, request, response, authentication))
				.failureHandler((request, response, ex) -> returnToAppWithoutLogin(rejections, request, response, ex)));
		}
		return http.build();
	}

	private static void returnToApp(FinishLogin finishLogin, Reauthentication reauthentication, RejectionLog rejections,
			HttpServletRequest request, HttpServletResponse response, Authentication authentication) throws IOException {
		PendingLogin pending = PendingLoginRepository.finished(request).orElseThrow();
		OidcUser user = (OidcUser) authentication.getPrincipal();
		String destination;
		try {
			destination = switch (pending.purpose()) {
				case SignIn login -> signIn(finishLogin, rejections, pending, login, user);
				case Reauthenticate started -> reauthenticate(reauthentication, rejections, pending, started, user);
			};
		}
		catch (RuntimeException ex) {
			// Without the message, which can contain personal data.
			LOG.error("A login completed with Google could not be saved: {}", ex.getClass().getName());
			destination = pending.failure(LoginError.FAILED);
		}
		response.sendRedirect(destination);
	}

	private static String signIn(FinishLogin finishLogin, RejectionLog rejections, PendingLogin pending,
			SignIn login, OidcUser user) {
		GoogleAccount account = new GoogleAccount(user.getSubject(), user.getEmail(),
				Boolean.TRUE.equals(user.getEmailVerified()), user.getFullName());
		Optional<String> code = finishLogin.finish(account, login.codeChallenge(), pending.redirectUri(),
				login.privacyNoticeVersion());
		if (code.isEmpty()) {
			// Nothing else about the person remains.
			rejections.count(Rejection.UNAUTHORIZED_ACCOUNT);
		}
		return code.map(pending::success).orElseGet(() -> pending.failure(LoginError.UNAUTHORIZED_ACCOUNT));
	}

	private static String reauthenticate(Reauthentication reauthentication, RejectionLog rejections,
			PendingLogin pending, Reauthenticate started, OidcUser user) {
		return switch (reauthentication.finish(started.requestId(), user.getSubject(), user.getNonce(),
				user.getIssuedAt())) {
			case Outcome.Approved approved -> pending.success(approved.code());
			case Outcome.Rejected rejected -> {
				boolean otherAccount = rejected == Outcome.Rejected.OTHER_ACCOUNT;
				rejections.count(otherAccount ? Rejection.OTHER_ACCOUNT : Rejection.REAUTHENTICATION);
				yield pending.failure(otherAccount ? LoginError.UNAUTHORIZED_ACCOUNT : LoginError.FAILED);
			}
		};
	}

	private static void returnToAppWithoutLogin(RejectionLog rejections, HttpServletRequest request,
			HttpServletResponse response, AuthenticationException ex) throws IOException {
		PendingLogin pending = PendingLoginRepository.finished(request).orElse(null);
		if (pending == null) {
			response.sendError(HttpStatus.BAD_REQUEST.value());
			return;
		}
		boolean cancelled = ex instanceof OAuth2AuthenticationException oauth
				&& OAuth2ErrorCodes.ACCESS_DENIED.equals(oauth.getError().getErrorCode());
		if (!cancelled) {
			// Without the error code or the message, which come from outside.
			rejections.count(Rejection.GOOGLE_FAILURE);
		}
		response.sendRedirect(pending.failure(cancelled ? LoginError.CANCELLED : LoginError.FAILED));
	}

	/** The one of Spring Security waits without a limit. */
	private static OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenClient() {
		SimpleClientHttpRequestFactory connections = new SimpleClientHttpRequestFactory();
		connections.setConnectTimeout(Duration.ofSeconds(5));
		connections.setReadTimeout(Duration.ofSeconds(10));
		RestClientAuthorizationCodeTokenResponseClient client = new RestClientAuthorizationCodeTokenResponseClient();
		client.setRestClient(RestClient.builder().requestFactory(connections).configureMessageConverters(converters -> {
			converters.addCustomConverter(new FormHttpMessageConverter());
			converters.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter());
		}).defaultStatusHandler(new OAuth2ErrorResponseErrorHandler()).build());
		return client;
	}

	/** By default Spring Boot keeps the access token of Google in memory. */
	private static class NoAuthorizedClients implements OAuth2AuthorizedClientRepository {

		@Override
		public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String registrationId,
				Authentication principal, HttpServletRequest request) {
			return null;
		}

		@Override
		public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
				HttpServletRequest request, HttpServletResponse response) {
			// Nothing else is asked of Google, so its token is discarded.
		}

		@Override
		public void removeAuthorizedClient(String registrationId, Authentication principal,
				HttpServletRequest request, HttpServletResponse response) {
			// Nothing is stored.
		}

	}

}
