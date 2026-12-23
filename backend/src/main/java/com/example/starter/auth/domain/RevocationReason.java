package com.example.starter.auth.domain;

/** Why a session ended, and the only security event that it leaves. */
public enum RevocationReason {

	SIGNED_OUT(SecurityEventType.SIGNED_OUT),

	/** From the Security screen, also when it is the current session. */
	CLOSED_BY_USER(SecurityEventType.SESSION_REVOKED),

	REFRESH_REUSE(SecurityEventType.REFRESH_REUSE_DETECTED),

	/** The login code that opened it was used again. For the user it is the same alert. */
	CODE_REUSE(SecurityEventType.REFRESH_REUSE_DETECTED),

	EMAIL_REMOVED(SecurityEventType.EMAIL_REMOVED);

	private final SecurityEventType event;

	RevocationReason(SecurityEventType event) {
		this.event = event;
	}

	public SecurityEventType event() {
		return event;
	}

}
