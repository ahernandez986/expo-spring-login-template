package com.example.starter.auth.adapter;

import com.example.starter.auth.application.Reauthentication;
import com.example.starter.auth.application.Reauthentication.Permission;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Asks for a recent login before a sensitive action. A demo cannot, because it has no Google account. */
@RestController
class ReauthenticationController {

	static final String PATH = "/api/v1/auth/reauth";

	static final String START_PATH = PATH + "/start";

	static final String EXCHANGE_PATH = PATH + "/exchange";

	private final GoogleLogin google;

	private final GoogleRedirect redirect;

	private final Reauthentication reauthentication;

	private final AttemptLimits limits;

	ReauthenticationController(GoogleLogin google, GoogleRedirect redirect, Reauthentication reauthentication,
			AttemptLimits limits) {
		this.google = google;
		this.redirect = redirect;
		this.reauthentication = reauthentication;
		this.limits = limits;
	}

	record ReauthenticationRequest(String redirectUri, String state, String codeChallenge,
			String codeChallengeMethod) {
	}

	record ReauthenticationStart(String startPath) {

		/** Records print their fields, and the path opens the login. */
		@Override
		public String toString() {
			return "ReauthenticationStart";
		}

	}

	record ReauthenticationExchange(String code, String codeVerifier) {

		/** Records print their fields, and these are secrets. */
		@Override
		public String toString() {
			return "ReauthenticationExchange";
		}

	}

	record ReauthenticationPermission(String permission, long expiresIn) {

		static ReauthenticationPermission of(Permission permission) {
			return new ReauthenticationPermission(permission.value(), permission.lifetime().toSeconds());
		}

		/** Records print their fields, and this is a secret. */
		@Override
		public String toString() {
			return "ReauthenticationPermission";
		}

	}

	@PostMapping(PATH)
	ResponseEntity<ReauthenticationStart> request(@AuthenticationPrincipal Jwt token,
			@RequestBody ReauthenticationRequest body) {
		rejectDemo(token);
		redirect.requireEnabled();
		if (!GoogleLoginController.isValid(google, body.redirectUri(), body.state(), body.codeChallenge(),
				body.codeChallengeMethod())) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		limits.countReauthentication(SessionController.sessionId(token));
		String request = reauthentication.request(SessionController.userId(token), SessionController.sessionId(token),
				body.codeChallenge(), body.redirectUri(), body.state());
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(new ReauthenticationStart(START_PATH + "?request_id=" + request));
	}

	/** Public, because the browser has no access token. */
	@GetMapping(START_PATH)
	ResponseEntity<Void> start(@RequestParam("request_id") String requestId, HttpServletRequest request,
			HttpServletResponse response) {
		redirect.requireEnabled();
		if (!LoginExchangeController.isSecret(requestId)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		limits.count(PublicRoute.REAUTHENTICATION_START, request);
		OAuth2AuthorizationRequest prepared = redirect.prepare(request);
		String nonce = (String) prepared.getAdditionalParameters().get(OidcParameterNames.NONCE);
		return reauthentication.open(requestId, nonce)
			.map(opened -> redirect.send(prepared, new PendingLogin(opened.redirectUri(), opened.state(),
					new PendingLogin.Purpose.Reauthenticate(opened.id())), request, response))
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
	}

	/** Every failure gets the same answer, which does not say what was wrong. */
	@PostMapping(EXCHANGE_PATH)
	ResponseEntity<ReauthenticationPermission> exchange(@AuthenticationPrincipal Jwt token,
			@RequestBody ReauthenticationExchange body) {
		rejectDemo(token);
		if (!LoginExchangeController.isSecret(body.code())
				|| !LoginExchangeController.isCodeVerifier(body.codeVerifier())) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		return reauthentication
			.exchange(SessionController.userId(token), SessionController.sessionId(token), body.code(),
					body.codeVerifier())
			.map(permission -> ResponseEntity.ok()
				.cacheControl(CacheControl.noStore())
				.body(ReauthenticationPermission.of(permission)))
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
	}

	static void rejectDemo(Jwt token) {
		if (PrivacyNoticeAuthorization.isDemo(token)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		}
	}

}
