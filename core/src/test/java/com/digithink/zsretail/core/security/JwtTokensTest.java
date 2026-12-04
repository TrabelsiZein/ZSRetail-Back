package com.digithink.zsretail.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Date;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.interfaces.DecodedJWT;

/**
 * 3.6.0, "Gestion" from a POS machine, B2: the two tokens JwtTokens signs, and what JWTAuthorizationFilter makes of a
 * visit token (the visitor's calls, until it ends).
 */
class JwtTokensTest {

	private static final String ISSUER = "/zsretail/api/pos-access";

	@AfterEach
	void noUserLeft() {
		SecurityContextHolder.clearContext();
	}

	private static DecodedJWT verified(String token) {
		return JWT.require(Algorithm.HMAC256(SecurityParams.SECRET)).build().verify(token);
	}

	/** What the filter makes of a request carrying this token: the response, the logged user in user[0]. */
	private static MockHttpServletResponse filtered(String token, Authentication[] user) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/zsretail/api/item");
		request.addHeader(SecurityParams.JWT_HEADER_NAME, SecurityParams.HEADER_PREFIX + token);
		MockHttpServletResponse response = new MockHttpServletResponse();
		SecurityContextHolder.clearContext();
		new JWTAuthorizationFilter().doFilter(request, response, new MockFilterChain());
		user[0] = SecurityContextHolder.getContext().getAuthentication();
		return response;
	}

	@Test
	@DisplayName("The login's token is the one of before: the issuer, the subject, five months, no visit claim")
	void loginToken() {
		Date now = new Date();
		JwtTokens.Issued issued = JwtTokens.login("/zsretail/api/login", "amal", now);
		DecodedJWT token = verified(issued.getToken());
		assertEquals("amal", token.getSubject());
		assertEquals("/zsretail/api/login", token.getIssuer());
		assertEquals(now.getTime() + SecurityParams.EXPIRATION, issued.getExpiresAt().getTime());
		assertEquals(issued.getExpiresAt().getTime() / 1000, token.getExpiresAt().getTime() / 1000);
		assertTrue(token.getClaim(JwtTokens.CLAIM_VISIT).isNull(), "no visit claim");
		assertTrue(token.getClaim(JwtTokens.CLAIM_HOST).isNull(), "no host claim");
		assertTrue(token.getClaim(JwtTokens.CLAIM_VIA).isNull(), "no via claim");
	}

	@Test
	@DisplayName("A visit's token: the visitor as subject, the claims visit, host and via, four hours")
	void visitToken() {
		Date now = new Date();
		JwtTokens.Issued issued = JwtTokens.visit(ISSUER, "responsable", "caissier1", JwtTokens.VIA_PASSWORD, now);
		DecodedJWT token = verified(issued.getToken());
		assertEquals("responsable", token.getSubject(), "the calls are the visitor's");
		assertEquals(ISSUER, token.getIssuer());
		assertEquals(Boolean.TRUE, token.getClaim(JwtTokens.CLAIM_VISIT).asBoolean());
		assertEquals("caissier1", token.getClaim(JwtTokens.CLAIM_HOST).asString());
		assertEquals("PASSWORD", token.getClaim(JwtTokens.CLAIM_VIA).asString());
		assertEquals(240, JwtTokens.VISIT_MINUTES);
		assertEquals(now.getTime() + 240 * 60_000L, issued.getExpiresAt().getTime());
		assertEquals(issued.getExpiresAt().getTime() / 1000, token.getExpiresAt().getTime() / 1000);
		assertTrue(issued.getExpiresAt().getTime() < now.getTime() + SecurityParams.EXPIRATION / 100,
				"far shorter than a login");
	}

	@Test
	@DisplayName("A request with a visit token is the visitor's, never the host's")
	void theFilterReadsTheVisitor() throws Exception {
		Authentication[] user = new Authentication[1];
		MockHttpServletResponse response = filtered(
				JwtTokens.visit(ISSUER, "responsable", "caissier1", JwtTokens.VIA_PASSWORD).getToken(), user);
		assertEquals(200, response.getStatus());
		assertEquals("responsable", user[0].getPrincipal());
		assertNotEquals("caissier1", user[0].getPrincipal());
	}

	@Test
	@DisplayName("A visit token past its four hours is refused with 403 (never 401: the front would log the POS out)")
	void anEndedVisitTokenIsRefused() throws Exception {
		Date fiveHoursAgo = new Date(System.currentTimeMillis() - 5 * 3600_000L);
		Authentication[] user = new Authentication[1];
		MockHttpServletResponse response = filtered(
				JwtTokens.visit(ISSUER, "responsable", "caissier1", JwtTokens.VIA_PASSWORD, fiveHoursAgo).getToken(), user);
		assertEquals(403, response.getStatus());
		assertNull(user[0], "no user");

		// the same visit one minute before its end is still accepted
		Date almostFourHoursAgo = new Date(System.currentTimeMillis() - 239 * 60_000L);
		response = filtered(JwtTokens.visit(ISSUER, "responsable", "caissier1", JwtTokens.VIA_PASSWORD,
				almostFourHoursAgo).getToken(), user);
		assertEquals(200, response.getStatus());
		assertEquals("responsable", user[0].getPrincipal());
	}
}
