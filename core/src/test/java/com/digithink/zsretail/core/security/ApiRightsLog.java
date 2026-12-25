package com.digithink.zsretail.core.security;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.security.ApiRights.State;
import com.digithink.zsretail.core.support.Addresses;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** 3.12.0: what {@link ApiRightsGuard} writes in the log of a whole application (ApiRightsDayTest, store and head office). */
public final class ApiRightsLog implements AutoCloseable {

	/** Not called one by one: they end the sign-in or read a file. */
	private static final String LOGOUT = "POST /logout";

	private final Logger logger = (Logger) LoggerFactory.getLogger(ApiRightsGuard.class);
	private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
	private final ApplicationContext context;

	public ApiRightsLog(ApplicationContext context) {
		this.context = context;
		lines.start();
		logger.addAppender(lines);
	}

	@Override
	public void close() {
		logger.detachAppender(lines);
	}

	/** The lines since the last call. */
	public List<String> said() {
		List<String> said = new ArrayList<>(lines.list).stream().map(ILoggingEvent::getFormattedMessage)
				.collect(Collectors.toList());
		lines.list.clear();
		return said;
	}

	/** Every line of today may be said again. */
	public void newDay() {
		((Set<?>) ReflectionTestUtils.getField(context.getBean(ApiRightsGuard.class), "said")).clear();
	}

	/**
	 * Calls every address of this application that is not a read, with an id that does not exist, and says what differs from
	 * the list: a line too many or missing in LOG, a 403 {@link ApiRightsGuard#RIGHT_MISSING} too many or missing in REFUSE.
	 */
	public Set<String> differences(SignInPath path, String login, String token, boolean refuse) {
		ApiRights list = context.getBean(ApiRights.class);
		Set<String> held = new HashSet<>(context.getBean(AppRoleRepository.class)
				.findById(path.account(login).getAppRole().getId()).get().getPermissions());
		Set<String> wrong = new TreeSet<>();
		newDay();
		said();
		for (String address : Addresses.mapped(context)) {
			if (address.equals(LOGOUT) || address.contains(" /ho/") || address.equals("POST /error") || address.endsWith(" /error")) {
				continue;
			}
			ApiRights.Rule rule = list.of(address);
			if (rule.getState() == State.UNKNOWN) {
				wrong.add(address + ": not in the list");
			}
			boolean allowed = rule.getState() == State.OPEN || rule.heldBy(held);
			String answer;
			boolean refused = false;
			try {
				String url = address.replaceAll("\\{[^}]+}", "999999");
				MockHttpServletResponse response = path.call(url, token);
				if (response.getStatus() == 415) { // it takes a file only
					response = path.picture(url.substring(url.indexOf('/')), token);
				}
				answer = SignInPath.text(response);
				refused = missing(path, response);
			} catch (Exception e) {
				answer = e.toString(); // past the guard: a file is wanted, or an answer that cannot be written
			}
			List<String> said = said();
			if (said.size() != (allowed ? 0 : 1) || refused != (refuse && !allowed)) {
				wrong.add(address + ": " + answer + " " + said);
			}
		}
		return wrong;
	}

	/** The guard's own 403. */
	public static boolean missing(SignInPath path, MockHttpServletResponse answer) {
		return answer.getStatus() == 403 && SignInPath.text(answer).startsWith("403 {")
				&& ApiRightsGuard.RIGHT_MISSING.equals(path.value(answer, "code"));
	}
}
