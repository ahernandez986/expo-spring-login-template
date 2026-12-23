package com.example.starter.auth.application;

import com.example.starter.auth.domain.AccessTokenClaims;

/** Turns the claims into the signed token that the app sends with every request. */
public interface AccessTokenSigner {

	String sign(AccessTokenClaims claims);

}
