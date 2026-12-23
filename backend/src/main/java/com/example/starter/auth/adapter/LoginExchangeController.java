package com.example.starter.auth.adapter;

import java.util.regex.Pattern;

import com.example.starter.auth.application.ExchangeLoginCode;
import com.example.starter.auth.application.SessionTokens;
import com.example.starter.auth.domain.DeviceName;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Trades the login code for the tokens, which only travel in the body of the response. */
@RestController
class LoginExchangeController {

	static final String PATH = "/api/v1/auth/exchange";

	private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{43}");

	private static final Pattern CODE_VERIFIER = Pattern.compile("[A-Za-z0-9._~-]{43,128}");

	private final GoogleLogin google;

	private final ExchangeLoginCode exchangeLoginCode;

	private final AttemptLimits limits;

	LoginExchangeController(GoogleLogin google, ExchangeLoginCode exchangeLoginCode, AttemptLimits limits) {
		this.google = google;
		this.exchangeLoginCode = exchangeLoginCode;
		this.limits = limits;
	}

	record LoginExchange(String code, String codeVerifier, String deviceName) {

		/** Records print their fields, and these are secrets. */
		@Override
		public String toString() {
			return "LoginExchange";
		}

	}

	record Tokens(String accessToken, long expiresIn, String refreshToken) {

		static Tokens of(SessionTokens tokens) {
			return new Tokens(tokens.accessToken(), tokens.accessTokenLifetime().toSeconds(), tokens.refreshToken());
		}

		/** Records print their fields, and these are secrets. */
		@Override
		public String toString() {
			return "Tokens";
		}

	}

	/** Every failure gets the same answer, which does not say what was wrong. */
	@PostMapping(PATH)
	ResponseEntity<Tokens> exchange(@RequestBody LoginExchange body, HttpServletRequest request) {
		// With the login turned off no code can be valid, and asking would keep the database awake.
		if (!google.enabled() || !isSecret(body.code()) || !isCodeVerifier(body.codeVerifier())) {
			throw invalid();
		}
		DeviceName device;
		try {
			device = new DeviceName(body.deviceName());
		}
		catch (IllegalArgumentException ex) {
			throw invalid();
		}
		limits.count(PublicRoute.LOGIN_EXCHANGE, request);
		return exchangeLoginCode.exchange(body.code(), body.codeVerifier(), device)
			.map(tokens -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Tokens.of(tokens)))
			.orElseThrow(LoginExchangeController::invalid);
	}

	/** The format of every value that Secrets creates. */
	static boolean isSecret(String value) {
		return matches(CODE, value);
	}

	static boolean isCodeVerifier(String value) {
		return matches(CODE_VERIFIER, value);
	}

	private static boolean matches(Pattern pattern, String value) {
		return value != null && pattern.matcher(value).matches();
	}

	private static ResponseStatusException invalid() {
		return new ResponseStatusException(HttpStatus.BAD_REQUEST);
	}

}
