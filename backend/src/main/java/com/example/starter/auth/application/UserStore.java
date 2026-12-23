package com.example.starter.auth.application;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface UserStore {

	/**
	 * @param name null for a demo
	 * @param email null for a demo
	 * @param demoEndsAt null unless it is a demo
	 * @param privacyNoticeVersion the accepted version, or null if the user accepted none
	 */
	record UserProfile(String name, String email, boolean demo, Instant demoEndsAt, String privacyNoticeVersion,
			Instant privacyNoticeAcceptedAt) {

		/** Records print their fields, and these are personal data. */
		@Override
		public String toString() {
			return "UserProfile";
		}

	}

	/**
	 * The user with this Google sub, created if it is the first login. The stored email becomes the one
	 * of this login, because each refresh compares it with the list of authorized emails.
	 */
	UUID findOrCreate(GoogleAccount account, Instant now);

	Optional<UserProfile> findProfile(UUID userId);

	/**
	 * Records the version with its date. A version already accepted keeps the one it had.
	 * @return false if the user no longer exists
	 */
	boolean acceptPrivacyNotice(UUID userId, String version, Instant now);

	/** Whether this Google sub is the one of the user. */
	boolean hasGoogleAccount(UUID userId, String sub);

	/**
	 * Deletes the user with everything that hangs from them. Their sessions must be already locked, or
	 * a simultaneous refresh could end in a deadlock.
	 */
	void delete(UUID userId);

}
