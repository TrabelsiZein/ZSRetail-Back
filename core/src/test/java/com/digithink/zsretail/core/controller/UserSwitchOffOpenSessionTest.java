package com.digithink.zsretail.core.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.BadgeService;
import com.digithink.zsretail.core.service.OpenSessionOfUser;
import com.digithink.zsretail.core.service.UserAccountService;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.13.0: PUT /user-account/{id} switching off a user who holds an open session asks first (409 USER_HAS_OPEN_SESSION, nothing
 * changed) and goes through with openSessionConfirmed. The real API and events; which session is open: DrawerTakingTest (store).
 */
class UserSwitchOffOpenSessionTest {

	private final UserAccountService users = mock(UserAccountService.class);
	private final InMemoryEventLog log = new InMemoryEventLog();
	private final UserAccount amira = new UserAccount();
	private final UserAccountAPI api = new UserAccountAPI();
	private MockMvc mvc;
	private OpenSessionOfUser.Held held = new OpenSessionOfUser.Held(7L, "SESSION261226001", LocalDateTime.of(2026, 12, 26, 8, 5, 30, 123456),
			"Caisse 1", false, true);
	private int asked;

	@BeforeEach
	void setUp() throws Exception {
		CurrentUserProvider current = mock(CurrentUserProvider.class);
		ReflectionTestUtils.setField(api, "userAccountService", users);
		ReflectionTestUtils.setField(api, "badgeService", new BadgeService());
		ReflectionTestUtils.setField(api, "currentUserProvider", current);
		ReflectionTestUtils.setField(api, "applicationModeService", mock(ApplicationModeService.class));
		ReflectionTestUtils.setField(api, "accountRepository", mock(UserAccountRepository.class));
		ReflectionTestUtils.setField(api, "adminEvents", new AdminEvents(log.eventLog()));
		ReflectionTestUtils.setField(api, "openSessions", (OpenSessionOfUser) user -> {
			asked++;
			return held;
		});
		mvc = MockMvcBuilders.standaloneSetup(api).build();
		when(current.currentUserHasPermission(anyString())).thenReturn(true);
		amira.setId(2L);
		amira.setUsername("amira");
		amira.setFullName("Amira");
		amira.setActive(true);
		when(users.findById(2L)).thenReturn(Optional.of(amira));
		when(users.save(any())).thenAnswer(call -> call.getArgument(0));
	}

	private MockHttpServletResponse send(String body) throws Exception {
		return mvc.perform(put("/user-account/2").contentType(MediaType.APPLICATION_JSON).content(body).accept(MediaType.APPLICATION_JSON))
				.andReturn().getResponse();
	}

	@Test
	@DisplayName("Asked first: 409 with the session, its opening and its POS machine, and nothing of the form is saved; false is not a confirmation")
	void askedFirst() throws Exception {
		for (String more : new String[] { "", ",\"openSessionConfirmed\":false", ",\"openSessionConfirmed\":\"true\"" }) {
			MockHttpServletResponse answer = send("{\"fullName\":\"Another name\",\"badgeCode\":\"NEW-BADGE\",\"active\":false" + more + "}");
			assertEquals(409, answer.getStatus());
			JsonNode body = new ObjectMapper().readTree(answer.getContentAsString());
			assertEquals("USER_HAS_OPEN_SESSION", body.get("code").asText());
			assertEquals("{\"username\":\"amira\",\"session\":\"SESSION261226001\",\"openedAt\":\"2026-12-26T08:05:30\",\"posMachine\":\"Caisse 1\","
					+ "\"drawerTakeable\":false,\"machineHeld\":true}", body.get("params").toString());
			assertTrue(body.get("error").asText().contains("SESSION261226001"));
		}
		assertEquals("Amira", amira.getFullName());
		assertEquals(null, amira.getBadgeCode());
		assertTrue(amira.getActive());
		verify(users, never()).save(any());
		assertTrue(log.rows.isEmpty());
	}

	@Test
	@DisplayName("Confirmed: switched off with the rest of the form, the event names the session")
	void confirmed() throws Exception {
		assertEquals(200, send("{\"fullName\":\"Amira B.\",\"active\":false,\"openSessionConfirmed\":true}").getStatus());
		assertFalse(amira.getActive());
		assertEquals("Amira B.", amira.getFullName());
		assertTrue(log.only("USER_DISABLED").getDetails().contains("SESSION261226001, ouverte le 26/12/2026 08:05"));
		assertEquals("SESSION261226001", log.only("USER_DISABLED").getSessionNumber());
	}

	@Test
	@DisplayName("Not asked: no session open, a user who stays active, one already off, one switched on, a head office")
	void notAsked() throws Exception {
		assertEquals(200, send("{\"fullName\":\"A\"}").getStatus());
		assertEquals(200, send("{\"fullName\":\"B\",\"active\":true}").getStatus());
		amira.setActive(false);
		assertEquals(200, send("{\"fullName\":\"C\",\"active\":false}").getStatus());
		assertEquals(200, send("{\"active\":true}").getStatus());
		assertEquals(0, asked);
		held = null;
		assertEquals(200, send("{\"active\":false}").getStatus());
		assertEquals("Utilisateur C (amira) désactivé.", log.only("USER_DISABLED").getDetails());
		amira.setActive(true);
		ReflectionTestUtils.setField(api, "openSessions", null);
		assertEquals(200, send("{\"active\":\"false\"}").getStatus());
		assertFalse(amira.getActive());
	}
}
