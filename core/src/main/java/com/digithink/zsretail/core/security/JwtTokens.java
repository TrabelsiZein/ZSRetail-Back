package com.digithink.zsretail.core.security;

import java.util.Date;
import java.util.Optional;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTCreator;
import com.auth0.jwt.exceptions.TokenExpiredException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.UserAccountRepository;

import lombok.extern.log4j.Log4j2;

/**
 * The tokens this application signs, in one place: the login's (POST /login, a badge's, a taken drawer's) and, 3.6.0, the visit's
 * ("Gestion" from a POS machine, the store's POST /pos-access; docs/modules/pos-management-access.md).
 * <p>
 * A visit token is an ordinary token for JWTAuthorizationFilter: its subject is the visitor, so every call made with it
 * is the visitor's (the user of the rows written, the rights checked). It differs by its short life and by the claims
 * that say what it is: {@link #CLAIM_VISIT}, {@link #CLAIM_HOST} (the login of the user whose POS machine it is),
 * {@link #CLAIM_VIA} (how the visitor proved who he is) and {@link #CLAIM_SINCE} (when it started). {@link #visitOf}
 * reads them back.
 * <p>
 * 3.12.0 (docs/modules/sign-in.md): signed with this installation's own key ({@link SignInKey}). A sign-in, by password or by
 * badge, lives signin.hours without activity: past {@link #RENEW_AFTER_MINUTES} of its life, each answer carries a new one
 * ({@link SecurityParams#RENEWED_HEADER}), which the page takes only when somebody works on it. Every token carries a stamp of
 * its user's password: {@link #check} refuses it at the next request after the password was changed or the user switched off.
 */
@Component
@Log4j2
public class JwtTokens {

	/** 3.12.0: the print of the user's password at the sign-in (SignInKey.stamp). */
	static final String CLAIM_STAMP = "stamp";

	public static final int DEFAULT_HOURS = 10;

	/** Longer than a visit (its host must still be signed in when it ends), and at most a month. */
	static final int MIN_HOURS = 5;
	static final int MAX_HOURS = 24 * 31;

	/** A sign-in older than this is given again with the next answer. */
	static final long RENEW_AFTER_MINUTES = 15;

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
	 * is the limit when the screen does not (a browser closed during a visit): four hours, never renewed.
	 */
	public static final long VISIT_MINUTES = 240;

	private final SignInKey key;
	private final Function<String, Optional<SignInState>> users;
	private final long lifeMillis;

	@Autowired
	public JwtTokens(SignInKey key, UserAccountRepository users, @Value("${signin.hours:" + DEFAULT_HOURS + "}") int hours) {
		this(key, users::findSignInState, hours);
	}

	/** With the users given: used by the tests. */
	public JwtTokens(SignInKey key, Function<String, Optional<SignInState>> users, int hours) {
		this.key = key;
		this.users = users;
		int kept = Math.min(MAX_HOURS, Math.max(MIN_HOURS, hours));
		if (kept != hours) {
			log.warn("signin.hours={} is not between {} and {}: {} is used", hours, MIN_HOURS, MAX_HOURS, kept);
		}
		this.lifeMillis = kept * 3600_000L;
	}

	/** The token of a sign-in, by password or by badge: the user, for signin.hours, renewed while they work. */
	public Issued login(String issuer, UserAccount user) {
		return login(issuer, user, new Date());
	}

	Issued login(String issuer, UserAccount user, Date now) {
		return login(issuer, user.getUsername(), key.stamp(user.getPassword()), now);
	}

	private Issued login(String issuer, String username, String stamp, Date now) {
		return signed(JWT.create().withIssuer(issuer).withSubject(username).withClaim(CLAIM_STAMP, stamp),
				new Date(now.getTime() + lifeMillis));
	}

	/** A visit's token: the visitor as subject, the four claims, {@link #VISIT_MINUTES}; never renewed. */
	public Issued visit(String issuer, UserAccount visitor, String host, String via) {
		return visit(issuer, visitor, host, via, new Date());
	}

	Issued visit(String issuer, UserAccount visitor, String host, String via, Date now) {
		return signed(JWT.create().withIssuer(issuer).withSubject(visitor.getUsername())
				.withClaim(CLAIM_STAMP, key.stamp(visitor.getPassword())).withClaim(CLAIM_VISIT, Boolean.TRUE)
				.withClaim(CLAIM_HOST, host).withClaim(CLAIM_VIA, via).withClaim(CLAIM_SINCE, now.getTime()),
				new Date(now.getTime() + VISIT_MINUTES * 60_000L));
	}

	private Issued signed(JWTCreator.Builder token, Date expiresAt) {
		return new Issued(token.withExpiresAt(expiresAt).sign(key.algorithm()), expiresAt);
	}

	/**
	 * 3.12.0: whose request this is, asked for each request with a token. One short read of the user: switched off, deleted or
	 * their password changed, the token is refused at once. A database that does not answer throws: never a refusal, nobody is
	 * signed out by it.
	 */
	public Checked check(String token) {
		return check(token, new Date());
	}

	Checked check(String token, Date now) {
		DecodedJWT read;
		try {
			read = JWT.require(key.algorithm()).build().verify(token);
		} catch (TokenExpiredException e) {
			return new Checked(null, SignInRefusal.SIGN_IN_EXPIRED, null);
		} catch (RuntimeException e) {
			return new Checked(null, SignInRefusal.SIGN_IN_AGAIN, null);
		}
		String username = read.getSubject();
		String stamp = read.getClaim(CLAIM_STAMP).asString();
		if (username == null || stamp == null || read.getExpiresAt() == null) {
			return new Checked(null, SignInRefusal.SIGN_IN_AGAIN, null);
		}
		SignInState user = users.apply(username).orElse(null);
		if (user == null || !Boolean.TRUE.equals(user.getActive())) {
			return new Checked(username, SignInRefusal.SIGN_IN_USER_OFF, null);
		}
		if (!stamp.equals(key.stamp(user.getPassword()))) {
			return new Checked(username, SignInRefusal.SIGN_IN_PASSWORD_CHANGED, null);
		}
		boolean visit = Boolean.TRUE.equals(read.getClaim(CLAIM_VISIT).asBoolean());
		long left = read.getExpiresAt().getTime() - now.getTime();
		String renewed = visit || left > lifeMillis - RENEW_AFTER_MINUTES * 60_000L ? null
				: login(read.getIssuer(), username, stamp, now).getToken();
		return new Checked(username, user.getRoleId(), renewed);
	}

	/**
	 * 3.6.0, step B4: what a visit token says, read from a request's Authorization header ("Bearer ..."). null when the
	 * header is not a visit's: absent, not signed by this application, past its end, or a login's token.
	 */
	public Visit visitOf(String authorizationHeader) {
		if (authorizationHeader == null || !authorizationHeader.startsWith(SecurityParams.HEADER_PREFIX)) {
			return null;
		}
		try {
			DecodedJWT token = JWT.require(key.algorithm()).build()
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

	/** What a token is worth now: its user, or why it is refused; the new one to give back with the answer, or null. */
	public static final class Checked {

		private final String username;
		private final SignInRefusal refusal;
		private final String renewed;
		private final Long roleId;

		Checked(String username, SignInRefusal refusal, String renewed) {
			this.username = username;
			this.refusal = refusal;
			this.renewed = renewed;
			this.roleId = null;
		}

		/** Accepted. */
		Checked(String username, Long roleId, String renewed) {
			this.username = username;
			this.refusal = null;
			this.renewed = renewed;
			this.roleId = roleId;
		}

		/** The token's user; null when the token could not be read. */
		public String getUsername() {
			return username;
		}

		/** Why it is refused; null: accepted. */
		public SignInRefusal getRefusal() {
			return refusal;
		}

		public String getRenewed() {
			return renewed;
		}

		/** The number of the user's role; null: no role, or refused. */
		public Long getRoleId() {
			return roleId;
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
