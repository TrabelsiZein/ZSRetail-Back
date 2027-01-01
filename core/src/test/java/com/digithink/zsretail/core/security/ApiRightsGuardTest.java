package com.digithink.zsretail.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import javax.servlet.DispatcherType;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import com.digithink.zsretail.core.controller.AppRoleAPI;
import com.digithink.zsretail.core.model.AppRole;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** 3.12.0, the rights of the API, step 3: what the guard says and refuses, and when it reads the role again. */
class ApiRightsGuardTest {

	private static final String PRICE = "PUT /item/{id}", RIGHT = "read:admin-item-management";

	private final Map<Long, AppRole> database = new HashMap<>();
	private int reads;
	private boolean down;
	private long now = 1_000_000;
	private final RoleRights roles = new RoleRights(id -> {
		reads++;
		if (down) {
			throw new DataAccessResourceFailureException("no database");
		}
		return Optional.ofNullable(database.get(id));
	}, () -> now);
	private final ListAppender<ILoggingEvent> log = new ListAppender<>();
	private ApiRightsGuard guard = guard("LOG");
	private String body;

	@BeforeEach
	void listen() {
		log.start();
		logger().addAppender(log);
		role(1L, "POS_USER");
	}

	@AfterEach
	void quiet() {
		logger().detachAppender(log);
		SecurityContextHolder.clearContext();
	}

	private static Logger logger() {
		return (Logger) LoggerFactory.getLogger(ApiRightsGuard.class);
	}

	private ApiRightsGuard guard(String mode) {
		return guard(mode, false);
	}

	private ApiRightsGuard guard(String mode, boolean headOffice) {
		return new ApiRightsGuard(new ApiRights(headOffice), roles, mode);
	}

	private void role(Long id, String name, String... rights) {
		AppRole role = new AppRole();
		role.setName(name);
		role.setPermissions(new HashSet<>(Arrays.asList(rights)));
		database.put(id, role);
	}

	/** The status, 0 when the request goes on. */
	private int call(String user, Long role, String address) {
		return call(user, role, address, handler(new AppRoleAPI()));
	}

	private int call(String user, Long role, String address, Object handler) {
		SecurityContextHolder.getContext()
				.setAuthentication(new UsernamePasswordAuthenticationToken(user, null, new ArrayList<>()));
		String[] parts = address.split(" ");
		MockHttpServletRequest request = new MockHttpServletRequest(parts[0], parts[1].replace("{id}", "77"));
		request.setDispatcherType(DispatcherType.REQUEST);
		request.setContent("{\"unitPrice\":123.456}".getBytes());
		request.setQueryString("secret=yes");
		request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, parts[1]);
		request.setAttribute(ApiRightsGuard.ROLE, role);
		MockHttpServletResponse response = new MockHttpServletResponse();
		try {
			boolean goesOn = guard.preHandle(request, response, handler);
			body = response.getContentAsString();
			assertEquals(goesOn, body.isEmpty());
			return goesOn ? 0 : response.getStatus();
		} catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private static HandlerMethod handler(Object bean) {
		return new HandlerMethod(bean, bean.getClass().getMethods()[0]);
	}

	private List<String> said() {
		List<String> lines = log.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.toList());
		log.list.clear();
		return lines;
	}

	@Test
	@DisplayName("LOG: the request goes on; one line per user and address per day, with the right, the user and the role only")
	void oneLine() {
		assertEquals(0, call("cash1", 1L, PRICE));
		assertEquals(Arrays.asList("Rights of the API: PUT /item/{id} needs read:admin-item-management; user cash1, role POS_USER"
				+ " (it passed, apirights.mode=LOG)"), said());
		assertEquals(0, call("cash1", 1L, PRICE));
		assertTrue(said().isEmpty(), "the same user and address, the same day");
		call("cash2", 1L, PRICE);
		call("cash1", 1L, "DELETE /item/{id}");
		assertEquals(2, said().size(), "another user, another address");
		ReflectionTestUtils.setField(guard, "day", LocalDate.now().minusDays(1));
		call("cash1", 1L, PRICE);
		assertEquals(1, said().size(), "the next day");
	}

	@Test
	@DisplayName("The right held, an open address, a read: nothing said; several pages: any one of the rights")
	void allowed() {
		role(2L, "RESPONSIBLE", RIGHT);
		role(3L, "FAMILIES", "read:admin-item-families");
		for (String mode : new String[] { "LOG", "REFUSE" }) {
			guard = guard(mode);
			said();
			assertEquals(0, call("resp1", 2L, PRICE));
			assertEquals(0, call("fam1", 3L, "POST /item-image/{type}/{id}"));
			assertEquals(0, call("cash1", 1L, "POST /sales-header/process-sale"));
			assertEquals(0, call("cash1", 1L, "GET /item/{id}"));
			assertEquals(0, call("cash1", 1L, PRICE, handler(new Object())), "a library's own address");
			assertEquals(0, call("cash1", 1L, PRICE, new Object()), "not an address of a controller");
			assertTrue(said().isEmpty());
		}
	}

	@Test
	@DisplayName("REFUSE: 403 with its code and its text, each time; a closed address and one missing in the list too")
	void refused() {
		role(9L, "ADMIN", RIGHT);
		guard = guard("refuse");
		said();
		assertEquals(403, call("cash1", 1L, PRICE));
		assertTrue(body.contains("\"code\":\"RIGHT_MISSING\"") && body.contains("administrateur"), body);
		assertFalse(body.contains(RIGHT), "the answer does not name the right");
		assertEquals(403, call("cash1", 1L, PRICE));
		assertEquals(Arrays.asList("Rights of the API: PUT /item/{id} needs read:admin-item-management; user cash1, role POS_USER"
				+ " (refused)"), said());
		assertEquals(403, call("admin1", 9L, "DELETE /vendor/{id}"));
		assertEquals(403, call("admin1", 9L, "POST /something/new"));
		assertEquals(403, call("nobody", null, PRICE));
		List<String> lines = said();
		assertTrue(lines.get(0).contains("DELETE /vendor/{id} is closed"), lines.get(0));
		assertTrue(lines.get(1).contains("is not in the list"), lines.get(1));
		assertTrue(lines.get(2).contains("role none"), lines.get(2));
	}

	@Test
	@DisplayName("3.14.0: a read with a line in the list (the Excel file of a list) is guarded as the others; any other read passes")
	void listedRead() {
		String file = "GET /admin/headoffice/returns/export";
		role(5L, "RETURNS", "read:admin-headoffice-returns");
		guard = guard("LOG", true);
		said();
		assertEquals(0, call("user1", 1L, file));
		assertEquals(Arrays.asList("Rights of the API: GET /admin/headoffice/returns/export needs read:admin-headoffice-returns;"
				+ " user user1, role POS_USER (it passed, apirights.mode=LOG)"), said());
		guard = guard("REFUSE", true);
		said();
		assertEquals(403, call("user1", 1L, file));
		assertEquals(0, call("user2", 5L, file));
		assertEquals(0, call("user1", 1L, "GET /admin/headoffice/returns"), "the list itself has no line");
		assertEquals(1, said().size());
	}

	@Test
	@DisplayName("A role is read once a minute; at once when a right seems to be missing or its page changed it")
	void memory() {
		role(2L, "RESPONSIBLE", RIGHT);
		guard = guard("REFUSE");
		for (int i = 0; i < 50; i++) {
			call("resp1", 2L, PRICE);
		}
		assertEquals(1, reads);
		now += RoleRights.KEPT_MILLIS;
		call("resp1", 2L, PRICE);
		assertEquals(2, reads, "after a minute");

		role(2L, "RESPONSIBLE", RIGHT, "read:admin-promotions");
		assertEquals(0, call("resp1", 2L, "POST /promotion"), "a right just given counts at once");
		role(2L, "RESPONSIBLE");
		assertEquals(0, call("resp1", 2L, PRICE), "taken by a script: within a minute");
		roles.forget(2L);
		assertEquals(403, call("resp1", 2L, PRICE), "taken on the Roles page: at once");
		database.remove(2L);
		assertEquals(403, call("resp1", 2L, PRICE), "the role is gone");
	}

	@Test
	@DisplayName("LOG: a line already said today costs no read of the database")
	void saidOnce() {
		call("cash1", 1L, PRICE);
		int first = reads;
		for (int i = 0; i < 50; i++) {
			call("cash1", 1L, PRICE);
		}
		assertEquals(first, reads);
	}

	@Test
	@DisplayName("The database does not answer: LOG lets the request go on, REFUSE answers 503, never 'no right'")
	void databaseDown() {
		down = true;
		assertEquals(0, call("cash1", 1L, PRICE));
		guard = guard("REFUSE");
		assertEquals(503, call("cash1", 1L, PRICE));
		assertTrue(body.contains(JWTAuthorizationFilter.NOT_CHECKED), body);
		down = false;
		role(1L, "POS_USER", RIGHT);
		assertEquals(0, call("cash1", 1L, PRICE));
	}

	@Test
	@DisplayName("apirights.mode: another value is LOG, and the log says so")
	void unknownMode() {
		guard = guard("STRICT");
		assertTrue(said().stream().anyMatch(line -> line.contains("STRICT is neither LOG nor REFUSE")));
		assertEquals(0, call("cash1", 1L, PRICE));
	}
}
