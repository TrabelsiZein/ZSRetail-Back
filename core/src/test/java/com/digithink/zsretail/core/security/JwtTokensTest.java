package com.digithink.zsretail.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.support.Tokens;

/**
 * The tokens JwtTokens signs (a sign-in's, a visit's), what a request's check makes of them, and what visitOf reads back.
 * 3.12.0: a key per installation, the user read at each check, a short life renewed.
 */
class JwtTokensTest {

	private static final String LOGIN = "/zsretail/api/login";
	private static final String ISSUER = "/zsretail/api/pos-access";
	private static final long HOUR = 3600_000L;
	private static final long MINUTE = 60_000L;

	private final UserAccount amal = user("amal");
	private final UserAccount resp = user("responsable");
	private final JwtTokens tokens = Tokens.of(amal, resp);

	private static UserAccount user(String login) {
		UserAccount user = new UserAccount();
		user.setUsername(login);
		user.setPassword("$2a$10$hash-of-" + login);
		user.setActive(true);
		return user;
	}

	private static Date ago(long millis) {
		return new Date(System.currentTimeMillis() - millis);
	}

	private SignInRefusal refusal(String token) {
		JwtTokens.Checked checked = tokens.check(token);
		assertTrue(checked.getRefusal() == null || checked.getRenewed() == null, "a refused token gives no new one");
		return checked.getRefusal();
	}

	@Test
	@DisplayName("A sign-in: the user, ten hours by default, no visit claim, and the password is not readable in it")
	void signInToken() {
		Date now = new Date();
		JwtTokens.Issued issued = tokens.login(LOGIN, amal, now);
		assertEquals(now.getTime() + 10 * HOUR, issued.getExpiresAt().getTime());
		DecodedJWT token = JWT.decode(issued.getToken());
		assertEquals("amal", token.getSubject());
		assertEquals(LOGIN, token.getIssuer());
		assertEquals(issued.getExpiresAt().getTime() / 1000, token.getExpiresAt().getTime() / 1000);
		assertTrue(token.getClaim(JwtTokens.CLAIM_VISIT).isNull());
		String said = new String(Base64.getUrlDecoder().decode(token.getPayload()), StandardCharsets.UTF_8);
		assertFalse(said.contains("hash-of") || said.contains("$2a$"), said);
		assertEquals(16, token.getClaim(JwtTokens.CLAIM_STAMP).asString().length());

		JwtTokens.Checked checked = tokens.check(issued.getToken());
		assertNull(checked.getRefusal());
		assertEquals("amal", checked.getUsername());
		assertNull(checked.getRenewed(), "just made");
	}

	@Test
	@DisplayName("signin.hours: its value; under 5 h or over a month, the nearest accepted, never a refused start")
	void hours() {
		int[][] cases = { { 24, 24 }, { 5, 5 }, { 1, 5 }, { 0, 5 }, { -3, 5 }, { 744, 744 }, { 100000, 744 } };
		for (int[] one : cases) {
			JwtTokens configured = new JwtTokens(SignInKey.inMemory(), login -> java.util.Optional.empty(), one[0]);
			Date now = new Date();
			assertEquals(one[1] * HOUR, configured.login(LOGIN, amal, now).getExpiresAt().getTime() - now.getTime(), one[0] + " h");
		}
		assertTrue(JwtTokens.MIN_HOURS * 60 > JwtTokens.VISIT_MINUTES, "the host is still signed in at the end of a visit");
	}

	@Test
	@DisplayName("Renewed while the user works: nothing for a quarter of an hour, then a new full life with each answer;"
			+ " the one before stays good until its own end")
	void renewed() {
		assertNull(tokens.check(tokens.login(LOGIN, amal, ago(14 * MINUTE)).getToken()).getRenewed());

		String before = tokens.login(LOGIN, amal, ago(16 * MINUTE)).getToken();
		String renewed = tokens.check(before).getRenewed();
		assertNotNull(renewed);
		assertNotEquals(before, renewed);
		long left = JWT.decode(renewed).getExpiresAt().getTime() - System.currentTimeMillis();
		assertTrue(left > 10 * HOUR - MINUTE && left <= 10 * HOUR, left + " ms");
		assertNull(refusal(renewed));
		assertNull(refusal(before), "a request already sent with it is answered");

		// a whole day of work, an action every hour: never refused
		Date at = ago(24 * HOUR);
		String token = tokens.login(LOGIN, amal, at).getToken();
		for (int hour = 1; hour <= 9; hour++) {
			JwtTokens.Checked checked = tokens.check(token, new Date(System.currentTimeMillis()));
			if (hour == 1) {
				assertEquals(SignInRefusal.SIGN_IN_EXPIRED, checked.getRefusal(), "nobody worked for 24 hours");
				token = tokens.login(LOGIN, amal, ago(9 * HOUR + 59 * MINUTE)).getToken();
			} else {
				assertNull(checked.getRefusal());
				token = checked.getRenewed() == null ? token : checked.getRenewed();
			}
		}
	}

	@Test
	@DisplayName("Ten hours without anything: refused, SIGN_IN_EXPIRED")
	void expired() {
		assertEquals(SignInRefusal.SIGN_IN_EXPIRED, refusal(tokens.login(LOGIN, amal, ago(10 * HOUR + MINUTE)).getToken()));
		assertNull(refusal(tokens.login(LOGIN, amal, ago(10 * HOUR - MINUTE)).getToken()));
	}

	@Test
	@DisplayName("The user switched off, deleted, or their password changed: refused at the next check, a visit too")
	void theUserIsReadEachTime() {
		String own = tokens.login(LOGIN, amal).getToken();
		String visit = tokens.visit(ISSUER, amal, "caissier1", JwtTokens.VIA_PASSWORD).getToken();
		assertNull(refusal(own));
		assertNull(refusal(visit));

		amal.setActive(false);
		assertEquals(SignInRefusal.SIGN_IN_USER_OFF, refusal(own));
		assertEquals(SignInRefusal.SIGN_IN_USER_OFF, refusal(visit));
		amal.setActive(null);
		assertEquals(SignInRefusal.SIGN_IN_USER_OFF, refusal(own));
		amal.setActive(true);
		assertNull(refusal(own), "switched on again");

		amal.setPassword("$2a$10$another-hash");
		assertEquals(SignInRefusal.SIGN_IN_PASSWORD_CHANGED, refusal(own));
		assertEquals(SignInRefusal.SIGN_IN_PASSWORD_CHANGED, refusal(visit));
		assertNull(refusal(tokens.login(LOGIN, amal).getToken()), "the new sign-in");
		assertNull(refusal(tokens.login(LOGIN, resp).getToken()), "the others are not touched");

		amal.setUsername("amal2");
		assertEquals(SignInRefusal.SIGN_IN_USER_OFF, refusal(tokens.login(LOGIN, user("amal")).getToken()), "nobody of this name");
	}

	@Test
	@DisplayName("Not signed by this installation: another store's key, the key written in the code before 3.12.0, no stamp,"
			+ " not a token: SIGN_IN_AGAIN")
	void anotherKey() {
		assertEquals(SignInRefusal.SIGN_IN_AGAIN, refusal(Tokens.of(amal).login(LOGIN, amal).getToken()));
		String before = JWT.create().withIssuer(LOGIN).withSubject("amal").withExpiresAt(new Date(System.currentTimeMillis() + HOUR))
				.sign(Algorithm.HMAC256("POS_SYSTEM_SECRET_KEY_CHANGE_IN_PRODUCTION"));
		assertEquals(SignInRefusal.SIGN_IN_AGAIN, refusal(before));
		String[] parts = tokens.login(LOGIN, amal).getToken().split("\\.");
		String other = Base64.getUrlEncoder().withoutPadding().encodeToString(
				new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8).replace("amal", "responsable").getBytes(StandardCharsets.UTF_8));
		assertEquals(SignInRefusal.SIGN_IN_AGAIN, refusal(parts[0] + "." + other + "." + parts[2]), "a name changed by hand");
		for (String text : new String[] { "", "abc", "abc.def.ghi" }) {
			assertEquals(SignInRefusal.SIGN_IN_AGAIN, refusal(text));
		}
	}

	@Test
	@DisplayName("A database that does not answer: thrown, never a refusal")
	void databaseDown() {
		JwtTokens[] down = new JwtTokens[1];
		boolean[] broken = { false };
		down[0] = Tokens.of(login -> {
			if (broken[0]) throw new IllegalStateException("no connection");
			return java.util.Optional.of(amal);
		});
		String token = down[0].login(LOGIN, amal).getToken();
		broken[0] = true;
		assertThrows(IllegalStateException.class, () -> down[0].check(token));
	}

	// ─── The visit ("Gestion" from a POS machine) ───────────────────

	@Test
	@DisplayName("A visit's token: the visitor as subject, the claims visit, host, via and since, four hours, never renewed")
	void visitToken() {
		Date now = ago(12 * MINUTE);
		JwtTokens.Issued issued = tokens.visit(ISSUER, resp, "caissier1", JwtTokens.VIA_PASSWORD, now);
		DecodedJWT token = JWT.decode(issued.getToken());
		assertEquals("responsable", token.getSubject(), "the calls are the visitor's");
		assertEquals(ISSUER, token.getIssuer());
		assertEquals(Boolean.TRUE, token.getClaim(JwtTokens.CLAIM_VISIT).asBoolean());
		assertEquals("caissier1", token.getClaim(JwtTokens.CLAIM_HOST).asString());
		assertEquals("PASSWORD", token.getClaim(JwtTokens.CLAIM_VIA).asString());
		assertEquals(Long.valueOf(now.getTime()), token.getClaim(JwtTokens.CLAIM_SINCE).asLong());
		assertNull(token.getIssuedAt(), "no iat: a clock set back must not refuse a visit");
		assertEquals(240, JwtTokens.VISIT_MINUTES);
		assertEquals(now.getTime() + 240 * MINUTE, issued.getExpiresAt().getTime());

		JwtTokens.Checked checked = tokens.check(tokens.visit(ISSUER, resp, "caissier1", JwtTokens.VIA_BADGE, ago(239 * MINUTE)).getToken());
		assertNull(checked.getRefusal());
		assertEquals("responsable", checked.getUsername());
		assertNull(checked.getRenewed(), "never renewed");
		assertEquals(SignInRefusal.SIGN_IN_EXPIRED,
				refusal(tokens.visit(ISSUER, resp, "caissier1", JwtTokens.VIA_BADGE, ago(241 * MINUTE)).getToken()));
	}

	@Test
	@DisplayName("B4: visitOf reads a visit back from the Authorization header; null for anything else")
	void visitOf() {
		Date now = ago(12 * MINUTE);
		String token = tokens.visit(ISSUER, resp, "caissier1", JwtTokens.VIA_BADGE, now).getToken();
		JwtTokens.Visit visit = tokens.visitOf(SecurityParams.HEADER_PREFIX + token);
		assertEquals("responsable", visit.getVisitor());
		assertEquals("caissier1", visit.getHost());
		assertEquals("BADGE", visit.getVia());
		assertEquals(now, visit.getSince());
		assertEquals((now.getTime() + 240 * MINUTE) / 1000, visit.getExpiresAt().getTime() / 1000);

		String forged = JWT.create().withSubject("responsable").withClaim(JwtTokens.CLAIM_VISIT, Boolean.TRUE)
				.withClaim(JwtTokens.CLAIM_HOST, "caissier1").sign(Algorithm.HMAC256("another secret"));
		String past = tokens.visit(ISSUER, resp, "caissier1", JwtTokens.VIA_BADGE, ago(5 * HOUR)).getToken();
		for (String header : new String[] { null, "", "Bearer not.a.token", token, SecurityParams.HEADER_PREFIX + forged,
				SecurityParams.HEADER_PREFIX + past, SecurityParams.HEADER_PREFIX + tokens.login(LOGIN, amal).getToken() }) {
			assertNull(tokens.visitOf(header), header);
		}
	}
}
