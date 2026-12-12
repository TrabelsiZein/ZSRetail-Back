package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.returns.ReturnSettings;
import com.digithink.zsretail.core.service.QuantityPolicy;
import com.digithink.zsretail.store.controller.ReturnHeaderAPI;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;

/**
 * 3.7.0, exchange part 1a: the return modes in the return flow. A voucher return needs RETURN_VOUCHER_ENABLED (the row
 * absent: allowed); a ticket paid with scanned tickets with the voucher off is refused (by processReturn and when it is
 * looked up); an empty MAX_DAYS_FOR_RETURN is no limit. The checks run before anything is written: a request that passes
 * them stops here on its empty lines ("At least one return line is required").
 */
class ReturnModesTest {

	private static final String NO_LINES = "At least one return line is required";

	private final Map<String, String> settings = new HashMap<>();
	private final SalesHeader ticket = new SalesHeader();
	private final ScannedTicketPaymentRepository scannedTickets = mock(ScannedTicketPaymentRepository.class);
	private final SalesHeaderRepository salesHeaders = mock(SalesHeaderRepository.class);
	private ReturnHeaderService service;

	@BeforeEach
	void setUp() {
		settings.clear();
		ticket.setId(5L);
		ticket.setSalesNumber("LOC001261212001");
		ticket.setStatus(TransactionStatus.COMPLETED);
		ticket.setSalesDate(LocalDateTime.now().minusDays(2));
		when(salesHeaders.findBySalesNumber(ticket.getSalesNumber())).thenReturn(Optional.of(ticket));

		GeneralSetupRepository setup = mock(GeneralSetupRepository.class);
		when(setup.findByCode(anyString())).thenAnswer(call -> {
			String code = call.getArgument(0);
			if (!settings.containsKey(code)) return Optional.empty();
			GeneralSetup row = new GeneralSetup();
			row.setCode(code);
			row.setValeur(settings.get(code));
			return Optional.of(row);
		});
		CashierSessionRepository sessions = mock(CashierSessionRepository.class);
		when(sessions.findByCashierAndStatus(any(), any())).thenReturn(Optional.of(new CashierSession()));

		service = new ReturnHeaderService();
		ReflectionTestUtils.setField(service, "generalSetupRepository", setup);
		ReflectionTestUtils.setField(service, "cashierSessionRepository", sessions);
		ReflectionTestUtils.setField(service, "salesHeaderRepository", salesHeaders);
		ReflectionTestUtils.setField(service, "scannedTicketPaymentRepository", scannedTickets);
	}

	private Exception refusal(ReturnType type) {
		ProcessReturnRequestDTO request = new ProcessReturnRequestDTO();
		request.setTicketNumber(ticket.getSalesNumber());
		request.setReturnType(type);
		request.setReturnLines(new ArrayList<>());
		UserAccount cashier = new UserAccount();
		cashier.setUsername("cashier");
		return assertThrows(Exception.class, () -> service.processReturn(request, cashier));
	}

	@Test
	@DisplayName("The row absent: a voucher return is allowed, as before 3.7.0")
	void voucherRowAbsent() {
		assertTrue(service.isReturnVoucherEnabled());
		assertEquals(NO_LINES, refusal(ReturnType.RETURN_VOUCHER).getMessage());
	}

	@Test
	@DisplayName("RETURN_VOUCHER_ENABLED false: a voucher return is refused; a cash return stays ruled by ENABLE_SIMPLE_RETURN")
	void voucherOff() {
		settings.put(ReturnSettings.VOUCHER, "false");
		assertEquals(ReturnHeaderService.VOUCHER_NOT_ENABLED, refusal(ReturnType.RETURN_VOUCHER).getMessage());
		assertEquals("Simple return is not enabled", refusal(ReturnType.SIMPLE_RETURN).getMessage(), "cash row absent: off");
		settings.put(ReturnSettings.CASH_REFUND, "true");
		assertEquals(NO_LINES, refusal(ReturnType.SIMPLE_RETURN).getMessage());
	}

	@Test
	@DisplayName("A ticket paid with scanned tickets: with the voucher on, the 3.2.0 refusal of cash; with it off, its own")
	void scannedTickets() {
		settings.put(ReturnSettings.CASH_REFUND, "true");
		when(scannedTickets.existsByPayment_SalesHeader(ticket)).thenReturn(true);
		assertTrue(refusal(ReturnType.SIMPLE_RETURN).getMessage().contains("Faites un bon de retour"), "unchanged");
		assertEquals(NO_LINES, refusal(ReturnType.RETURN_VOUCHER).getMessage());
		settings.put(ReturnSettings.VOUCHER, "false");
		assertEquals(ReturnHeaderService.SCANNED_TICKETS_NO_MODE, refusal(ReturnType.SIMPLE_RETURN).getMessage());
		assertEquals(ReturnHeaderService.VOUCHER_NOT_ENABLED, refusal(ReturnType.RETURN_VOUCHER).getMessage());
	}

	@Test
	@DisplayName("MAX_DAYS_FOR_RETURN: empty or spaces = no limit; a number still limits; the row absent: no limit")
	void period() {
		ticket.setSalesDate(LocalDateTime.now().minusDays(400));
		assertTrue(service.canReturnTicket(ticket), "the row absent");
		settings.put(ReturnSettings.MAX_DAYS, "");
		assertTrue(service.canReturnTicket(ticket), "empty");
		settings.put(ReturnSettings.MAX_DAYS, "   ");
		assertTrue(service.canReturnTicket(ticket), "spaces");
		settings.put(ReturnSettings.MAX_DAYS, "10");
		assertFalse(service.canReturnTicket(ticket), "400 days > 10");
		ticket.setSalesDate(LocalDateTime.now().minusDays(10));
		assertTrue(service.canReturnTicket(ticket), "the 10th day");
	}

	@Test
	@DisplayName("isExchangeEnabled: only \"true\" (the row absent: off)")
	void exchange() {
		assertFalse(service.isExchangeEnabled());
		settings.put(ReturnSettings.EXCHANGE, "true");
		assertTrue(service.isExchangeEnabled());
	}

	private ReturnHeaderAPI api() {
		ReturnHeaderAPI api = new ReturnHeaderAPI();
		ReflectionTestUtils.setField(api, "service", service);
		ReflectionTestUtils.setField(api, "salesHeaderRepository", salesHeaders);
		ReflectionTestUtils.setField(api, "salesLineRepository", mock(SalesLineRepository.class));
		ReflectionTestUtils.setField(api, "returnHeaderRepository", mock(ReturnHeaderRepository.class));
		ReflectionTestUtils.setField(api, "returnLineRepository", mock(ReturnLineRepository.class));
		ReflectionTestUtils.setField(api, "quantityPolicy", mock(QuantityPolicy.class));
		return api;
	}

	@Test
	@DisplayName("ticket-details tells the modes; a ticket paid with scanned tickets with the voucher off is refused")
	@SuppressWarnings("unchecked")
	void ticketDetails() {
		ResponseEntity<?> answer = api().getTicketDetails(ticket.getSalesNumber());
		assertEquals(200, answer.getStatusCode().value());
		Map<String, Object> body = (Map<String, Object>) answer.getBody();
		assertEquals(false, body.get("isSimpleReturnEnabled"));
		assertEquals(true, body.get("isReturnVoucherEnabled"), "the row absent");
		assertEquals(false, body.get("isExchangeEnabled"));
		assertEquals(false, body.get("paidByScannedTickets"));

		when(scannedTickets.existsByPayment_SalesHeader(ticket)).thenReturn(true);
		assertEquals(200, api().getTicketDetails(ticket.getSalesNumber()).getStatusCode().value(), "voucher on: offered");
		settings.put(ReturnSettings.VOUCHER, "false");
		ResponseEntity<?> refused = api().getTicketDetails(ticket.getSalesNumber());
		assertEquals(400, refused.getStatusCode().value());
		assertTrue(String.valueOf(refused.getBody()).contains(ReturnHeaderService.SCANNED_TICKETS_NO_MODE),
				String.valueOf(refused.getBody()));
	}

	@Test
	@DisplayName("3.7.0, exchange part 1b: the ticket paid with scanned tickets, the voucher off, is let through while the"
			+ " exchange is on (for the exchange only)")
	@SuppressWarnings("unchecked")
	void ticketDetailsScannedTicketsForTheExchange() {
		when(scannedTickets.existsByPayment_SalesHeader(ticket)).thenReturn(true);
		settings.put(ReturnSettings.VOUCHER, "false");
		settings.put(ReturnSettings.EXCHANGE, "true");
		ResponseEntity<?> answer = api().getTicketDetails(ticket.getSalesNumber());
		assertEquals(200, answer.getStatusCode().value());
		Map<String, Object> body = (Map<String, Object>) answer.getBody();
		assertEquals(false, body.get("isReturnVoucherEnabled"));
		assertEquals(true, body.get("isExchangeEnabled"));
		assertEquals(true, body.get("paidByScannedTickets"), "the till offers the exchange only");
	}

	@Test
	@DisplayName("3.7.0, exchange part 1c: the ticket's loyalty member in the ticket's summary (none: no key)")
	@SuppressWarnings("unchecked")
	void ticketDetailsLoyaltyMember() {
		Map<String, Object> without = (Map<String, Object>) ((Map<String, Object>) api().getTicketDetails(ticket.getSalesNumber())
				.getBody()).get("ticket");
		assertFalse(without.containsKey("loyaltyMember"));
		com.digithink.zsretail.core.model.LoyaltyMember member = new com.digithink.zsretail.core.model.LoyaltyMember();
		member.setId(12L);
		member.setCardNumber("FID-12");
		member.setFirstName("Amel");
		member.setLastName("Ben Salah");
		member.setLoyaltyPoints(340);
		ticket.setLoyaltyMember(member);
		Map<String, Object> summary = (Map<String, Object>) ((Map<String, Object>) api().getTicketDetails(ticket.getSalesNumber())
				.getBody()).get("ticket");
		Map<String, Object> shown = (Map<String, Object>) summary.get("loyaltyMember");
		assertEquals(12L, shown.get("id"));
		assertEquals("FID-12", shown.get("cardNumber"));
		assertEquals("Amel", shown.get("firstName"));
		assertEquals("Ben Salah", shown.get("lastName"));
		assertEquals(340, shown.get("loyaltyPoints"));
	}
}
