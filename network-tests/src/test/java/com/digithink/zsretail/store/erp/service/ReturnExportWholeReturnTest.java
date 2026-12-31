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

import com.digithink.zsretail.connector.emtop.mapper.DynamicsNavMapper;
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
import com.digithink.zsretail.erp.api.dto.ErpReturnLineDTO;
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
	@DisplayName("3.7.0, exchange 2c: a return of another store's ticket: its number as a plain string, its customer when"
			+ " this store has it (else the default customer), each line's discount % and promotion from the snapshot")
	void foreignReturn() {
		ReturnHeader foreign = new ReturnHeader();
		foreign.setReturnNumber("RET-202612-000003");
		foreign.setReturnDate(LocalDateTime.of(2026, 12, 13, 10, 0));
		foreign.setOriginalStoreCode("S02");
		foreign.setOriginalSalesNumber("S02-T-1");
		foreign.setOriginalCustomerCode("C001");
		foreign.setTotalReturnAmount(45.0);
		foreign.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		Item item = new Item();
		item.setItemCode("A");
		ReturnLine line = new ReturnLine();
		line.setReturnHeader(foreign);
		line.setItem(item);
		line.setQuantity(BigDecimal.ONE);
		line.setUnitPrice(42.017);
		line.setUnitPriceIncludingVat(50.0);
		line.setLineTotal(42.017);
		line.setLineTotalIncludingVat(50.0);
		line.setSynched(false);
		line.setOriginalLineNo(1);
		line.setOriginalDiscountPercentage(12.5);
		line.setOriginalPromotionCode("P5");
		when(lines.findByReturnHeader(foreign)).thenReturn(Arrays.asList(line));
		when(setup.findValueByCode("PASSENGER_CUSTOMER")).thenReturn("PASS");
		com.digithink.zsretail.core.repository.CustomerRepository customers = mock(
				com.digithink.zsretail.core.repository.CustomerRepository.class);
		when(customers.findByCustomerCode("C001")).thenReturn(java.util.Optional.of(new com.digithink.zsretail.core.model.Customer()));
		when(manager.pushReturn(any())).thenReturn(ErpOperationResult.success("CRV-000009"));
		ReturnExportService service = service("parafendri");
		service.setCustomerRepository(customers);
		service.exportReturn(foreign);

		ArgumentCaptor<ErpReturnDTO> sent = ArgumentCaptor.forClass(ErpReturnDTO.class);
		verify(manager).pushReturn(sent.capture());
		ErpReturnDTO dto = sent.getValue();
		assertEquals("S02-T-1", dto.getOriginalSalesNumber());
		assertEquals("C001", dto.getCustomerExternalId(), "known in this store");
		assertEquals(new BigDecimal("12.5"), dto.getLines().get(0).getDiscountPercentage());
		assertEquals("P5", dto.getLines().get(0).getPromotionCode());
		assertEquals("S02-T-1", dto.getLines().get(0).getOriginalSalesLineNumber());
		assertNull(dto.getPromotionCode(), "3.13.1: the snapshot has no promotion of the whole ticket");
		assertNull(dto.getConventionCode());

		// The customer unknown here: the store's default customer
		assertEquals("PASS", service.foreignCustomerCode("C999"));
		assertEquals("PASS", service.foreignCustomerCode(null));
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
		assertNull(ret.getErpConflictAmount(), "3.6.0: posted now, nothing compared");
	}

	@Test
	@DisplayName("3.13.1: a return carries its original ticket's promotion on the whole ticket and convention, by their"
			+ " codes; a ticket without: null")
	void headerCodes() {
		com.digithink.zsretail.core.convention.repository.ConventionRepository conventions = mock(
				com.digithink.zsretail.core.convention.repository.ConventionRepository.class);
		when(conventions.findCodes(java.util.Collections.singletonList(7L)))
				.thenReturn(java.util.Collections.singletonList(new Object[] { 7L, "STEG" }));
		when(manager.pushReturn(any())).thenReturn(ErpOperationResult.success("CRV-000001"));
		ReturnExportService service = service("parafendri");
		service.setConventionRepository(conventions);
		service.exportReturn(ret);
		Promotion cart = new Promotion();
		cart.setCode("PANIER10");
		ret.getOriginalSalesHeader().setPromotion(cart);
		ret.getOriginalSalesHeader().setConventionId(7L);
		ret.setErpNo(null);
		ret.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		service.exportReturn(ret);

		ArgumentCaptor<ErpReturnDTO> sent = ArgumentCaptor.forClass(ErpReturnDTO.class);
		verify(manager, times(2)).pushReturn(sent.capture());
		assertNull(sent.getAllValues().get(0).getPromotionCode());
		assertNull(sent.getAllValues().get(0).getConventionCode());
		assertEquals("PANIER10", sent.getAllValues().get(1).getPromotionCode());
		assertEquals("STEG", sent.getAllValues().get(1).getConventionCode());
	}

	@Test
	@DisplayName("3.6.0: already in the ERP with another total (152.001, ours 69.041): kept as the ERP's number,"
			+ " TOTALLY_SYNCHED (never posted again), the ERP's total in erp_conflict_amount; within 10 millimes: none")
	void alreadyInErpNotOurs() {
		when(manager.pushReturn(any())).thenReturn(ErpOperationResult.success("RT-0001")
				.alreadyInErp(new BigDecimal("152.001"), null));
		service("parafendri").exportReturn(ret);
		assertEquals("RT-0001", ret.getErpNo());
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ret.getSynchronizationStatus());
		assertEquals(Double.valueOf(152.001), ret.getErpConflictAmount());

		ret.setErpNo(null);
		ret.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		when(manager.pushReturn(any())).thenReturn(ErpOperationResult.success("CRV-000001")
				.alreadyInErp(new BigDecimal("69.04"), null));
		service("parafendri").exportReturn(ret);
		assertNull(ret.getErpConflictAmount(), "BC's rounding: the same return");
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
	@DisplayName("A partial return (1 of 3): the % comes from the ORIGINAL sales line, not from the returned quantity's amounts")
	void partialReturnDiscountFromOriginalLine() {
		SalesLine sold = returnLines.get(1).getOriginalSalesLine();
		sold.setUnitPrice(25.0);
		sold.setQuantity(new BigDecimal("3"));
		sold.setDiscountAmount(15.0);
		sold.setLineTotal(60.0); // 75 gross HT, 15 off: 20 %
		ReturnLine returned = returnLines.get(1);
		returned.setQuantity(BigDecimal.ONE);
		returned.setUnitPrice(25.0);
		returned.setLineTotal(25.0); // the returned line's own amounts would say 0 %: never read for the %
		when(manager.pushReturn(any())).thenReturn(ErpOperationResult.success("CRV-000001"));
		service("parafendri").exportReturn(ret);

		ArgumentCaptor<ErpReturnDTO> sent = ArgumentCaptor.forClass(ErpReturnDTO.class);
		verify(manager).pushReturn(sent.capture());
		assertEquals(0, BigDecimal.ONE.compareTo(sent.getValue().getLines().get(1).getQuantity()), "1 returned");
		assertEquals(20.0, sent.getValue().getLines().get(1).getDiscountPercentage().doubleValue(), 1e-9,
				"1 - 60 / (25 x 3), the original line's");
	}

	@Test
	@DisplayName("EMTOP: a line sold with a fixed-amount discount now goes with its % (pushReturnLine, Line_Discount_Percent)")
	void emtopLineDiscountFallback() {
		SalesLine sold = returnLines.get(1).getOriginalSalesLine();
		sold.setUnitPrice(25.0);
		sold.setQuantity(new BigDecimal("2"));
		sold.setDiscountAmount(5.0);
		sold.setLineTotal(45.0); // no stored %: 10 % derived
		when(manager.pushReturnHeader(any())).thenReturn(ErpOperationResult.success("RO-000001"));
		when(manager.pushReturnLine(any(), anyString(), any())).thenReturn(ErpOperationResult.success("RO-000001"));
		when(manager.updateReturnStatus("RO-000001", true)).thenReturn(ErpOperationResult.success("RO-000001"));
		service("emtop").exportReturn(ret);

		verify(manager, never()).pushReturn(any());
		ArgumentCaptor<ErpReturnLineDTO> sent = ArgumentCaptor.forClass(ErpReturnLineDTO.class);
		verify(manager, times(2)).pushReturnLine(any(), eq("RO-000001"), sent.capture());
		assertNull(sent.getAllValues().get(0).getDiscountPercentage(), "no discount at all: none, as before");
		assertEquals(10.0, sent.getAllValues().get(1).getDiscountPercentage().doubleValue(), 1e-9);
		// NAV's body: Line_Discount_Percent
		assertEquals(10.0, new DynamicsNavMapper().toReturnLineDTO(sent.getAllValues().get(1), "RO-000001")
				.getLineDiscountPercent(), 1e-9);
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, ret.getSynchronizationStatus());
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
	@DisplayName("3.7.0, exchange: its return (a voucher return naming its ticket) goes exactly as a voucher return, on"
			+ " Business Central (pushReturn) and on NAV (the header, then the lines)")
	void exchangeReturnAsVoucherReturn() throws Exception {
		com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper()
				.findAndRegisterModules();
		ret.setReturnType(com.digithink.zsretail.core.model.enumeration.ReturnType.RETURN_VOUCHER);
		String[] sent = new String[4];
		for (int run = 0; run < 2; run++) {
			ret.setExchangeSalesHeaderId(run == 0 ? null : 55L);
			ret.setErpNo(null);
			ret.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
			returnLines.forEach(l -> l.setSynched(false));

			manager = mock(ErpSynchronizationManager.class);
			when(manager.pushReturn(any())).thenReturn(ErpOperationResult.success("CRV-000001"));
			service("parafendri").exportReturn(ret);
			ArgumentCaptor<ErpReturnDTO> whole = ArgumentCaptor.forClass(ErpReturnDTO.class);
			verify(manager).pushReturn(whole.capture());
			sent[run] = json.writeValueAsString(whole.getValue());

			ret.setErpNo(null);
			ret.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
			manager = mock(ErpSynchronizationManager.class);
			when(manager.pushReturnHeader(any())).thenReturn(ErpOperationResult.failure("stop after the header"));
			assertThrows(RuntimeException.class, () -> service("emtop").exportReturn(ret));
			ArgumentCaptor<ErpReturnDTO> header = ArgumentCaptor.forClass(ErpReturnDTO.class);
			verify(manager).pushReturnHeader(header.capture());
			sent[2 + run] = json.writeValueAsString(header.getValue());
		}
		assertEquals(sent[0], sent[1], "Business Central: the same body");
		assertEquals(sent[2], sent[3], "NAV: the same header");
		assertFalse(sent[1].contains("exchange") || sent[3].contains("exchange"), sent[1]);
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
