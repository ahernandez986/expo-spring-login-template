package com.example.starter.auth.adapter;

/** The routes that need no access token and limit their attempts, with the numbers of auth.limits. */
enum PublicRoute {

	LOGIN_START,

	LOGIN_EXCHANGE,

	/** Apart from the login, so that neither can use up the attempts of the other. */
	REAUTHENTICATION_START,

	/** The app refreshes every 15 minutes, and people on one network share the address. */
	REFRESH,

	/** Each one creates a user, so an address gets its places back together, after the whole period. */
	DEMO;

	/** Whether an address recovers all its attempts at once, and not little by little. */
	boolean addressRecoversTogether() {
		return this == DEMO;
	}

}
