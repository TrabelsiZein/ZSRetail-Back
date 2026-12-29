package com.digithink.zsretail.core.security;

import java.io.IOException;
import java.util.Date;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.json.JSONObject;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.eventlog.service.AccessEvents;
import com.digithink.zsretail.core.model.UserAccount;

import lombok.AllArgsConstructor;
import lombok.extern.log4j.Log4j2;

@AllArgsConstructor
@Log4j2
public class JWTAuthenticationFilter extends UsernamePasswordAuthenticationFilter {

	/**
	 * 3.4.0, event log: what the login request is for, sent by the till's "Retour à l'administration" popup
	 * (TILL_ADMIN_RETURN): its event is not a login. Only the event changes; the answer is the same.
	 */
	static final String LOGIN_PURPOSE = "login-purpose";

	static final String HEAD_OFFICE_CASHIER_REFUSAL = "This installation is a head office: cashier accounts cannot sign in here.";

	/**
	 * 3.13.0: why a sign-in is refused, beside the English sentence ("reason"): the login page says it in the screen's language. A wrong
	 * login and a wrong password have the same one: the answer never says which of the two.
	 */
	static final String REASON = "reason";
	static final String WRONG_CREDENTIALS = "WRONG_CREDENTIALS";
	static final String HEAD_OFFICE_CASHIER = "HEAD_OFFICE_CASHIER";

	private final AuthenticationManager authenticationManager;
	private final ApplicationModeService applicationModeService;
	/** 3.4.0, event log step 3: LOGIN_OK and LOGIN_REFUSED (null: none written). */
	private final AccessEvents accessEvents;
	private final JwtTokens tokens;
	/** 3.12.0: who must choose their own password first (null, by hand in a test: nobody). */
	private final FactoryPasswords factoryPasswords;

	JWTAuthenticationFilter(AuthenticationManager authenticationManager, ApplicationModeService applicationModeService,
			JwtTokens tokens) {
		this(authenticationManager, applicationModeService, null, tokens, null);
	}

	JWTAuthenticationFilter(AuthenticationManager authenticationManager, ApplicationModeService applicationModeService,
			AccessEvents accessEvents, JwtTokens tokens) {
		this(authenticationManager, applicationModeService, accessEvents, tokens, null);
	}

	@Override
	public Authentication attemptAuthentication(HttpServletRequest request, HttpServletResponse response)
			throws AuthenticationException {
		try {
			return authenticationManager.authenticate(new UsernamePasswordAuthenticationToken(
					request.getHeader("username"), request.getHeader("password")));
		} catch (Exception e) {
			// 3.4.0: never the login typed (it may be a password typed in the wrong field): a refusal is one line with
			// its kind and the address; only a server failure keeps its stack trace
			if (e instanceof AuthenticationException && !(e instanceof InternalAuthenticationServiceException)) {
				log.warn("Login refused ({}) from {}", e.getClass().getSimpleName(), request.getRemoteAddr());
			} else {
				log.error("Login failed on a server error from {}", request.getRemoteAddr(), e);
			}
			JSONObject authRep = new JSONObject();
			authRep.put("code", 403);
			authRep.put("msg", "Incorrect login or password");
			authRep.put(REASON, WRONG_CREDENTIALS);
			response.setStatus(HttpServletResponse.SC_FORBIDDEN);
			try {
				response.getWriter().write(authRep.toString());
			} catch (IOException e1) {
				log.error("Error during authentication response writing", e1);
			}
			if (accessEvents != null) accessEvents.loginRefused(request.getHeader("username"), e, request.getRemoteAddr(), request.getHeader(LOGIN_PURPOSE));
			return null;
		}
	}

	@Override
	protected void successfulAuthentication(HttpServletRequest request, HttpServletResponse response, FilterChain chain,
			Authentication authResult) throws IOException, ServletException {
		log.info("Successful authentication");
		UserAccount user = (UserAccount) authResult.getPrincipal();

		// A head office has no till: cashier roles (same rule as the frontend isPosRole) get no token there
		if (applicationModeService.isHeadOffice() && isPosRole(user)) {
			log.warn("Cashier login refused on a head office: {}", user.getUsername());
			JSONObject authRep = new JSONObject();
			authRep.put("code", 403);
			authRep.put("msg", HEAD_OFFICE_CASHIER_REFUSAL);
			authRep.put(REASON, HEAD_OFFICE_CASHIER);
			response.setStatus(HttpServletResponse.SC_FORBIDDEN);
			response.setContentType("application/json");
			response.setCharacterEncoding("UTF-8");
			response.getWriter().write(authRep.toString());
			response.getWriter().flush();
			return;
		}

		// 3.12.0: still the password given at the installation: no sign-in before their own one (POST /login/password)
		if (factoryPasswords != null && factoryPasswords.mustChange(user, request.getHeader("password"))) {
			log.info("The user '{}' must choose their own password first", user.getUsername());
			response.setStatus(HttpServletResponse.SC_FORBIDDEN);
			response.setContentType("application/json");
			response.setCharacterEncoding("UTF-8");
			response.getWriter().write(new JSONObject().put("code", FactoryPasswords.CHANGE_REQUIRED)
					.put("msg", FactoryPasswords.CHANGE_REQUIRED_TEXT).put("error", FactoryPasswords.CHANGE_REQUIRED_TEXT).toString());
			response.getWriter().flush();
			return;
		}

		// 3.6.0: the token is made by JwtTokens (the same token as before; the store's /pos-access makes its own there)
		JwtTokens.Issued issued = tokens.login(request.getRequestURI(), user);
		Date expirationDate = issued.getExpiresAt();
		String token = issued.getToken();

		log.info("Expiration Time: {}", expirationDate);
		response.addHeader(SecurityParams.JWT_HEADER_NAME, SecurityParams.HEADER_PREFIX + token);

		JSONObject authRep = new JSONObject();

		// Step E (3.1.0): no "role" (the enum is retired); the role is appRoleName / isPosRole below
		authRep.put("fullName", user.getFullName());
		authRep.put("token", token);
		authRep.put("status", 200);

		// Return dynamic permissions from the user's assigned role
		if (user.getAppRole() != null) {
			authRep.put("permissions", user.getAppRole().getPermissions());
			authRep.put("appRoleId", user.getAppRole().getId());
			authRep.put("appRoleName", user.getAppRole().getName());
			authRep.put("appRoleLabel", user.getAppRole().getLabel());
			authRep.put("isPosRole", user.getAppRole().getIsPosRole());
		} else {
			authRep.put("permissions", new java.util.HashSet<>());
		}

		response.setContentType("application/json");
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write(authRep.toString());
		response.getWriter().flush();
		if (accessEvents != null) accessEvents.loginOk(user, request.getRemoteAddr(), request.getHeader(LOGIN_PURPOSE));
	}

	/** The isPosRole the login response sends to the frontend: the user's AppRole flag, false without an AppRole. */
	private static boolean isPosRole(UserAccount user) {
		return user.getAppRole() != null && Boolean.TRUE.equals(user.getAppRole().getIsPosRole());
	}
}
