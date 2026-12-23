package com.example.starter.auth.adapter;

import com.example.starter.auth.adapter.LoginExchangeController.Tokens;
import com.example.starter.auth.application.RefreshSession;
import com.example.starter.auth.application.RefreshTokenFormat;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Public, because the access token has usually expired when the app needs it. */
@RestController
class RefreshController {

	static final String PATH = "/api/v1/auth/refresh";

	private final GoogleLogin google;

	private final RefreshSession refreshSession;

	private final RefreshTokenFormat format;

	private final AttemptLimits limits;

	RefreshController(GoogleLogin google, RefreshSession refreshSession, RefreshTokenFormat format,
			AttemptLimits limits) {
		this.google = google;
		this.refreshSession = refreshSession;
		this.format = format;
		this.limits = limits;
	}

	record RefreshRequest(String refreshToken) {

		/** Records print their fields, and this one is a secret. */
		@Override
		public String toString() {
			return "RefreshRequest";
		}

	}

	/** Every token that does not work gets the same answer, which does not say why. */
	@PostMapping(PATH)
	ResponseEntity<Tokens> refresh(@RequestBody RefreshRequest body, HttpServletRequest request) {
		if (!format.matches(body.refreshToken())) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		limits.count(PublicRoute.REFRESH, request);
		return refreshSession.refresh(body.refreshToken(), google.enabled())
			.map(tokens -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Tokens.of(tokens)))
			.orElseThrow(SecurityConfiguration::unauthorized);
	}

}
