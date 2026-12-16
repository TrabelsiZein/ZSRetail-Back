package com.digithink.zsretail.core.security;

import java.util.Date;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;

/**
 * The tokens this application signs, in one place: the login's (POST /login, as before 3.6.0) and, 3.6.0, the visit's
 * ("Gestion" from a POS machine, the store's POST /pos-access; docs/modules/pos-management-access.md).
 * <p>
 * A visit token is an ordinary token for JWTAuthorizationFilter: its subject is the visitor, so every call made with it
 * is the visitor's (the user of the rows written, the rights checked). It differs by its short life and by the claims
 * that say what it is: {@link #CLAIM_VISIT}, {@link #CLAIM_HOST} (the login of the user whose POS machine it is),
 * {@link #CLAIM_VIA} (how the visitor proved who he is) and {@link #CLAIM_SINCE} (when it started). {@link #visitOf}
 * reads them back.
 */
public final class JwtTokens {

	/** true on a visit token; absent on a login's. */
	public static final String CLAIM_VISIT = "visit";

	/** The login of the user the POS machine is logged as (the cashier, or the user in till mode). */
	public static final String CLAIM_HOST = "host";

	/** How the visitor was recognised: {@link #VIA_PASSWORD} or {@link #VIA_BADGE}. */
	public static final String CLAIM_VIA = "via";

	/**
	 * 3.6.0, step B4: when the visit started, in milliseconds since 1970 (how long it lasted, for the event of its end).
	 * Not the standard "iat": a verifier refuses a token whose iat is ahead of its clock, and a visit must not be refused
	 * because the server's clock was set back a second.
	 */
	public static final String CLAIM_SINCE = "since";

	public static final String VIA_PASSWORD = "PASSWORD";

	/** 3.6.0, step B3: by his badge alone. */
	public static final String VIA_BADGE = "BADGE";

	/**
	 * The life of a visit token. The screen gives the POS back after POS_MANAGEMENT_IDLE_MINUTES without activity; this
	 * is the limit when the screen does not (a browser closed during a visit): four hours, not the login's five months.
	 */
	public static final long VISIT_MINUTES = 240;

	/**
	 * 3.9.0, "passation de caisse": the life of the token of a cashier who takes a drawer: a work day, sixteen hours. The
	 * next morning he identifies himself again.
	 */
	public static final long WORK_DAY_MINUTES = 16 * 60;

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

	/** 3.9.0: a cashier's token for the day: the login's, the subject alone, {@link #WORK_DAY_MINUTES}. */
	public static Issued workDay(String issuer, String username) {
		return workDay(issuer, username, new Date());
	}

	static Issued workDay(String issuer, String username, Date now) {
		Date expiresAt = new Date(now.getTime() + WORK_DAY_MINUTES * 60_000L);
		return new Issued(JWT.create().withIssuer(issuer).withSubject(username).withExpiresAt(expiresAt)
				.sign(Algorithm.HMAC256(SecurityParams.SECRET)), expiresAt);
	}

	/** A visit's token: the visitor as subject, the four claims, {@link #VISIT_MINUTES}. */
	public static Issued visit(String issuer, String visitor, String host, String via) {
		return visit(issuer, visitor, host, via, new Date());
	}

	static Issued visit(String issuer, String visitor, String host, String via, Date now) {
		Date expiresAt = new Date(now.getTime() + VISIT_MINUTES * 60_000L);
		return new Issued(JWT.create().withIssuer(issuer).withSubject(visitor).withClaim(CLAIM_VISIT, Boolean.TRUE)
				.withClaim(CLAIM_HOST, host).withClaim(CLAIM_VIA, via).withClaim(CLAIM_SINCE, now.getTime())
				.withExpiresAt(expiresAt).sign(Algorithm.HMAC256(SecurityParams.SECRET)), expiresAt);
	}

	/**
	 * 3.6.0, step B4: what a visit token says, read from a request's Authorization header ("Bearer ..."). null when the
	 * header is not a visit's: absent, not signed by this application, past its end, or a login's token.
	 */
	public static Visit visitOf(String authorizationHeader) {
		if (authorizationHeader == null || !authorizationHeader.startsWith(SecurityParams.HEADER_PREFIX)) {
			return null;
		}
		try {
			DecodedJWT token = JWT.require(Algorithm.HMAC256(SecurityParams.SECRET)).build()
					.verify(authorizationHeader.substring(SecurityParams.HEADER_PREFIX.length()));
			if (!Boolean.TRUE.equals(token.getClaim(CLAIM_VISIT).asBoolean())) {
				return null;
			}
			Long since = token.getClaim(CLAIM_SINCE).asLong();
			return new Visit(token.getSubject(), token.getClaim(CLAIM_HOST).asString(),
					token.getClaim(CLAIM_VIA).asString(), since == null ? null : new Date(since), token.getExpiresAt());
		} catch (RuntimeException e) {
			return null; // a token the filter would refuse too
		}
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

	/** What a visit token says. */
	public static final class Visit {

		private final String visitor;
		private final String host;
		private final String via;
		private final Date since;
		private final Date expiresAt;

		Visit(String visitor, String host, String via, Date since, Date expiresAt) {
			this.visitor = visitor;
			this.host = host;
			this.via = via;
			this.since = since;
			this.expiresAt = expiresAt;
		}

		/** The visitor's login: the token's subject. */
		public String getVisitor() {
			return visitor;
		}

		/** The login of the user the POS machine is logged as. */
		public String getHost() {
			return host;
		}

		/** {@link JwtTokens#VIA_PASSWORD} or {@link JwtTokens#VIA_BADGE}. */
		public String getVia() {
			return via;
		}

		/** When the visit started; null on a token that does not say it. */
		public Date getSince() {
			return since;
		}

		public Date getExpiresAt() {
			return expiresAt;
		}
	}
}
