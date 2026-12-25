package com.digithink.zsretail.core.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.GeneralSetupService;

/**
 * 3.12.0: /general-setup over HTTP (standalone MockMvc over the real GeneralSetupAPI, its service mocked). Before, any logged
 * user, a cashier included, changed, created and deleted a setting. Every write needs the right of the General setup page; the
 * reads stay open to every logged user (the till reads its settings there).
 */
class GeneralSetupApiAccessTest {

	private static final String STORE_PAGE = "read:admin-general-setup";
	private static final String HEAD_OFFICE_PAGE = "read:admin-headoffice-general-setup";

	private final ApplicationModeService mode = mock(ApplicationModeService.class);
	private final GeneralSetupService service = mock(GeneralSetupService.class);
	private final CurrentUserProvider current = mock(CurrentUserProvider.class);
	private MockMvc mvc;

	@BeforeEach
	void setUp() throws Exception {
		GeneralSetup row = new GeneralSetup();
		row.setId(3L);
		row.setCode("MAX_DAYS_FOR_RETURN");
		row.setValeur("10");
		when(service.findById(3L)).thenReturn(Optional.of(row));
		when(service.findByCode("MAX_DAYS_FOR_RETURN")).thenReturn(row);
		when(service.findAll()).thenReturn(Collections.singletonList(row));
		when(service.updateFromAdmin(any(), any(), any())).thenReturn(row);
		when(service.save(any())).thenReturn(row);
		GeneralSetupAPI api = new GeneralSetupAPI();
		ReflectionTestUtils.setField(api, "service", service);
		ReflectionTestUtils.setField(api, "users", current);
		ReflectionTestUtils.setField(api, "applicationModeService", mode);
		mvc = MockMvcBuilders.standaloneSetup(api).build();
	}

	/** For a test of something else: a user whose role holds the right of the page of a store. */
	static void withTheRight(GeneralSetupAPI api) {
		CurrentUserProvider user = mock(CurrentUserProvider.class);
		when(user.currentUserHasPermission(STORE_PAGE)).thenReturn(true);
		ReflectionTestUtils.setField(api, "users", user);
		ReflectionTestUtils.setField(api, "applicationModeService", mock(ApplicationModeService.class));
	}

	private void roleHolds(String... keys) {
		Set<String> held = new HashSet<>(Arrays.asList(keys));
		when(current.currentUserHasPermission(anyString())).thenAnswer(call -> held.contains(call.getArgument(0)));
	}

	private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request.contentType(MediaType.APPLICATION_JSON)
				.content("{\"id\":3,\"code\":\"MAX_DAYS_FOR_RETURN\",\"valeur\":\"999\"}")).andReturn().getResponse();
	}

	private static List<MockHttpServletRequestBuilder> writes() {
		return Arrays.asList(put("/general-setup/3"));
	}

	private void assertWritesRefused(String key) throws Exception {
		for (MockHttpServletRequestBuilder write : writes()) {
			MockHttpServletResponse answer = call(write);
			assertEquals(403, answer.getStatus(), answer.getContentAsString());
			assertTrue(answer.getContentAsString().contains(key), answer.getContentAsString());
		}
		verify(service, never()).updateFromAdmin(any(), any(), any());
		verify(service, never()).save(any());
		verify(service, never()).deleteById(any());
	}

	@Test
	@DisplayName("A cashier, a responsible without the page's right: no setting changed, created nor deleted (403)")
	void withoutTheRight() throws Exception {
		roleHolds("read:cashier-interface", "read:home", "read:admin-sales", "write:admin-payment-methods", HEAD_OFFICE_PAGE);
		assertWritesRefused(STORE_PAGE);
	}

	@Test
	@DisplayName("The right of the General setup page: the value changes; no address creates nor deletes a row, whatever the right")
	void withTheRight() throws Exception {
		roleHolds(STORE_PAGE);
		assertEquals(200, call(put("/general-setup/3")).getStatus());
		assertEquals(405, call(post("/general-setup")).getStatus());
		assertEquals(405, call(delete("/general-setup/3")).getStatus());
		verify(service, never()).save(any());
		verify(service, never()).deleteById(any());
	}

	@Test
	@DisplayName("A head office: the right of its own General setup page; without it, 403")
	void headOffice() throws Exception {
		when(mode.isHeadOffice()).thenReturn(true);
		roleHolds("read:admin-headoffice-stores");
		assertWritesRefused(HEAD_OFFICE_PAGE);
		roleHolds(HEAD_OFFICE_PAGE);
		assertEquals(200, call(put("/general-setup/3")).getStatus());
	}

	@Test
	@DisplayName("The reads need no right: a cashier's till reads its settings there")
	void reads() throws Exception {
		roleHolds("read:cashier-interface");
		assertEquals(200, call(get("/general-setup")).getStatus());
		assertEquals(200, call(get("/general-setup/findByCode").param("code", "MAX_DAYS_FOR_RETURN")).getStatus());
	}
}
