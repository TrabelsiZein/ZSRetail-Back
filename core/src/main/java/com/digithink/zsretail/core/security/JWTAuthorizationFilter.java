package com.digithink.zsretail.core.security;

import java.io.IOException;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.json.JSONObject;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import lombok.extern.log4j.Log4j2;

/**
 * JWT Authorization Filter - validates JWT tokens on each request.
 * <p>
 * 3.6.0 test round 2: a token it refuses (invalid, expired: a login's or a visit's) answers 401, the front's "sign in
 * again"; before, 403. A request without a token goes on: on a protected path {@link SecurityConfig#NO_TOKEN} answers
 * 401 too. 403 stays for a signed-in user without the right (said by the endpoints).
 * <p>
 * 3.12.0: the token is checked by {@link JwtTokens#check}: its signature, its end, and its user (switched off, password
 * changed). A refused one no longer stops a public path (/config, /login: they answer without a user); on a protected path the
 * entry point ({@link SecurityConfig#NO_TOKEN}) answers 401 with the reason, kept in {@link #REFUSAL}. The user could not be
 * read (the database does not answer): 503, never 401, so nobody is signed out by it.
 */
@Log4j2
public class JWTAuthorizationFilter extends OncePerRequestFilter {

	/** Request attribute: the {@link SignInRefusal} of the token it carried. */
	static final String REFUSAL = JWTAuthorizationFilter.class.getName() + ".refusal";

	/** 503: the token could not be checked. */
	static final String NOT_CHECKED = "SIGN_IN_NOT_CHECKED";

	private static final String NOT_CHECKED_TEXT = "Le serveur ne répond pas pour l'instant : réessayez."
			+ " / The server is not answering for now: try again. / الخادم لا يستجيب الآن: أعد المحاولة.";

	private final JwtTokens tokens;

	public JWTAuthorizationFilter(JwtTokens tokens) {
		this.tokens = tokens;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
			throws ServletException, IOException {

		// CORS headers
		response.addHeader("Access-Control-Allow-Origin", "*");
		response.addHeader("Access-Control-Allow-Headers",
				"Origin, Accept, X-Requested-With, Content-Type, Access-Control-Request-Method, Access-Control-Request-Headers, Authorization, username, password, login-purpose, X-Pos-Page-Number");
		response.addHeader("Access-Control-Expose-Headers",
				"Access-Control-Allow-Origin, Access-Control-Allow-Credentials, Authorization, " + SecurityParams.RENEWED_HEADER);
		response.addHeader("Access-Control-Allow-Methods", "PUT, GET, POST, DELETE, PATCH, OPTIONS");

		// Handle preflight requests
		if (request.getMethod().equals("OPTIONS")) {
			response.setStatus(HttpServletResponse.SC_OK);
			return;
		}

		// Get JWT token from header
		String jwtToken = request.getHeader(SecurityParams.JWT_HEADER_NAME);
		if (jwtToken == null || !jwtToken.startsWith(SecurityParams.HEADER_PREFIX)) {
			filterChain.doFilter(request, response);
			return;
		}

		JwtTokens.Checked checked;
		try {
			checked = tokens.check(jwtToken.substring(SecurityParams.HEADER_PREFIX.length()));
		} catch (RuntimeException e) {
			log.error("The sign-in of a request could not be checked ({} {})", request.getMethod(), request.getRequestURI(), e);
			notChecked(response);
			return;
		}
		if (checked.getRefusal() != null) {
			log.info("Sign-in refused from {}: {}{}", request.getRemoteAddr(), checked.getRefusal(),
					checked.getUsername() == null ? "" : " (" + checked.getUsername() + ")");
			request.setAttribute(REFUSAL, checked.getRefusal());
		} else {
			SecurityContextHolder.getContext().setAuthentication(
					new UsernamePasswordAuthenticationToken(checked.getUsername(), null, null));
			request.setAttribute(ApiRightsGuard.ROLE, checked.getRoleId());
			if (checked.getRenewed() != null) {
				response.setHeader(SecurityParams.RENEWED_HEADER, checked.getRenewed());
			}
		}
		filterChain.doFilter(request, response);
	}

	/** The database does not answer: never a refusal of the user. */
	static void notChecked(HttpServletResponse response) throws IOException {
		answer(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, NOT_CHECKED, NOT_CHECKED_TEXT);
	}

	/** A coded refusal, as every other one of the application. */
	static void answer(HttpServletResponse response, int status, String code, String text) throws IOException {
		response.setStatus(status);
		response.setContentType("application/json");
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write(new JSONObject().put("error", text).put("code", code).toString());
	}
}
