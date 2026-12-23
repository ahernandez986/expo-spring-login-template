package com.example.starter.auth.adapter;

import java.net.URI;
import java.util.regex.Pattern;

import com.example.starter.auth.application.TooManyAttemptsException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Starts a login with Google. */
@RestController
class GoogleLoginController {

	private static final Pattern STATE = Pattern.compile("[A-Za-z0-9_-]{43,128}");

	private static final Pattern CODE_CHALLENGE = Pattern.compile("[A-Za-z0-9_-]{43}");

	private final GoogleLogin google;

	private final GoogleRedirect redirect;

	private final AttemptLimits limits;

	private final RejectionLog rejections;

	GoogleLoginController(GoogleLogin google, GoogleRedirect redirect, AttemptLimits limits,
			RejectionLog rejections) {
		this.google = google;
		this.redirect = redirect;
		this.limits = limits;
		this.rejections = rejections;
	}

	@GetMapping(GoogleLogin.START_PATH)
	ResponseEntity<Void> start(@RequestParam("redirect_uri") String redirectUri, @RequestParam String state,
			@RequestParam("code_challenge") String codeChallenge,
			@RequestParam("code_challenge_method") String codeChallengeMethod,
			@RequestParam("privacy_notice_version") String privacyNoticeVersion, HttpServletRequest request,
			HttpServletResponse response) {
		redirect.requireEnabled();
		if (!isValid(google, redirectUri, state, codeChallenge, codeChallengeMethod)
				|| !UserAccountController.PRIVACY_NOTICE_VERSION.matcher(privacyNoticeVersion).matches()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		try {
			limits.count(PublicRoute.LOGIN_START, request);
		}
		catch (TooManyAttemptsException ex) {
			// A browser is waiting, not the app, and the address was already checked against the list.
			rejections.count(RejectionLog.Rejection.TOO_MANY_ATTEMPTS);
			return ResponseEntity.status(HttpStatus.FOUND)
				.location(URI.create(PendingLogin.tooManyAttempts(redirectUri, state, ex.retryAfter())))
				.build();
		}
		return redirect.send(redirect.prepare(request), new PendingLogin(redirectUri, state,
				new PendingLogin.Purpose.SignIn(codeChallenge, privacyNoticeVersion)), request, response);
	}

	/** What the app sends to come back, the same in a login and in a reauthentication. */
	static boolean isValid(GoogleLogin google, String redirectUri, String state, String codeChallenge,
			String codeChallengeMethod) {
		return redirectUri != null && google.appRedirectUris().contains(redirectUri) && state != null
				&& STATE.matcher(state).matches() && codeChallenge != null
				&& CODE_CHALLENGE.matcher(codeChallenge).matches() && "S256".equals(codeChallengeMethod);
	}

}
