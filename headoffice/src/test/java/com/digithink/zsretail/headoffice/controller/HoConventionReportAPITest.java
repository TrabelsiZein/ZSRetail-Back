package com.digithink.zsretail.headoffice.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.headoffice.service.HoConventionOverrunService;

/**
 * 3.6.0, conventions step 6, part R1: the overruns API checks read:admin-conventions itself (403 CONVENTION_FORBIDDEN,
 * nothing computed), answers the service's page and count, a bad month 400; it exists only with the module on (no bean
 * otherwise: 404, as the other convention calls).
 */
class HoConventionReportAPITest {

	private final HoConventionOverrunService service = mock(HoConventionOverrunService.class);
	private final CurrentUserProvider users = mock(CurrentUserProvider.class);
	private HoConventionReportAPI api;

	@BeforeEach
	void setUp() throws Exception {
		api = new HoConventionReportAPI();
		for (String name : new String[] { "overruns", "currentUserProvider" }) {
			Field field = HoConventionReportAPI.class.getDeclaredField(name);
			field.setAccessible(true);
			field.set(api, "overruns".equals(name) ? service : users);
		}
	}

	@Test
	@DisplayName("Without read:admin-conventions: 403 CONVENTION_FORBIDDEN, nothing computed")
	@SuppressWarnings("unchecked")
	void forbidden() {
		when(users.currentUserHasPermission("read:admin-conventions")).thenReturn(false);
		ResponseEntity<?> list = api.overruns(null, null, null, null, 0, 20);
		assertEquals(403, list.getStatusCodeValue());
		assertEquals("CONVENTION_FORBIDDEN", ((Map<String, Object>) list.getBody()).get("code"));
		assertEquals(403, api.count("2026-12").getStatusCodeValue());
		verify(service, never()).list(any(), any(), any(), any(), anyInt(), anyInt());
		verify(service, never()).count(any());
	}

	@Test
	@DisplayName("With the right: the service's page and count; a month that is not yyyy-MM: 400")
	void answered() {
		when(users.currentUserHasPermission("read:admin-conventions")).thenReturn(true);
		Map<String, Object> page = Collections.singletonMap("month", "2026-12");
		when(service.list("2026-12", 1L, 7L, "00040", 0, 20)).thenReturn(page);
		when(service.count("2026-12")).thenReturn(Collections.singletonMap("count", 2L));
		assertEquals(page, api.overruns("2026-12", 1L, 7L, "00040", 0, 20).getBody());
		assertEquals(Collections.singletonMap("count", 2L), api.count("2026-12").getBody());
		when(service.count("12/2026")).thenThrow(new ConventionException(400,
				HoConventionOverrunService.MONTH_INVALID, "month is not a month"));
		assertEquals(400, api.count("12/2026").getStatusCodeValue());
	}

	@Test
	@DisplayName("Only with the module on (Installation.CONVENTION, in the head office's application)")
	void moduleOn() {
		assertEquals(Installation.CONVENTION,
				HoConventionReportAPI.class.getAnnotation(ConditionalOnInstallation.class).value());
	}
}
