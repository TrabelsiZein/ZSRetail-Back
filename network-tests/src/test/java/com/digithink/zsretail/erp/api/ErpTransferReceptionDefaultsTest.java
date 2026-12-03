package com.digithink.zsretail.erp.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.erp.api.dto.ErpTransferReceiptResult;

/**
 * 3.6.0, Réception transfert, step E1: the ability TRANSFER_RECEPTION and the four methods of the ERP plug. A connector
 * that does not declare it (here the one without an ERP) answers each with ErpNotSupportedException, nothing read or
 * sent; the receipt's result keeps what the ERP answered.
 */
class ErpTransferReceptionDefaultsTest {

	@Test
	@DisplayName("A connector without the ability: the four methods throw ErpNotSupportedException, naming what was not done")
	void defaultsRefuse() {
		ErpConnector connector = new NoOpErpConnector();
		ErpNotSupportedException list = assertThrows(ErpNotSupportedException.class, connector::fetchTransfersInTransit);
		assertEquals("The ERP connector in effect does not receive transfers (no transfers read).", list.getMessage());
		ErpNotSupportedException one = assertThrows(ErpNotSupportedException.class,
				() -> connector.fetchTransferInTransit("TO-000123"));
		assertEquals("The ERP connector in effect does not receive transfers (no transfer read).", one.getMessage());
		ErpNotSupportedException quantity = assertThrows(ErpNotSupportedException.class,
				() -> connector.setTransferLineQuantityToReceive("t", "l", BigDecimal.ONE));
		assertEquals("The ERP connector in effect does not receive transfers (no quantity set).", quantity.getMessage());
		ErpNotSupportedException receive = assertThrows(ErpNotSupportedException.class,
				() -> connector.receiveTransfer("TO-000123", LocalDate.of(2026, 12, 3)));
		assertEquals("The ERP connector in effect does not receive transfers (nothing received).", receive.getMessage());
	}

	@Test
	@DisplayName("The ability exists; the connector none has none")
	void ability() {
		assertEquals("TRANSFER_RECEPTION", ErpAbility.TRANSFER_RECEPTION.name());
		assertFalse(ErpAbilities.of("none").contains(ErpAbility.TRANSFER_RECEPTION));
	}

	@Test
	@DisplayName("A receipt's result: received carries the receipt number as the external reference; of keeps a failure")
	void receiptResult() {
		ErpTransferReceiptResult done = ErpTransferReceiptResult.received("TO-000123", LocalDate.of(2026, 12, 3),
				"PTR-000045", Boolean.TRUE, "{request}", "{answer}", "http://bc/receiveTransfer");
		assertTrue(done.isSuccess());
		assertEquals("PTR-000045", done.getReceiptNo());
		assertEquals("PTR-000045", done.getExternalReference());
		assertEquals("TO-000123", done.getTransferOrderNo());
		assertEquals(LocalDate.of(2026, 12, 3), done.getPostingDate());
		assertEquals(Boolean.TRUE, done.getCompletelyReceived());
		assertEquals("http://bc/receiveTransfer", done.getUrl());
		assertNull(done.getFailure());

		ErpTransferReceiptResult failed = ErpTransferReceiptResult.of(ErpOperationResult
				.failure("no answer", "{request}", null, "http://bc/receiveTransfer").withFailure(ErpFailure.NO_ANSWER));
		assertFalse(failed.isSuccess());
		assertEquals(ErpFailure.NO_ANSWER, failed.getFailure());
		assertEquals("no answer", failed.getMessage());
		assertNull(failed.getReceiptNo());
		assertNull(failed.getCompletelyReceived());
	}

	@Test
	@DisplayName("A transfer read with its headers only has no lines (an empty list, never null)")
	void headersOnly() {
		assertTrue(new ErpTransferOrderDTO().getLines().isEmpty());
	}
}
