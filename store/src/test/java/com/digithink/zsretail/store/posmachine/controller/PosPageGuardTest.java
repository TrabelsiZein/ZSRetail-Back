package com.digithink.zsretail.store.posmachine.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import com.digithink.zsretail.core.config.PosPageNumber;
import com.digithink.zsretail.store.controller.ExchangeAPI;
import com.digithink.zsretail.store.controller.ReturnHeaderAPI;
import com.digithink.zsretail.store.controller.SalesHeaderAPI;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 3.12.0: a sale, a hold or an update from a POS page without a number, or below the minimum, is refused. */
class PosPageGuardTest {

	/** The answer to this method from a page of this number (null: it says none): null when the request goes on. */
	private static MockHttpServletResponse call(PosPageGuard guard, Class<?> controller, String name, String page,
			String... otherHeaders) throws Exception {
		Method method = Arrays.stream(controller.getMethods()).filter(m -> m.getName().equals(name) && !m.isBridge())
				.findFirst().orElseThrow(() -> new AssertionError(controller.getSimpleName() + "." + name));
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/" + name);
		if (page != null) {
			request.addHeader("X-Pos-Page-Number", page);
		}
		for (int i = 0; i < otherHeaders.length; i += 2) {
			request.addHeader(otherHeaders[i], otherHeaders[i + 1]);
		}
		MockHttpServletResponse response = new MockHttpServletResponse();
		HandlerMethod handler = new HandlerMethod(controller.getDeclaredConstructor().newInstance(), method);
		return guard.preHandle(request, response, handler) ? null : response;
	}

	@Test
	@DisplayName("Every sale, hold and update, the minimum at 3: no number, not a number or below: 409 POS_PAGE_OLD; equal or higher: goes on")
	void salesHoldsUpdates() throws Exception {
		PosPageGuard guard = new PosPageGuard(3);
		int checked = 0;
		for (Map.Entry<Class<?>, Set<String>> controller : PosPageGuard.CHECKED.entrySet()) {
			for (String name : controller.getValue()) {
				for (String page : new String[] { "3", " 3 ", "4", "10", "999999999" }) {
					assertNull(call(guard, controller.getKey(), name, page), name + " from " + page);
				}
				for (String page : new String[] { null, "", "0", "1", "2", "-4", "3.12.0", "abc", "9999999999999" }) {
					MockHttpServletResponse answer = call(guard, controller.getKey(), name, page);
					assertEquals(409, answer.getStatus(), name + " from " + page);
					Map<?, ?> body = new ObjectMapper().readValue(answer.getContentAsString(), Map.class);
					assertEquals("POS_PAGE_OLD", body.get("code"));
					assertEquals(3, ((Map<?, ?>) body.get("params")).get("minimum"));
					checked++;
				}
			}
		}
		assertEquals(9 * 6, checked);
	}

	@Test
	@DisplayName("The delivered minimum is 1: a page of 3.11.0 (no number) is refused, the page 1 and any later one pass")
	void delivered() throws Exception {
		PosPageGuard guard = new PosPageGuard();
		assertEquals(1, PosPageNumber.MINIMUM);
		assertEquals(409, call(guard, SalesHeaderAPI.class, "processSale", null).getStatus());
		assertNull(call(guard, SalesHeaderAPI.class, "processSale", "1"));
		assertNull(call(guard, SalesHeaderAPI.class, "processSale", "2"));
	}

	@Test
	@DisplayName("A front newer or older than the back end with the same number: the versions are not looked at")
	void versionsNotCompared() throws Exception {
		PosPageGuard guard = new PosPageGuard();
		for (String front : new String[] { "3.12.0", "3.12.7", "3.13.0", "4.0.0" }) {
			assertNull(call(guard, SalesHeaderAPI.class, "processSale", "1", "X-Pos-Page-Version", front), front);
		}
		assertEquals(409, call(guard, SalesHeaderAPI.class, "processSale", null, "X-Pos-Page-Version", "3.12.0").getStatus());
	}

	@Test
	@DisplayName("The page of before does not know the code and shows the text: it is in French, English and Arabic, on one line")
	void textInThreeLanguages() throws Exception {
		String error = (String) new ObjectMapper().readValue(
				call(new PosPageGuard(), SalesHeaderAPI.class, "processSale", null).getContentAsString(), Map.class).get("error");
		assertTrue(error.startsWith("Rechargez la page (F5), puis scannez à nouveau."), error);
		assertTrue(error.contains("Reload the page (F5), then scan again."), error);
		assertTrue(error.contains("أعد تحميل الصفحة (F5)"), error);
		assertTrue(java.util.Arrays.stream(error.split(" / ")).allMatch(text -> text.length() <= 50), "read in the 3 seconds a page of 3.11.0 shows it: " + error);
		assertTrue(!error.contains("\n"));
	}

	@Test
	@DisplayName("Not refused: what saves no total of the page (cancel, preview, table, invoice, return)")
	void notChecked() throws Exception {
		PosPageGuard guard = new PosPageGuard();
		for (String name : new String[] { "cancelPendingSale", "splitPreview", "transferTable", "invoiceNow", "changePaymentMethod" }) {
			assertNull(call(guard, SalesHeaderAPI.class, name, null), name);
		}
		assertNull(call(guard, ReturnHeaderAPI.class, "processReturn", null));
		assertEquals(409, call(guard, ExchangeAPI.class, "exchange", null).getStatus());
	}
}
