package com.digithink.zsretail.core.security;

/** 3.12.0: what a request's check reads of the token's user (UserAccountRepository.findSignInState), nothing more. */
public interface SignInState {

	Boolean getActive();

	/** The bcrypt hash, only to be stamped. */
	String getPassword();
}
