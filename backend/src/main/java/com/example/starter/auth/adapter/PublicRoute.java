package com.example.starter.auth.adapter;

/** The routes that need no access token and limit their attempts, with the numbers of auth.limits. */
enum PublicRoute {

	LOGIN_START,

	LOGIN_EXCHANGE,

	/** Apart from the login, so that neither can use up the attempts of the other. */
	REAUTHENTICATION_START,

	/** The app refreshes every 15 minutes, and people on one network share the address. */
	REFRESH

}
