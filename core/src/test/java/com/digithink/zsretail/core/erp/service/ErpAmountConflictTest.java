package com.digithink.zsretail.core.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.core.erp.model.ErpCommunication;
import com.digithink.zsretail.core.erp.repository.ErpCommunicationRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.ErpConnector;
import com.digithink.zsretail.erp.api.dto.ErpClosingPaymentDTO;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpSessionDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.6.0, "already in the ERP with a different amount" (ErpAmountConflict, the one rule for every connector): a success
 * already in the ERP whose amount differs from ours by more than 10 millimes (or, for a closing, whose number of
 * payment lines differs) is a conflict, and its communications log row is a WARNING with both amounts. The ERP's
 * rounding (19.799 against 19.800) is not; a document posted now, a connector giving no amount (EMTOP, ZEN) and a
 * failure are never compared.
 */
class ErpAmountConflictTest {

	private final List<ErpCommunication> rows = new ArrayList<>();
	private ErpCommunicationService communications;

	@BeforeEach
	void setUp() {
		ErpCommunicationRepository repository = mock(ErpCommunicationRepository.class);
		when(repository.save(any())).thenAnswer(call -> {
			rows.add(call.getArgument(0));
			return call.getArgument(0);
		});
		GeneralSetupService setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode(ErpCommunicationService.GENERAL_SETUP_TRACKING_KEY)).thenReturn("ALL");
		communications = new ErpCommunicationService(repository, setup, new ObjectMapper());
	}

	// ─── The rule ────────────────────────────────────────────────────

	@Test
	@DisplayName("Up to 10 millimes: the same document (BC's rounding); beyond: a conflict, the ERP's amount")
	void tolerance() {
		assertEquals(new BigDecimal("0.010"), ErpAmountConflict.TOLERANCE);
		assertNull(ErpAmountConflict.ofTicket(ticket("19.800"), found("19.799")), "the known rounding");
		assertNull(ErpAmountConflict.ofTicket(ticket("22.000"), found("22.010")), "10 millimes: still ours");
		assertNull(ErpAmountConflict.ofTicket(ticket("22.000"), found("21.990")));
		assertEquals(new BigDecimal("22.011"), ErpAmountConflict.ofTicket(ticket("22.000"), found("22.011")));
		assertEquals(new BigDecimal("152.001"), ErpAmountConflict.ofReturn(ret("22.0"), found("152.001")),
				"tonight's return");
		assertNull(ErpAmountConflict.ofReturn(ret("73.3125"), found("73.31")));
	}

	@Test
	@DisplayName("Never compared: posted now, no amount from the connector (EMTOP, ZEN), a failure, no amount of ours")
	void notCompared() {
		ErpOperationResult postedNow = ErpOperationResult.success("SO1");
		assertNull(ErpAmountConflict.ofTicket(ticket("22.000"), postedNow));
		ErpOperationResult noAmount = ErpOperationResult.success("SO1").alreadyInErp(null, null);
		assertNull(ErpAmountConflict.ofTicket(ticket("22.000"), noAmount));
		ErpOperationResult failed = ErpOperationResult.failure("refused").alreadyInErp(new BigDecimal("1"), null);
		assertNull(ErpAmountConflict.ofTicket(ticket("22.000"), failed));
		assertNull(ErpAmountConflict.ofTicket(new ErpTicketDTO(), found("152.001")), "our total unknown");
		assertNull(ErpAmountConflict.ofTicket(ticket("22.000"), null));
	}

	@Test
	@DisplayName("A closing: BC's receipts against the sum of our payment lines, its count against their number")
	void closingReceiptsAndCount() {
		ErpSessionDTO ours = closing("40.000", "6.800");
		assertNull(ErpAmountConflict.ofClosing(ours, found("46.8", 2)), "the same receipts and lines");
		assertEquals(new BigDecimal("1048.5"), ErpAmountConflict.ofClosing(ours, found("1048.5", 11)), "tonight's");
		assertEquals(new BigDecimal("46.800"), ErpAmountConflict.ofClosing(ours, found("46.800", 3)),
				"the same sum, another number of lines: not ours either");
		assertNull(ErpAmountConflict.ofClosing(ours, found("46.8", null)), "no count from the ERP: the amount alone");
		assertEquals(new BigDecimal("46.800"), ErpAmountConflict.paymentsSum(ours.getPayments()));
		assertEquals(new BigDecimal("12"), ErpAmountConflict.ofClosing(closing(), found("12", 1)), "none of ours: 0");
	}

	// ─── The log row (ErpSynchronizationManager) ─────────────────────

	@Test
	@DisplayName("A conflict: one WARNING row, the connector's message then both amounts; the result says it too")
	void warningRow() {
		ErpConnector connector = mock(ErpConnector.class);
		when(connector.pushReturn(any())).thenReturn(said(found("152.001"), "parafendri: return R1 is already in"
				+ " Business Central as RT-0001: not posted again"));
		ErpOperationResult result = new ErpSynchronizationManager(connector, communications).pushReturn(ret("22.0"));
		assertTrue(result.isSuccess(), "never posted again: still a success");
		assertEquals(1, rows.size());
		ErpCommunication row = rows.get(0);
		assertEquals(ErpSyncOperation.EXPORT_RETURN, row.getOperation());
		assertEquals(ErpCommunicationStatus.WARNING, row.getStatus());
		assertEquals("parafendri: return R1 is already in Business Central as RT-0001: not posted again - already in the"
				+ " ERP with a different amount: ERP 152.001, ours 22.000: not posted again, to check in the ERP",
				row.getErrorMessage());
		assertEquals(row.getErrorMessage(), result.getMessage());
	}

	@Test
	@DisplayName("A closing in conflict: both receipts and both counts in the WARNING row")
	void closingWarningRow() {
		ErpConnector connector = mock(ErpConnector.class);
		when(connector.pushClosing(any())).thenReturn(found("1048.5", 11));
		new ErpSynchronizationManager(connector, communications).pushClosing(closing("40.000", "6.800"));
		assertEquals(ErpCommunicationStatus.WARNING, rows.get(0).getStatus());
		assertEquals("already in the ERP with a different amount: ERP 1048.500, ours 46.800, ERP 11 payment lines, ours"
				+ " 2: not posted again, to check in the ERP", rows.get(0).getErrorMessage());
	}

	@Test
	@DisplayName("The same amount, posted now, no amount (EMTOP, ZEN): SUCCESS as before, the message unchanged")
	void successRows() {
		ErpConnector connector = mock(ErpConnector.class);
		when(connector.pushTicket(any())).thenReturn(said(found("19.799"), "found"),
				said(ErpOperationResult.success("SO2"), "posted"),
				said(ErpOperationResult.success("SO3").alreadyInErp(null, null), "found, no amount"));
		ErpSynchronizationManager manager = new ErpSynchronizationManager(connector, communications);
		for (int i = 0; i < 3; i++) {
			manager.pushTicket(ticket("19.800"));
		}
		assertEquals(3, rows.size());
		rows.forEach(row -> assertEquals(ErpCommunicationStatus.SUCCESS, row.getStatus(), row.getErrorMessage()));
		assertEquals("found", rows.get(0).getErrorMessage());
		assertEquals("posted", rows.get(1).getErrorMessage());
		assertEquals("found, no amount", rows.get(2).getErrorMessage());
	}

	// ─── Fixtures ────────────────────────────────────────────────────

	private static ErpOperationResult said(ErpOperationResult result, String message) {
		result.setMessage(message);
		return result;
	}

	/** A success already in the ERP with this amount (and count). */
	private static ErpOperationResult found(String amount, Integer count) {
		return ErpOperationResult.success("ERP-1").alreadyInErp(new BigDecimal(amount), count);
	}

	private static ErpOperationResult found(String amount) {
		return found(amount, null);
	}

	private static ErpTicketDTO ticket(String total) {
		ErpTicketDTO ticket = new ErpTicketDTO();
		ticket.setTotalAmount(new BigDecimal(total));
		return ticket;
	}

	private static ErpReturnDTO ret(String total) {
		ErpReturnDTO ret = new ErpReturnDTO();
		ret.setTotalReturnAmount(new BigDecimal(total));
		return ret;
	}

	private static ErpSessionDTO closing(String... amounts) {
		ErpSessionDTO session = new ErpSessionDTO();
		for (String amount : amounts) {
			ErpClosingPaymentDTO payment = new ErpClosingPaymentDTO();
			payment.setAmount(new BigDecimal(amount));
			session.getPayments().add(payment);
		}
		return session;
	}
}
