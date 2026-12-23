package com.example.starter.auth.application;

import java.time.Clock;
import java.util.UUID;

import com.example.starter.auth.application.UserStore.UserProfile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The profile of the authenticated user and the privacy notice that they accepted. */
@Service
public class UserAccount {

	private final UserSessions sessions;

	private final UserStore users;

	private final PrivacyNotice notice;

	private final Clock clock;

	UserAccount(UserSessions sessions, UserStore users, PrivacyNotice notice, Clock clock) {
		this.sessions = sessions;
		this.users = users;
		this.notice = notice;
		this.clock = clock;
	}

	/** @throws SessionClosedException if the current session is not open */
	@Transactional(readOnly = true)
	public UserProfile profile(UUID userId, UUID currentSessionId) {
		sessions.list(userId, currentSessionId);
		return users.findProfile(userId).orElseThrow(SessionClosedException::new);
	}

	/**
	 * Returns false if the version that the user read is no longer the current one. A version already
	 * accepted keeps its date.
	 * @throws SessionClosedException if the current session is not open
	 */
	@Transactional
	public boolean acceptPrivacyNotice(UUID userId, UUID currentSessionId, String version) {
		if (!notice.isCurrent(version)) {
			return false;
		}
		sessions.list(userId, currentSessionId);
		if (!users.acceptPrivacyNotice(userId, version, clock.instant())) {
			// Deleted after the session was checked.
			throw new SessionClosedException();
		}
		return true;
	}

}
