package com.digithink.zsretail.store.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.SplitBillRequestDTO;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;
import com.digithink.zsretail.store.service.SalesHeaderService;

/**
 * 3.6.0, conventions step 2, part B3: the five sale endpoints (sale, held ticket saved, updated, paid, split payment)
 * answer a ConventionSaleRefusal as 409 {error, code, params}, not as the 400 of an IllegalArgumentException nor a 500.
 */
class ConventionSaleRefusalAPITest {

	private static final ConventionSaleRefusal REFUSAL = new ConventionSaleRefusal("CONVENTION_SALE_CARD_REQUIRED",
			"This ticket uses a promotion reserved to the convention MIN-SANTE: a card of that convention is needed.",
			"conventionCode", "MIN-SANTE");

	@Test
	@DisplayName("Sale, held saved / updated / paid, split: 409 with the code and its params")
	void fiveEndpoints() throws Exception {
		SalesHeaderAPI api = new SalesHeaderAPI();
		inject(api, _BaseController.class, "service", new SalesHeaderService() {
			@Override
			public SalesHeader processCompleteSale(ProcessSaleRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}

			@Override
			public SalesHeader savePendingSale(ProcessSaleRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}

			@Override
			public SalesHeader updatePendingSale(Long id, ProcessSaleRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}

			@Override
			public SalesHeader completePendingSale(Long id, ProcessSaleRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}

			@Override
			public SalesHeader splitAndPay(Long id, SplitBillRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}
		});
		inject(api, SalesHeaderAPI.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return new UserAccount();
			}
		});
		assertRefused(api.processSale(request()));
		assertRefused(api.savePendingSale(request()));
		assertRefused(api.updatePendingSale(1L, request()));
		assertRefused(api.completePendingSale(1L, request()));
		assertRefused(api.splitAndPay(1L, new SplitBillRequestDTO()));
	}

	private static void assertRefused(ResponseEntity<?> answer) {
		assertEquals(409, answer.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals("CONVENTION_SALE_CARD_REQUIRED", body.get("code"));
		assertEquals("MIN-SANTE", ((Map<?, ?>) body.get("params")).get("conventionCode"));
		assertEquals(REFUSAL.getMessage(), body.get("error"));
	}

	private static ProcessSaleRequestDTO request() {
		ProcessSaleRequestDTO.SaleLineDTO line = new ProcessSaleRequestDTO.SaleLineDTO();
		line.setItemId(1L);
		line.setQuantity(BigDecimal.ONE);
		ProcessSaleRequestDTO.PaymentDTO payment = new ProcessSaleRequestDTO.PaymentDTO();
		payment.setPaymentMethodId(1L);
		payment.setAmount(10.0);
		ProcessSaleRequestDTO r = new ProcessSaleRequestDTO();
		r.setLines(new ArrayList<>(Collections.singletonList(line)));
		r.setPayments(new ArrayList<>(Collections.singletonList(payment)));
		return r;
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
