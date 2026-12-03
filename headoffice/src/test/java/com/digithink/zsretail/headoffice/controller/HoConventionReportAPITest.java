package com.digithink.zsretail.headoffice.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Collections;
import java.util.Map;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.headoffice.service.ConventionOverrunExcel;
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
	@DisplayName("B4, the overruns' file: 403 without the right (nothing read); the file with its name and headers; lang"
			+ " unknown: French; a bad month: 400 in JSON; a failure before any byte: 500 in JSON")
	void export() throws Exception {
		when(users.currentUserHasPermission("read:admin-conventions")).thenReturn(false);
		MockHttpServletResponse refused = new MockHttpServletResponse();
		assertEquals(403, api.export("2026-12", null, null, null, "fr", refused).getStatusCodeValue());
		verify(service, never()).export(any(), any(), any(), any(), any());

		when(users.currentUserHasPermission("read:admin-conventions")).thenReturn(true);
		when(service.month("2026-12")).thenReturn(YearMonth.of(2026, 12));
		Method begin = ConventionOverrunExcel.class.getDeclaredMethod("begin", YearMonth.class, String.class,
				String.class, String.class, LocalDateTime.class, long.class);
		begin.setAccessible(true);
		doAnswer(call -> begin.invoke(call.getArgument(4), YearMonth.of(2026, 12), "SANTE — Santé", null, "00040",
				LocalDateTime.of(2026, 12, 3, 9, 0), 0L)).when(service).export(eq("2026-12"), eq(1L), eq(7L),
						eq("00040"), any());
		MockHttpServletResponse file = new MockHttpServletResponse();
		assertNull(api.export("2026-12", 1L, 7L, "00040", "xx", file), "the response written");
		assertEquals("attachment; filename=\"depassements-conventions-2026-12.xlsx\"",
				file.getHeader("Content-Disposition"));
		assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", file.getContentType());
		try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(file.getContentAsByteArray()))) {
			assertEquals("Dépassements", book.getSheetAt(0).getSheetName());
			assertEquals("00040", book.getSheetAt(0).getRow(4).getCell(1).getStringCellValue());
		}

		doThrow(new ConventionException(400, HoConventionOverrunService.MONTH_INVALID, "month is not a month"))
				.when(service).export(eq("12/2026"), any(), any(), any(), any());
		MockHttpServletResponse bad = new MockHttpServletResponse();
		assertEquals(400, api.export("12/2026", null, null, null, null, bad).getStatusCodeValue());
		assertEquals(0, bad.getContentAsByteArray().length);

		// export() never calls begin: the workbook refuses to write, before any byte
		when(service.month("2026-11")).thenReturn(YearMonth.of(2026, 11));
		MockHttpServletResponse failed = new MockHttpServletResponse();
		assertEquals(500, api.export("2026-11", null, null, null, null, failed).getStatusCodeValue());
		assertFalse(failed.isCommitted());
	}

	@Test
	@DisplayName("Only with the module on (Installation.CONVENTION, in the head office's application)")
	void moduleOn() {
		assertEquals(Installation.CONVENTION,
				HoConventionReportAPI.class.getAnnotation(ConditionalOnInstallation.class).value());
	}
}
