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
import com.digithink.zsretail.store.dto.ExchangeRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.exception.ItemDiscountChangedRefusal;
import com.digithink.zsretail.store.service.ExchangeService;
import com.digithink.zsretail.store.service.SalesHeaderService;

/**
 * 3.12.0 (ZEN): the four sale endpoints that price lines (sale, held ticket saved, updated, paid) and the exchange answer an
 * ItemDiscountChangedRefusal as 409 {error, code, params}: the till prices the ticket again.
 */
class ItemDiscountChangedAPITest {

	private static final ItemDiscountChangedRefusal REFUSAL = new ItemDiscountChangedRefusal(
			Collections.singletonList(Collections.singletonMap("lineIndex", 2)));

	@Test
	@DisplayName("Sale, held saved / updated / paid, exchange: 409 with the code and the lines")
	void everyEndpoint() throws Exception {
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

		ExchangeAPI exchange = new ExchangeAPI();
		inject(exchange, ExchangeAPI.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return new UserAccount();
			}
		});
		inject(exchange, ExchangeAPI.class, "exchangeService", new ExchangeService() {
			@Override
			public Result exchange(ExchangeRequestDTO request, UserAccount user) {
				throw REFUSAL;
			}
		});
		assertRefused(exchange.exchange(new ExchangeRequestDTO()));
	}

	private static void assertRefused(ResponseEntity<?> answer) {
		assertEquals(409, answer.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals("ITEM_DISCOUNT_CHANGED", body.get("code"));
		assertEquals("{lines=[{lineIndex=2}]}", body.get("params").toString());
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
