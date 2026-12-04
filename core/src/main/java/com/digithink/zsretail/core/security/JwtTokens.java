package com.digithink.zsretail.core.security;

import java.util.Date;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;

/**
 * The tokens this application signs, in one place: the login's (POST /login, as before 3.6.0) and, 3.6.0, the visit's
 * ("Gestion" from a POS machine, the store's POST /pos-access; docs/modules/pos-management-access.md).
 * <p>
 * A visit token is an ordinary token for JWTAuthorizationFilter: its subject is the visitor, so every call made with it
 * is the visitor's (the user of the rows written, the rights checked). It differs by its short life and by three claims
 * that say what it is: {@link #CLAIM_VISIT}, {@link #CLAIM_HOST} (the login of the user whose POS machine it is) and
 * {@link #CLAIM_VIA} (how the visitor proved who he is).
 */
public final class JwtTokens {

	/** true on a visit token; absent on a login's. */
	public static final String CLAIM_VISIT = "visit";

	/** The login of the user the POS machine is logged as (the cashier, or the user in till mode). */
	public static final String CLAIM_HOST = "host";

	/** How the visitor was recognised: {@link #VIA_PASSWORD} or {@link #VIA_BADGE}. */
	public static final String CLAIM_VIA = "via";

	public static final String VIA_PASSWORD = "PASSWORD";

	/** 3.6.0, step B3: by his badge alone. */
	public static final String VIA_BADGE = "BADGE";

	/**
	 * The life of a visit token. The screen gives the POS back after POS_MANAGEMENT_IDLE_MINUTES without activity; this
	 * is the limit when the screen does not (a browser closed during a visit): four hours, not the login's five months.
	 */
	public static final long VISIT_MINUTES = 240;

	private JwtTokens() {
	}

	/** The login's token: the subject alone, SecurityParams.EXPIRATION. */
	public static Issued login(String issuer, String username) {
		return login(issuer, username, new Date());
	}

	static Issued login(String issuer, String username, Date now) {
		Date expiresAt = new Date(now.getTime() + SecurityParams.EXPIRATION);
		return new Issued(JWT.create().withIssuer(issuer).withSubject(username).withExpiresAt(expiresAt)
				.sign(Algorithm.HMAC256(SecurityParams.SECRET)), expiresAt);
	}

	/** A visit's token: the visitor as subject, the three claims, {@link #VISIT_MINUTES}. */
	public static Issued visit(String issuer, String visitor, String host, String via) {
		return visit(issuer, visitor, host, via, new Date());
	}

	static Issued visit(String issuer, String visitor, String host, String via, Date now) {
		Date expiresAt = new Date(now.getTime() + VISIT_MINUTES * 60_000L);
		return new Issued(JWT.create().withIssuer(issuer).withSubject(visitor).withClaim(CLAIM_VISIT, Boolean.TRUE)
				.withClaim(CLAIM_HOST, host).withClaim(CLAIM_VIA, via).withExpiresAt(expiresAt)
				.sign(Algorithm.HMAC256(SecurityParams.SECRET)), expiresAt);
	}

	/** A signed token and the moment it stops being accepted. */
	public static final class Issued {

		private final String token;
		private final Date expiresAt;

		Issued(String token, Date expiresAt) {
			this.token = token;
			this.expiresAt = expiresAt;
		}

		public String getToken() {
			return token;
		}

		public Date getExpiresAt() {
			return expiresAt;
		}
	}
}
