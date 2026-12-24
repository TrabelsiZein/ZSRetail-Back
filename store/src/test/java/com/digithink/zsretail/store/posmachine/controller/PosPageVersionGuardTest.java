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

import com.digithink.zsretail.store.controller.ExchangeAPI;
import com.digithink.zsretail.store.controller.ReturnHeaderAPI;
import com.digithink.zsretail.store.controller.SalesHeaderAPI;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 3.12.0: a sale, a hold or an update from a POS page without a version, or of another one, is refused. */
class PosPageVersionGuardTest {

	private final PosPageVersionGuard guard = new PosPageVersionGuard("3.12.0");

	/** The answer to this method from a page of this version (null: it says none): null when the request goes on. */
	private static MockHttpServletResponse call(PosPageVersionGuard guard, Class<?> controller, String name, String page)
			throws Exception {
		Method method = Arrays.stream(controller.getMethods()).filter(m -> m.getName().equals(name) && !m.isBridge())
				.findFirst().orElseThrow(() -> new AssertionError(controller.getSimpleName() + "." + name));
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/" + name);
		if (page != null) {
			request.addHeader("X-Pos-Page-Version", page);
		}
		MockHttpServletResponse response = new MockHttpServletResponse();
		HandlerMethod handler = new HandlerMethod(controller.getDeclaredConstructor().newInstance(), method);
		return guard.preHandle(request, response, handler) ? null : response;
	}

	@Test
	@DisplayName("Every sale, hold and update: the page of this version goes on; without a version, or another one: 409 POS_PAGE_OLD")
	void salesHoldsUpdates() throws Exception {
		int checked = 0;
		for (Map.Entry<Class<?>, Set<String>> controller : PosPageVersionGuard.CHECKED.entrySet()) {
			for (String name : controller.getValue()) {
				assertNull(call(guard, controller.getKey(), name, "3.12.0"), name);
				for (String page : new String[] { null, "", "3.11.0", "3.12.1" }) {
					MockHttpServletResponse answer = call(guard, controller.getKey(), name, page);
					assertEquals(409, answer.getStatus(), name + " from " + page);
					Map<?, ?> body = new ObjectMapper().readValue(answer.getContentAsString(), Map.class);
					assertEquals("POS_PAGE_OLD", body.get("code"));
					checked++;
				}
			}
		}
		assertEquals(4 * 6, checked);
	}

	@Test
	@DisplayName("The page of before does not know the code and shows the text: it is in French, English and Arabic, on one line")
	void textInThreeLanguages() throws Exception {
		String error = (String) new ObjectMapper().readValue(
				call(guard, SalesHeaderAPI.class, "processSale", null).getContentAsString(), Map.class).get("error");
		assertTrue(error.contains("Page de caisse à recharger : appuyez sur F5"), error);
		assertTrue(error.contains("POS page to reload: press F5"), error);
		assertTrue(error.contains("إعادة تحميل"), error);
		assertTrue(!error.contains("\n"));
	}

	@Test
	@DisplayName("Not refused: what saves no total of the page (cancel, preview, table, invoice, return), and a back end without its version")
	void notChecked() throws Exception {
		for (String name : new String[] { "cancelPendingSale", "splitPreview", "transferTable", "invoiceNow", "changePaymentMethod" }) {
			assertNull(call(guard, SalesHeaderAPI.class, name, null), name);
		}
		assertNull(call(guard, ReturnHeaderAPI.class, "processReturn", null));
		for (String unknown : new String[] { "unknown", "@project.version@", "", null }) {
			assertNull(call(new PosPageVersionGuard(unknown), ExchangeAPI.class, "exchange", null), String.valueOf(unknown));
		}
	}
}
