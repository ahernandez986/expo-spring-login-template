package com.example.starter.auth.domain;

/** What the user can see in the Security screen, except for a deleted account, which nobody can. */
public enum SecurityEventType {

	SIGNED_IN, SIGNED_OUT, SESSION_REVOKED, REFRESH_REUSE_DETECTED, EMAIL_REMOVED, REAUTHENTICATED,

	ACCOUNT_DELETED

}
