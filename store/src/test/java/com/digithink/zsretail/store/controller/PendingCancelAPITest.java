package com.digithink.zsretail.store.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.exception.TillRightRequiredException;
import com.digithink.zsretail.store.exception.TillRightRequiredException.Reason;
import com.digithink.zsretail.store.service.SalesHeaderService;

/**
 * 3.6.0: POST /sales-header/cancel-pending/{id} hands the body's tillGrant to the service (no body: none), and answers
 * the service's till right refusal as 403 {error: TILL_RIGHT_REQUIRED, action: EMPTY_CART, reason}, which the till
 * reads to ask for a badge (not the 409 of an IllegalStateException, nor a 500).
 */
class PendingCancelAPITest {

	private final List<String> grants = new ArrayList<>();
	private boolean refuse;

	private SalesHeaderAPI api() throws Exception {
		SalesHeaderAPI api = new SalesHeaderAPI();
		inject(api, _BaseController.class, "service", new SalesHeaderService() {
			@Override
			public void cancelPendingSale(Long id, UserAccount user, String tillGrant) {
				grants.add(tillGrant);
				if (refuse) {
					throw new TillRightRequiredException(BadgePermission.EMPTY_CART, Reason.NO_GRANT, null);
				}
			}
		});
		inject(api, SalesHeaderAPI.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return new UserAccount();
			}
		});
		return api;
	}

	@Test
	@DisplayName("No body, a body without a grant, a body with one: the service gets null, null, the token; 200")
	void grantHandedOver() throws Exception {
		SalesHeaderAPI api = api();
		assertEquals(200, api.cancelPendingSale(1L, null).getStatusCodeValue());
		assertEquals(200, api.cancelPendingSale(1L, new HashMap<>()).getStatusCodeValue());
		assertEquals(200, api.cancelPendingSale(1L, Collections.singletonMap("tillGrant", "TOKEN")).getStatusCodeValue());
		assertNull(grants.get(0));
		assertNull(grants.get(1));
		assertEquals("TOKEN", grants.get(2));
	}

	@Test
	@DisplayName("Refused by the till rights: 403 TILL_RIGHT_REQUIRED, action EMPTY_CART, its reason")
	void refusedIs403() throws Exception {
		refuse = true;
		ResponseEntity<?> answer = api().cancelPendingSale(1L, null);
		assertEquals(403, answer.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals("TILL_RIGHT_REQUIRED", body.get("error"));
		assertEquals("EMPTY_CART", body.get("action"));
		assertEquals("NO_GRANT", body.get("reason"));
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
