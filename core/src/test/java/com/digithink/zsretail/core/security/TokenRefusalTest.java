package com.digithink.zsretail.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Date;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;

import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.support.Tokens;

/**
 * What JWTAuthorizationFilter and the entry point answer to a token: accepted (and renewed), refused with 401 and its reason,
 * not checked. 3.6.0 test round 2: 401, the front's "sign in again"; 403 stays for a signed-in user without the right.
 */
class TokenRefusalTest {

	private final UserAccount cashier = cashier();
	private final JwtTokens tokens = Tokens.of(cashier);

	private static UserAccount cashier() {
		UserAccount user = new UserAccount();
		user.setUsername("cashier");
		user.setPassword("hash");
		user.setActive(true);
		return user;
	}

	@AfterEach
	void noUserLeft() {
		SecurityContextHolder.clearContext();
	}

	private static final class Asked {
		final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/zsretail/api/item-family");
		final MockHttpServletResponse response = new MockHttpServletResponse();
		final MockFilterChain chain = new MockFilterChain();

		boolean wentOn() {
			return chain.getRequest() != null;
		}
	}

	private static Asked ask(JwtTokens tokens, String header) throws Exception {
		Asked asked = new Asked();
		if (header != null) asked.request.addHeader(SecurityParams.JWT_HEADER_NAME, header);
		SecurityContextHolder.clearContext();
		new JWTAuthorizationFilter(tokens).doFilter(asked.request, asked.response, asked.chain);
		return asked;
	}

	private void refused(SignInRefusal reason, String token) throws Exception {
		Asked asked = ask(tokens, SecurityParams.HEADER_PREFIX + token);
		assertTrue(asked.wentOn(), "a public path (/config, /login) answers, without a user");
		assertNull(SecurityContextHolder.getContext().getAuthentication());
		assertNull(asked.response.getHeader(SecurityParams.RENEWED_HEADER));

		SecurityConfig.NO_TOKEN.commence(asked.request, asked.response, new InsufficientAuthenticationException("needed"));
		assertEquals(401, asked.response.getStatus());
		JSONObject body = new JSONObject(asked.response.getContentAsString());
		assertEquals(reason.name(), body.getString("code"));
		assertEquals(reason.getText(), body.getString("error"));
	}

	@Test
	@DisplayName("Refused: 401 on a protected path with its reason, in three languages; a public path is not stopped")
	void refusals() throws Exception {
		String good = tokens.login("/zsretail/api/login", cashier).getToken();
		refused(SignInRefusal.SIGN_IN_EXPIRED,
				tokens.login("/zsretail/api/login", cashier, new Date(System.currentTimeMillis() - 11 * 3600_000L)).getToken());
		refused(SignInRefusal.SIGN_IN_AGAIN, Tokens.of(cashier).login("/zsretail/api/login", cashier).getToken());
		refused(SignInRefusal.SIGN_IN_AGAIN, "abc.def.ghi");
		cashier.setPassword("another hash");
		refused(SignInRefusal.SIGN_IN_PASSWORD_CHANGED, good);
		cashier.setActive(false);
		refused(SignInRefusal.SIGN_IN_USER_OFF, good);
		for (SignInRefusal refusal : SignInRefusal.values()) {
			assertEquals(3, refusal.getText().split(" / ").length, refusal.name());
		}
	}

	@Test
	@DisplayName("Accepted: the request goes on with its user; past a quarter of an hour, the new sign-in in a header the page may read")
	void accepted() throws Exception {
		Asked asked = ask(tokens, SecurityParams.HEADER_PREFIX + tokens.login("/zsretail/api/login", cashier).getToken());
		assertTrue(asked.wentOn());
		assertEquals(200, asked.response.getStatus());
		assertEquals("cashier", SecurityContextHolder.getContext().getAuthentication().getPrincipal());
		assertNull(asked.response.getHeader(SecurityParams.RENEWED_HEADER));

		asked = ask(tokens, SecurityParams.HEADER_PREFIX
				+ tokens.login("/zsretail/api/login", cashier, new Date(System.currentTimeMillis() - 3600_000L)).getToken());
		String renewed = asked.response.getHeader(SecurityParams.RENEWED_HEADER);
		assertNotNull(renewed);
		assertNull(tokens.check(renewed).getRefusal());
		assertTrue(asked.response.getHeader("Access-Control-Expose-Headers").contains(SecurityParams.RENEWED_HEADER));
	}

	@Test
	@DisplayName("The database does not answer: 503 and its code, never 401: nobody is signed out by it")
	void notChecked() throws Exception {
		boolean[] down = { false };
		JwtTokens some = Tokens.of(login -> {
			if (down[0]) throw new org.springframework.dao.DataAccessResourceFailureException("no connection");
			return java.util.Optional.of(cashier);
		});
		String token = some.login("/zsretail/api/login", cashier).getToken();
		down[0] = true;
		Asked asked = ask(some, SecurityParams.HEADER_PREFIX + token);
		assertFalse(asked.wentOn());
		assertEquals(503, asked.response.getStatus());
		assertEquals("SIGN_IN_NOT_CHECKED", new JSONObject(asked.response.getContentAsString()).getString("code"));
	}

	@Test
	@DisplayName("No token: the filter lets the request on (a public path answers), the entry point answers 401")
	void noToken() throws Exception {
		Asked asked = ask(tokens, null);
		assertEquals(200, asked.response.getStatus());
		assertTrue(asked.wentOn(), "the filter does not decide");
		assertNull(SecurityContextHolder.getContext().getAuthentication());

		SecurityConfig.NO_TOKEN.commence(asked.request, asked.response,
				new InsufficientAuthenticationException("Full authentication is required"));
		assertEquals(401, asked.response.getStatus());
		assertTrue(asked.response.isCommitted(), "an error sent, its JSON body written by Spring's error page");
	}
}
