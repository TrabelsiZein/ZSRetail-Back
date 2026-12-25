package com.digithink.zsretail.core.security;

/**
 * Security parameters for JWT authentication. The key is not here: each installation makes its own ({@link SignInKey}).
 */
public class SecurityParams {
	public static final String JWT_HEADER_NAME = "Authorization";
	public static final String HEADER_PREFIX = "Bearer ";

	/** 3.12.0: the sign-in given again by an answer, for a page somebody works on (JwtTokens.check). */
	public static final String RENEWED_HEADER = "X-Sign-In-Token";
}
