package com.digithink.zsretail.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Date;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;

/**
 * 3.6.0 test round 2: a token the server refuses (missing, invalid, expired) answers 401, the front's "sign in again";
 * before, 403 everywhere, and the POS stayed on screen with every call refused. 403 stays for a signed-in user without
 * the right (the endpoints say it, not this filter).
 */
class TokenRefusalTest {

	@AfterEach
	void noUserLeft() {
		SecurityContextHolder.clearContext();
	}

	/** What JWTAuthorizationFilter answers a request with this Authorization header (none when null). */
	private static MockHttpServletResponse filtered(String header, MockFilterChain chain) throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/zsretail/api/item-family");
		if (header != null) request.addHeader(SecurityParams.JWT_HEADER_NAME, header);
		MockHttpServletResponse response = new MockHttpServletResponse();
		SecurityContextHolder.clearContext();
		new JWTAuthorizationFilter().doFilter(request, response, chain);
		return response;
	}

	private static String bearer(String token) {
		return SecurityParams.HEADER_PREFIX + token;
	}

	@Test
	@DisplayName("A login's token past its end is refused with 401, the request goes no further, no user")
	void anExpiredLoginToken() throws Exception {
		Date sixMonthsAgo = new Date(System.currentTimeMillis() - SecurityParams.EXPIRATION - 60_000L);
		String token = JwtTokens.login("/zsretail/api/login", "cashier", sixMonthsAgo).getToken();
		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse response = filtered(bearer(token), chain);
		assertEquals(401, response.getStatus());
		assertNull(chain.getRequest(), "the request is stopped");
		assertNull(SecurityContextHolder.getContext().getAuthentication(), "no user");
	}

	@Test
	@DisplayName("A token that does not verify (bad signature, not a JWT) is refused with 401")
	void anInvalidToken() throws Exception {
		String otherKey = JWT.create().withSubject("cashier").withExpiresAt(new Date(System.currentTimeMillis() + 60_000L))
				.sign(Algorithm.HMAC256("not-the-server-key"));
		assertEquals(401, filtered(bearer(otherKey), new MockFilterChain()).getStatus());
		assertEquals(401, filtered(bearer("abc.def.ghi"), new MockFilterChain()).getStatus());
	}

	@Test
	@DisplayName("A valid login token goes on with its user (no change)")
	void aValidToken() throws Exception {
		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse response = filtered(bearer(JwtTokens.login("/zsretail/api/login", "cashier").getToken()),
				chain);
		assertEquals(200, response.getStatus());
		assertNotNull(chain.getRequest(), "the request goes on");
		assertEquals("cashier", SecurityContextHolder.getContext().getAuthentication().getPrincipal());
	}

	@Test
	@DisplayName("No token: the filter lets the request on (a public path answers), the entry point answers 401")
	void noToken() throws Exception {
		MockFilterChain chain = new MockFilterChain();
		assertEquals(200, filtered(null, chain).getStatus());
		assertNotNull(chain.getRequest(), "the filter does not decide: a public path such as /config answers");
		assertNull(SecurityContextHolder.getContext().getAuthentication());

		MockHttpServletResponse response = new MockHttpServletResponse();
		SecurityConfig.NO_TOKEN.commence(new MockHttpServletRequest("GET", "/zsretail/api/item-family"), response,
				new InsufficientAuthenticationException("Full authentication is required"));
		assertEquals(401, response.getStatus(), "before: Spring's default entry point, 403");
		assertTrue(response.isCommitted(), "an error sent, its JSON body written by Spring's error page");
	}
}
