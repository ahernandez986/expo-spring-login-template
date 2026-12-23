package com.example.starter.auth.adapter;

import java.util.stream.Stream;

import com.example.starter.auth.application.PrivacyNotice;
import jakarta.servlet.DispatcherType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.ErrorResponseException;

/** Every route needs an access token, except a closed list. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = Type.SERVLET)
class SecurityConfiguration {

	private static final String BEARER = "Bearer";

	/** Render checks the liveness route; if it asked for a token, no deployment would succeed. */
	private static final String[] PUBLIC_GET_ROUTES = { "/actuator/health", "/actuator/health/liveness",
			"/.well-known/jwks.json", PrivacyNoticeController.PATH, GoogleLogin.START_PATH,
			ReauthenticationController.START_PATH };

	private static final String[] PUBLIC_POST_ROUTES = { LoginExchangeController.PATH, RefreshController.PATH,
			DemoController.PATH };

	/** Small bodies too on the routes that need a token. */
	private static final String[] LIMITED_BODY_ROUTES = { LoginExchangeController.PATH, RefreshController.PATH,
			DemoController.PATH, UserAccountController.ACCEPTANCE_PATH, ReauthenticationController.PATH,
			ReauthenticationController.EXCHANGE_PATH };

	/**
	 * What a user can do without accepting the current privacy notice: read their profile, accept it,
	 * or reject it by leaving or deleting the account. The contract lists the same operations.
	 */
	private static final RequestMatcher WITHOUT_CURRENT_NOTICE = new OrRequestMatcher(
			matcher(HttpMethod.GET, UserAccountController.PATH),
			matcher(HttpMethod.DELETE, UserAccountController.PATH),
			matcher(HttpMethod.POST, UserAccountController.ACCEPTANCE_PATH, "/api/v1/auth/logout",
					ReauthenticationController.PATH, ReauthenticationController.EXCHANGE_PATH));

	@Bean
	SecurityFilterChain api(HttpSecurity http, AttemptLimits limits, BackgroundPurge purge,
			PrivacyNotice notice) throws Exception {
		// ProblemErrorController writes the body. The reason of the rejection is not explained.
		AuthenticationEntryPoint unauthorized = (request, response, ex) -> {
			response.setHeader(HttpHeaders.WWW_AUTHENTICATE, BEARER);
			response.sendError(HttpStatus.UNAUTHORIZED.value());
		};
		AccessDeniedHandler forbidden = (request, response, ex) -> {
			if (ex instanceof AuthorizationDeniedException denied
					&& denied.getAuthorizationResult() == PrivacyNoticeAuthorization.OUTDATED) {
				request.setAttribute(ProblemErrorController.TYPE, PrivacyNoticeAuthorization.PROBLEM_TYPE);
			}
			response.sendError(HttpStatus.FORBIDDEN.value());
		};

		return stateless(http)
			.authorizeHttpRequests(requests -> requests.dispatcherTypeMatchers(DispatcherType.ERROR)
				.permitAll()
				.requestMatchers(HttpMethod.GET, PUBLIC_GET_ROUTES)
				.permitAll()
				.requestMatchers(HttpMethod.POST, PUBLIC_POST_ROUTES)
				.permitAll()
				.requestMatchers(WITHOUT_CURRENT_NOTICE)
				.authenticated()
				.anyRequest()
				.access(new PrivacyNoticeAuthorization(notice)))
			.oauth2ResourceServer(server -> server.jwt(Customizer.withDefaults())
				.bearerTokenResolver(tokensOutsidePublicRoutes())
				.authenticationEntryPoint(unauthorized)
				.accessDeniedHandler(forbidden))
			.exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
			.addFilterBefore(new BodySizeFilter(matcher(HttpMethod.POST, LIMITED_BODY_ROUTES)),
					BearerTokenAuthenticationFilter.class)
			// Before the authorization, so that rejected requests count too.
			.addFilterBefore(new SessionLimitFilter(limits), AuthorizationFilter.class)
			.addFilterAfter(new PurgeFilter(purge), AuthorizationFilter.class)
			.build();
	}

	/** The same answer for a controller that rejects the token by itself. */
	static ErrorResponseException unauthorized() {
		ErrorResponseException unauthorized = new ErrorResponseException(HttpStatus.UNAUTHORIZED);
		unauthorized.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, BEARER);
		return unauthorized;
	}

	/** What every route shares, also the callback of Google. */
	static HttpSecurity stateless(HttpSecurity http) throws Exception {
		return http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			// Tokens travel in a header that browsers never send on their own. The only cookie is the one of
			// the login with Google, read only by its callback, which the state protects.
			.csrf(AbstractHttpConfigurer::disable)
			.logout(AbstractHttpConfigurer::disable)
			.requestCache(AbstractHttpConfigurer::disable);
	}

	/** An app whose old token expired can still sign in, even if it sends that token. */
	private static BearerTokenResolver tokensOutsidePublicRoutes() {
		RequestMatcher publicRoutes = new OrRequestMatcher(matcher(HttpMethod.GET, PUBLIC_GET_ROUTES),
				matcher(HttpMethod.POST, PUBLIC_POST_ROUTES));
		BearerTokenResolver header = new DefaultBearerTokenResolver();
		return request -> publicRoutes.matches(request) ? null : header.resolve(request);
	}

	private static RequestMatcher matcher(HttpMethod method, String... routes) {
		PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
		return new OrRequestMatcher(
				Stream.of(routes).map(path -> paths.matcher(method, path)).toArray(RequestMatcher[]::new));
	}

}
