package com.digithink.zsretail.core.security;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.servlet.DispatcherType;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import com.digithink.zsretail.core.security.ApiRights.Rule;
import com.digithink.zsretail.core.security.ApiRights.State;

import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0, the rights of the API, step 3 (docs/modules/api-rights.md): one check in front of every address that is not a read, by
 * the list {@link ApiRights}, and in front of the reads that have a line in it (3.14.0, the Excel files of the lists; any other
 * read passes). {@code apirights.mode}: LOG (the default) refuses nothing and writes in the log what it would
 * refuse, one line per user and address per day, never what the request holds; REFUSE answers 403 {@code {"error", "code"}}.
 * <p>
 * No query: the role's number comes with the check of the sign-in ({@link JWTAuthorizationFilter}), its rights from memory
 * ({@link RoleRights}). The checks the addresses make themselves stay as they are.
 */
@Component
@Log4j2
public class ApiRightsGuard implements HandlerInterceptor {

	public enum Mode {
		LOG, REFUSE
	}

	/** Request attribute: the number of the signed-in user's role. */
	static final String ROLE = ApiRightsGuard.class.getName() + ".role";

	/** The code of the 403. */
	public static final String RIGHT_MISSING = "RIGHT_MISSING";

	private static final String RIGHT_MISSING_TEXT = "Vous n'avez pas le droit de faire cette action : demandez-le à votre"
			+ " administrateur. / You do not have the right to do this: ask your administrator. / ليس لديك صلاحية القيام بهذه العملية: اطلبها من المسؤول.";

	private final ApiRights list;
	private final RoleRights roles;
	private final Mode mode;

	/** What was written in the log on {@link #day}: "user address". */
	private final Set<String> said = ConcurrentHashMap.newKeySet();
	private volatile LocalDate day = LocalDate.now();

	public ApiRightsGuard(ApiRights list, RoleRights roles, @Value("${apirights.mode:LOG}") String mode) {
		this.list = list;
		this.roles = roles;
		this.mode = mode(mode);
		log.info("Rights of the API: apirights.mode={}, {} addresses in the list", this.mode, list.all().size());
	}

	private static Mode mode(String value) {
		for (Mode mode : Mode.values()) {
			if (mode.name().equalsIgnoreCase(value.trim())) {
				return mode;
			}
		}
		log.warn("apirights.mode={} is neither LOG nor REFUSE: LOG is used", value);
		return Mode.LOG;
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
		if (!ours(handler) || request.getDispatcherType() != DispatcherType.REQUEST) {
			return true;
		}
		if (read(request.getMethod()) && !list.all().containsKey(address(request))) {
			return true;
		}
		try {
			return allowed(request) || refuse(response);
		} catch (RuntimeException e) {
			// the role could not be read: the database does not answer
			log.warn("The rights of a request could not be checked ({})", e.toString());
			if (mode == Mode.LOG) {
				return true;
			}
			JWTAuthorizationFilter.notChecked(response);
			return false;
		}
	}

	/** True when the request goes on: the right is held, or the mode refuses nothing. */
	private boolean allowed(HttpServletRequest request) {
		String address = address(request);
		Rule rule = list.of(address);
		if (rule.getState() == State.OPEN) {
			return true;
		}
		Long id = (Long) request.getAttribute(ROLE);
		RoleRights.Role role = roles.of(id);
		if (rule.heldBy(role.getRights())) {
			return true;
		}
		String user = user();
		if (mode == Mode.LOG && saidToday(user, address)) {
			return true;
		}
		if (rule.getState() == State.RIGHT) {
			role = roles.fresh(id); // the right may have been given a moment ago
			if (rule.heldBy(role.getRights())) {
				return true;
			}
		}
		if (sayToday(user, address)) {
			log.warn("Rights of the API: {} {}; user {}, role {} ({})", address, missing(rule), user, role.getName(),
					mode == Mode.LOG ? "it passed, apirights.mode=LOG" : "refused");
		}
		return mode == Mode.LOG;
	}

	private static String missing(Rule rule) {
		switch (rule.getState()) {
		case RIGHT:
			return "needs " + String.join(" or ", rule.getRights());
		case CLOSED:
			return "is closed";
		default:
			return "is not in the list " + ApiRights.LIST;
		}
	}

	private static boolean refuse(HttpServletResponse response) throws IOException {
		JWTAuthorizationFilter.answer(response, HttpServletResponse.SC_FORBIDDEN, RIGHT_MISSING, RIGHT_MISSING_TEXT);
		return false;
	}

	private static String address(HttpServletRequest request) {
		return request.getMethod() + " " + request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
	}

	private static boolean read(String method) {
		return "GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method);
	}

	/** An address of the application, not one of a library. */
	private static boolean ours(Object handler) {
		return handler instanceof HandlerMethod
				&& ((HandlerMethod) handler).getBeanType().getName().startsWith("com.digithink.zsretail.");
	}

	private static String user() {
		Authentication signedIn = SecurityContextHolder.getContext().getAuthentication();
		return signedIn == null ? "-" : signedIn.getName();
	}

	private boolean saidToday(String user, String address) {
		return LocalDate.now().equals(day) && said.contains(user + " " + address);
	}

	/** True the first time today. */
	private synchronized boolean sayToday(String user, String address) {
		LocalDate today = LocalDate.now();
		if (!today.equals(day)) {
			said.clear();
			day = today;
		}
		return said.add(user + " " + address);
	}
}
