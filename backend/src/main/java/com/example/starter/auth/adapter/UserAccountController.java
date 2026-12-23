package com.example.starter.auth.adapter;

import java.net.URI;
import java.time.Instant;
import java.util.regex.Pattern;

import com.example.starter.auth.application.DeleteAccount;
import com.example.starter.auth.application.UserAccount;
import com.example.starter.auth.application.UserStore.UserProfile;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The user and the current session always come from the access token, never from the request. */
@RestController
class UserAccountController {

	static final String PATH = "/api/v1/me";

	static final String ACCEPTANCE_PATH = PATH + "/privacy-acceptance";

	static final Pattern PRIVACY_NOTICE_VERSION = Pattern.compile("[A-Za-z0-9._-]{1,20}");

	private static final URI REAUTHENTICATION_REQUIRED = URI.create("/problems/reauthentication-required");

	private final UserAccount account;

	private final DeleteAccount deleteAccount;

	UserAccountController(UserAccount account, DeleteAccount deleteAccount) {
		this.account = account;
		this.deleteAccount = deleteAccount;
	}

	/** The contract leaves out what has no value. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Me(String name, String email, boolean demo, Instant demoEndsAt, AcceptedNotice privacyNotice) {

		static Me of(UserProfile user) {
			return new Me(user.name(), user.email(), user.demo(), user.demoEndsAt(),
					user.privacyNoticeVersion() == null ? null
							: new AcceptedNotice(user.privacyNoticeVersion(), user.privacyNoticeAcceptedAt()));
		}

		/** Records print their fields, and these are personal data. */
		@Override
		public String toString() {
			return "Me";
		}

	}

	record AcceptedNotice(String version, Instant acceptedAt) {
	}

	record PrivacyAcceptance(String version) {
	}

	@GetMapping(PATH)
	Me me(@AuthenticationPrincipal Jwt token) {
		return Me.of(account.profile(SessionController.userId(token), SessionController.sessionId(token)));
	}

	/** A missing permission gets the same answer as one that does not work. */
	@DeleteMapping(PATH)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@AuthenticationPrincipal Jwt token,
			@RequestHeader(name = "Reauthentication-Permission", required = false) String permission) {
		ReauthenticationController.rejectDemo(token);
		if (!LoginExchangeController.isSecret(permission) || !deleteAccount.delete(SessionController.userId(token),
				SessionController.sessionId(token), permission)) {
			ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.FORBIDDEN);
			problem.setType(REAUTHENTICATION_REQUIRED);
			throw new ErrorResponseException(HttpStatus.FORBIDDEN, problem, null);
		}
	}

	/** The token keeps its old version, so the app refreshes the session afterwards. */
	@PostMapping(ACCEPTANCE_PATH)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void acceptPrivacyNotice(@AuthenticationPrincipal Jwt token, @RequestBody PrivacyAcceptance body) {
		ReauthenticationController.rejectDemo(token);
		if (body.version() == null || !PRIVACY_NOTICE_VERSION.matcher(body.version()).matches()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		if (!account.acceptPrivacyNotice(SessionController.userId(token), SessionController.sessionId(token),
				body.version())) {
			throw new ResponseStatusException(HttpStatus.CONFLICT);
		}
	}

}
