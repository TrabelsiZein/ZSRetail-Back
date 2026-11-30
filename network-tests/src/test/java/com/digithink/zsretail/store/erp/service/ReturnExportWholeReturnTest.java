package com.digithink.zsretail.store.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.connector.parafendri.connector.ParafendriConnector;
import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.core.erp.service.ErpCommunicationService;
import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.support.Installations;

/**
 * 3.6.0 (ParaFendri returns): ReturnExportService with a connector that posts tickets whole (WHOLE_TICKET_EXPORT,
 * parafendri) posts a return whole: one pushReturn with every line, success = the ERP number, the return and its
 * lines TOTALLY_SYNCHED at once; Business Central's Double = a success too, its warning written once as a WARNING row
 * of the communications log; failure = nothing changed, retried next run; a return with its ERP number is never posted
 * again. Any other connector (emtop) or none: today's path, the header first, never pushReturn.
 */
class ReturnExportWholeReturnTest {

	private ErpSynchronizationManager manager;
	private ReturnHeaderRepository headers;
	private ReturnLineRepository lines;
	private GeneralSetupService setup;
	private ErpCommunicationService communications;
	private ReturnHeader ret;
	private List<ReturnLine> returnLines;

	@BeforeEach
	void setUp() {
		manager = mock(ErpSynchronizationManager.class);
		headers = mock(ReturnHeaderRepository.class);
		lines = mock(ReturnLineRepository.class);
		setup = mock(GeneralSetupService.class);
		communications = mock(ErpCommunicationService.class);
		when(setup.findValueByCode("DEFAULT_LOCATION")).thenReturn("PV-GREMDA");
		SalesHeader sale = new SalesHeader();
		sale.setSalesNumber("PV-GREMDA251031001");
		CashierSession session = new CashierSession();
		session.setSessionNumber("SES-0051");
		ret = new ReturnHeader();
		ret.setReturnNumber("RET-202611-000001");
		ret.setReturnDate(LocalDateTime.of(2026, 11, 2, 16, 40));
		ret.setOriginalSalesHeader(sale);
		ret.setCashierSession(session);
		ret.setTotalReturnAmount(69.041);
		ret.setDiscountPercentage(4.10959);
		ret.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		Promotion promotion = new Promotion();
		promotion.setCode("PROMO10");
		returnLines = Arrays.asList(line("COS-COF-PAR-0001", 18.90756, 22.5, null),
				line("COS-PAR-HOM-0007", 25.21008, 54.0, promotion));
		when(lines.findByReturnHeader(ret)).thenReturn(returnLines);
	}

	private static ReturnLine line(String itemCode, double unitPrice, double ttc, Promotion promotion) {
		Item item = new Item();
		item.setItemCode(itemCode);
		SalesLine sold = new SalesLine();
		sold.setItem(item);
		sold.setPromotion(promotion);
		ReturnLine line = new ReturnLine();
		line.setItem(item);
		line.setOriginalSalesLine(sold);
		line.setQuantity(BigDecimal.ONE);
		line.setUnitPrice(unitPrice);
		line.setUnitPriceIncludingVat(ttc);
		line.setLineTotal(ttc / 1.19);
		line.setLineTotalIncludingVat(ttc);
		line.setSynched(false);
		return line;
	}

	private ReturnExportService service(String connector) {
		MockEnvironment env = Installations.type("store");
		env.setProperty("erp.connector", connector);
		return new ReturnExportService(manager, headers, lines, setup, env, communications);
	}

	@Test
	@DisplayName("A whole return, accepted: one pushReturn with its lines, the ERP number, everything synchronized at once")
	void wholeAccepted() {
		when(manager.pushReturn(any())).thenReturn(ErpOperationResult.success("CRV-000001"));
		service("parafendri").exportReturn(ret);

		ArgumentCaptor<ErpReturnDTO> sent = ArgumentCaptor.forClass(ErpReturnDTO.class);
		verify(manager).pushReturn(sent.capture());
		verify(manager, never()).pushReturnHeader(any());
		verify(manager, never()).pushReturnLine(any(), any(), any());
		verify(manager, never()).updateReturnStatus(anyString(), anyBoolean());
		assertEquals("CRV-000001", ret.getErpNo());
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ret.getSynchronizationStatus());
		assertTrue(returnLines.stream().allMatch(ReturnLine::getSynched), "every line at once");
		verify(headers).save(ret);
		verify(communications, never()).logOperation(any(), any(), any(), any(), any(), any(), any(), any());

		ErpReturnDTO dto = sent.getValue();
		assertEquals("RET-202611-000001", dto.getReturnNumber());
		assertEquals("PV-GREMDA251031001", dto.getOriginalSalesNumber(), "originalTicketNo");
		assertEquals("SES-0051", dto.getCashierSessionId(), "fenceNo");
		assertEquals(new BigDecimal("69.041"), dto.getTotalReturnAmount(), "the TTC refunded");
		assertEquals(2, dto.getLines().size());
		assertNull(dto.getLines().get(0).getPromotionCode());
		assertEquals("PROMO10", dto.getLines().get(1).getPromotionCode(), "the original sales line's promotion");
		assertEquals(new BigDecimal("18.90756"), dto.getLines().get(0).getUnitPrice(), "HT, as stored");
	}

	@Test
	@DisplayName("A return line's discount %: the original line's stored %, else derived as a sales line's (total vs price x qty)")
	void lineDiscountFallback() {
		SalesLine stored = returnLines.get(0).getOriginalSalesLine();
		stored.setDiscountPercentage(10.0);
		SalesLine derived = returnLines.get(1).getOriginalSalesLine();
		derived.setUnitPrice(25.0);
		derived.setQuantity(new BigDecimal("2"));
		derived.setDiscountAmount(5.0);
		derived.setLineTotal(45.0);
		when(manager.pushReturn(any())).thenReturn(ErpOperationResult.success("CRV-000001"));
		service("parafendri").exportReturn(ret);

		ArgumentCaptor<ErpReturnDTO> sent = ArgumentCaptor.forClass(ErpReturnDTO.class);
		verify(manager).pushReturn(sent.capture());
		assertEquals(0, new BigDecimal("10.0").compareTo(sent.getValue().getLines().get(0).getDiscountPercentage()),
				"stored");
		assertEquals(10.0, sent.getValue().getLines().get(1).getDiscountPercentage().doubleValue(), 1e-9,
				"derived: 1 - 45 / (25 x 2)");
		// The same rule as a ticket's line (one helper)
		assertEquals(sent.getValue().getLines().get(1).getDiscountPercentage(),
				TicketExportService.lineDiscountPercent(derived));

		// Neither a stored % nor a discount amount: none
		derived.setDiscountAmount(null);
		assertNull(TicketExportService.lineDiscountPercent(derived));
	}

	@Test
	@DisplayName("Answered Double: synchronized with that number (never posted again), one WARNING row naming it")
	void doubleAnswer() {
		String warning = ParafendriConnector.doubleWarning("RET-202611-000001", "CRV-000002");
		when(manager.pushReturn(any())).thenReturn(ErpOperationResult.success("CRV-000002").addWarning(warning));
		when(headers.findByStatusAndSynchronizationStatusNot(TransactionStatus.COMPLETED,
				SynchronizationStatus.TOTALLY_SYNCHED)).thenReturn(Arrays.asList(ret));
		service("parafendri").exportReturns();

		assertEquals("CRV-000002", ret.getErpNo());
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ret.getSynchronizationStatus());
		assertTrue(returnLines.stream().allMatch(ReturnLine::getSynched));
		verify(communications, times(1)).logOperation(eq(ErpSyncOperation.EXPORT_RETURN), any(), any(),
				eq(ErpCommunicationStatus.WARNING), any(), eq(warning), any(), any());

		// Picked up again (e.g. by mistake): its ERP number is there, nothing posted
		ret.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
		service("parafendri").exportReturn(ret);
		verify(manager, times(1)).pushReturn(any());
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ret.getSynchronizationStatus());
	}

	@Test
	@DisplayName("A run of two returns with the same connector warning: one WARNING row, at the run's end")
	void oneWarningPerRun() {
		ReturnHeader second = new ReturnHeader();
		second.setReturnNumber("RET-202611-000002");
		second.setReturnDate(LocalDateTime.of(2026, 11, 2, 17, 0));
		second.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		when(lines.findByReturnHeader(second)).thenReturn(returnLines);
		when(headers.findByStatusAndSynchronizationStatusNot(TransactionStatus.COMPLETED,
				SynchronizationStatus.TOTALLY_SYNCHED)).thenReturn(Arrays.asList(ret, second));
		when(manager.pushReturn(any())).thenAnswer(
				call -> ErpOperationResult.success("CRV-1").addWarning(ParafendriConnector.NO_RETURN_DOUBLE_GUARD));
		service("parafendri").exportReturns();
		verify(manager, times(2)).pushReturn(any());
		verify(communications, times(1)).logOperation(eq(ErpSyncOperation.EXPORT_RETURN), any(), any(),
				eq(ErpCommunicationStatus.WARNING), any(), eq(ParafendriConnector.NO_RETURN_DOUBLE_GUARD), any(), any());
	}

	@Test
	@DisplayName("A whole return, refused: nothing changed (retried next run), counted as an error")
	void wholeRefused() {
		when(manager.pushReturn(any()))
				.thenReturn(ErpOperationResult.failure("parafendri: posting the return ... failed: HTTP 400"));
		RuntimeException failed = assertThrows(RuntimeException.class, () -> service("parafendri").exportReturn(ret));
		assertEquals("parafendri: posting the return ... failed: HTTP 400", failed.getMessage());
		assertNull(ret.getErpNo());
		assertEquals(SynchronizationStatus.NOT_SYNCHED, ret.getSynchronizationStatus());
		assertFalse(returnLines.stream().anyMatch(ReturnLine::getSynched), "nothing partial");
		verify(headers, never()).save(any());
		verify(lines, never()).save(any());
	}

	@Test
	@DisplayName("EMTOP (and no connector): today's path, the header first, never pushReturn")
	void otherConnectors() {
		for (String connector : new String[] { "emtop", "none" }) {
			when(manager.pushReturnHeader(any())).thenReturn(ErpOperationResult.failure("stop after the header"));
			assertThrows(RuntimeException.class, () -> service(connector).exportReturn(ret), connector);
			verify(manager, never()).pushReturn(any());
		}
		verify(manager, times(2)).pushReturnHeader(any());
	}
}
