package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import com.digithink.zsretail.core.model.AcceptedTicket;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;

/** 3.12.0: what a store counts before a payment method or an accepted ticket is deleted (as before the move to core). */
class StorePaymentMethodUsesTest {

	private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
	private final ScannedTicketPaymentRepository scanned = mock(ScannedTicketPaymentRepository.class);
	private final StorePaymentMethodUses uses = new StorePaymentMethodUses(jdbc, scanned, null);

	@Test
	@DisplayName("A method: its payments, the payment changes from or to it, the session counts; a line: the sales it paid")
	void counts() {
		PaymentMethod method = new PaymentMethod();
		method.setId(20L);
		when(jdbc.queryForObject(eq(StorePaymentMethodUses.USES), eq(Integer.class), eq(20L), eq(20L), eq(20L), eq(20L)))
				.thenReturn(3);
		assertEquals(3, uses.ofMethod(method));
		assertTrue(StorePaymentMethodUses.USES.contains("FROM payment WHERE payment_method_id = ?"));
		assertTrue(StorePaymentMethodUses.USES.contains("old_payment_method_id = ? OR new_payment_method_id = ?"));
		assertTrue(StorePaymentMethodUses.USES.contains("FROM session_cash_count WHERE payment_method_id = ?"));
		AcceptedTicket line = new AcceptedTicket();
		when(scanned.countByAcceptedTicket(line)).thenReturn(2L);
		assertEquals(2, uses.ofTicket(line));
	}
}
