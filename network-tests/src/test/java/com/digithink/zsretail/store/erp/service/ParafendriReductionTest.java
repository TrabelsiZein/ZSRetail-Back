package com.digithink.zsretail.store.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesOrder;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesReturnOrder;
import com.digithink.zsretail.connector.parafendri.mapper.ParafendriMapper;
import com.digithink.zsretail.core.erp.service.ErpCommunicationService;
import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.digithink.zsretail.support.Installations;

/**
 * 3.6.0 (ParaFendri, API v1.2 § 4.2): from the stored ticket to the body of POST salesOrders, through the store's
 * export (TicketExportService) and the connector's mapper: ticketAmount = the ticket's TTC with the stamp;
 * invoiceDiscountPercent (and discountPercent) = (discount + loyalty points) / the goods' TTC without the stamp. Business
 * Central spreads that % over the goods' lines only (the stamp's item refuses the invoice discount there), so goods ×
 * (1 − %) + stamp is our total. The cases: no reduction, a manual %, a manual amount, loyalty points, both together; a
 * return of a reduced ticket and a partial return (1 of 3) carry the sale's %.
 */
class ParafendriReductionTest {

	private static final double STAMP = 1.0;

	private ErpSynchronizationManager manager;
	private SalesHeaderRepository headers;
	private SalesLineRepository lines;
	private GeneralSetupService setup;
	private final ParafendriMapper mapper = new ParafendriMapper();
	@TempDir
	Path uploads;

	@BeforeEach
	void setUp() {
		manager = mock(ErpSynchronizationManager.class);
		headers = mock(SalesHeaderRepository.class);
		lines = mock(SalesLineRepository.class);
		setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode("DEFAULT_LOCATION")).thenReturn("PV-GREMDA");
		when(setup.findValueByCode("TAX_STAMP_ERP_ITEM_CODE")).thenReturn("TIMBRE");
		when(manager.pushTicket(any())).thenReturn(ErpOperationResult.success("CV-000001"));
		when(manager.pushReturn(any())).thenReturn(ErpOperationResult.success("CRV-000001"));
	}

	private static MockEnvironment parafendri() {
		MockEnvironment env = Installations.type("store");
		env.setProperty("erp.connector", "parafendri");
		return env;
	}

	private static SalesLine line(String code, double unitPrice, String quantity, double ttc) {
		Item item = new Item();
		item.setItemCode(code);
		SalesLine line = new SalesLine();
		line.setItem(item);
		line.setQuantity(new BigDecimal(quantity));
		line.setUnitPrice(unitPrice);
		line.setLineTotal(ttc / 1.19);
		line.setLineTotalIncludingVat(ttc);
		line.setSynched(false);
		return line;
	}

	/** Goods 45.000 + 27.000 = 72.000 TTC and the stamp 1.000: the till's total less the reductions. */
	private SalesHeader ticket(Double discountPct, Double discountAmount, Double loyalty) {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber("PV-GREMDA251130001");
		ticket.setSalesDate(LocalDateTime.of(2026, 11, 30, 10, 0));
		ticket.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		ticket.setDiscountPercentage(discountPct);
		ticket.setDiscountAmount(discountAmount);
		ticket.setLoyaltyDeductionAmount(loyalty);
		double reductions = (discountAmount == null ? 0 : discountAmount) + (loyalty == null ? 0 : loyalty);
		ticket.setTotalAmount(72.0 + STAMP - reductions);
		ticket.setSubtotal(0.0); // the HT: no longer read
		List<SalesLine> ticketLines = Arrays.asList(line("COS-COF-PAR-0001", 18.90756, "2", 45.0),
				line("COS-PAR-HOM-0007", 7.56303, "3", 27.0), line("TAX_STAMP", STAMP, "1", STAMP));
		when(lines.findBySalesHeader(ticket)).thenReturn(ticketLines);
		return ticket;
	}

	private ParafendriSalesOrder sent(SalesHeader ticket) {
		new TicketExportService(manager, headers, lines, setup, parafendri(), mock(ErpCommunicationService.class),
				new ErpInvoicePdfFiles(uploads.toString()), null).exportTicket(ticket);
		ArgumentCaptor<ErpTicketDTO> dto = ArgumentCaptor.forClass(ErpTicketDTO.class);
		verify(manager).pushTicket(dto.capture());
		List<String> warnings = new ArrayList<>();
		ParafendriSalesOrder order = mapper.salesOrder(dto.getValue(), "4110001", "PV-GREMDA", warnings);
		assertTrue(warnings.isEmpty(), warnings.toString());
		return order;
	}

	/** What Business Central computes: the goods' lines reduced by the %, the stamp's line untouched. */
	private static void bcTotalIsOurs(ParafendriSalesOrder order, SalesHeader ticket) {
		double bc = 72.0 * (1 - order.getInvoiceDiscountPercent().doubleValue() / 100.0) + STAMP;
		assertEquals(ticket.getTotalAmount(), bc, 0.001, "BC's amountIncludingVAT = our TTC");
		assertEquals(0, BigDecimal.valueOf(ticket.getTotalAmount()).compareTo(order.getTicketAmount()),
				"ticketAmount: the TTC, stamp included");
		assertEquals(order.getInvoiceDiscountPercent(), order.getDiscountPercent());
		assertNull(order.getInvoiceDiscountAmount(), "never sent");
		assertEquals("TIMBRE", order.getSalesOrderLines().get(2).getItemNo(), "the stamp's line, under its ERP code");
	}

	@Test
	@DisplayName("No reduction: invoiceDiscountPercent 0, ticketAmount 73.000 (stamp included)")
	void noReduction() {
		SalesHeader ticket = ticket(null, null, null);
		ParafendriSalesOrder order = sent(ticket);
		assertEquals(0, BigDecimal.ZERO.compareTo(order.getInvoiceDiscountPercent()));
		assertEquals(0, new BigDecimal("73").compareTo(order.getTicketAmount()));
		bcTotalIsOurs(order, ticket);
	}

	@Test
	@DisplayName("A manual 10 %: 7.200 off the goods, invoiceDiscountPercent 10 (not 9.86, the stamp is not in the base)")
	void manualPercent() {
		SalesHeader ticket = ticket(10.0, 7.2, null);
		ParafendriSalesOrder order = sent(ticket);
		assertEquals(new BigDecimal("10"), order.getInvoiceDiscountPercent());
		bcTotalIsOurs(order, ticket);
	}

	@Test
	@DisplayName("A manual amount of 5.000: 5 / 72 = 6.94444 %")
	void manualAmount() {
		SalesHeader ticket = ticket(null, 5.0, null);
		ParafendriSalesOrder order = sent(ticket);
		assertEquals(new BigDecimal("6.94444"), order.getInvoiceDiscountPercent());
		bcTotalIsOurs(order, ticket);
	}

	@Test
	@DisplayName("Loyalty points worth 4.000: 4 / 72 = 5.55556 %")
	void loyaltyPoints() {
		SalesHeader ticket = ticket(null, null, 4.0);
		ParafendriSalesOrder order = sent(ticket);
		assertEquals(new BigDecimal("5.55556"), order.getInvoiceDiscountPercent());
		bcTotalIsOurs(order, ticket);
	}

	@Test
	@DisplayName("Both: a 10 % discount (7.200) and 4.000 of points: 11.2 / 72 = 15.55556 %")
	void discountAndPoints() {
		SalesHeader ticket = ticket(10.0, 7.2, 4.0);
		ParafendriSalesOrder order = sent(ticket);
		assertEquals(new BigDecimal("15.55556"), order.getInvoiceDiscountPercent());
		bcTotalIsOurs(order, ticket);
	}

	// ─── Returns ────────────

	private ReturnHeader returnOf(SalesHeader sale, double refunded) {
		ReturnHeader ret = new ReturnHeader();
		ret.setReturnNumber("RET-202611-000001");
		ret.setReturnDate(LocalDateTime.of(2026, 11, 30, 11, 0));
		ret.setOriginalSalesHeader(sale);
		ret.setTotalReturnAmount(refunded);
		ret.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		return ret;
	}

	private static ReturnLine returned(SalesLine sold, String quantity, double ttc) {
		ReturnLine line = new ReturnLine();
		line.setItem(sold.getItem());
		line.setOriginalSalesLine(sold);
		line.setQuantity(new BigDecimal(quantity));
		line.setUnitPrice(sold.getUnitPrice());
		line.setUnitPriceIncludingVat(sold.getLineTotalIncludingVat() / sold.getQuantity().doubleValue());
		line.setLineTotal(ttc / 1.19);
		line.setLineTotalIncludingVat(ttc);
		line.setSynched(false);
		return line;
	}

	private ParafendriSalesReturnOrder sentReturn(ReturnHeader ret, List<ReturnLine> returnLines) {
		ReturnLineRepository returnLineRepository = mock(ReturnLineRepository.class);
		when(returnLineRepository.findByReturnHeader(ret)).thenReturn(returnLines);
		new ReturnExportService(manager, mock(ReturnHeaderRepository.class), returnLineRepository, setup, parafendri(),
				mock(ErpCommunicationService.class)).exportReturn(ret);
		ArgumentCaptor<ErpReturnDTO> dto = ArgumentCaptor.forClass(ErpReturnDTO.class);
		verify(manager).pushReturn(dto.capture());
		ParafendriSalesReturnOrder order = mapper.salesReturnOrder(dto.getValue(), "PV-GREMDA-RET-202611-000001",
				"4110001", "PV-GREMDA", null);
		assertNull(order.getInvoiceDiscountAmount(), "never sent");
		assertEquals(order.getInvoiceDiscountPercent(), order.getDiscountPercent());
		return order;
	}

	@Test
	@DisplayName("A return of a reduced ticket (both lines, 15.55556 % off): the same %, BC's total = the refund")
	void returnOfAReducedTicket() {
		SalesHeader sale = ticket(10.0, 7.2, 4.0);
		List<SalesLine> sold = lines.findBySalesHeader(sale);
		double refunded = 72.0 * (1 - 11.2 / 72.0); // as ReturnHeaderService: the goods' TTC × the factor
		List<ReturnLine> back = Arrays.asList(returned(sold.get(0), "2", 45.0), returned(sold.get(1), "3", 27.0));
		ParafendriSalesReturnOrder order = sentReturn(returnOf(sale, refunded), back);
		assertEquals(new BigDecimal("15.55556"), order.getInvoiceDiscountPercent());
		assertEquals(0, BigDecimal.valueOf(refunded).compareTo(order.getTicketAmount()), "the TTC refunded");
		assertEquals(refunded, 72.0 * (1 - order.getInvoiceDiscountPercent().doubleValue() / 100.0), 0.001);
	}

	@Test
	@DisplayName("A partial return (1 of 3, sold with 6.94444 % off): the sale's %, on the returned line's TTC")
	void partialReturn() {
		SalesHeader sale = ticket(null, 5.0, null);
		List<SalesLine> sold = lines.findBySalesHeader(sale);
		double lineTtc = 27.0 / 3; // 1 of the 3 returned
		double refunded = BigDecimal.valueOf(lineTtc * (1 - 5.0 / 72.0)).setScale(3, RoundingMode.HALF_UP).doubleValue();
		ParafendriSalesReturnOrder order = sentReturn(returnOf(sale, refunded),
				Arrays.asList(returned(sold.get(1), "1", lineTtc)));
		assertEquals(new BigDecimal("6.94444"), order.getInvoiceDiscountPercent(), "the sale's %: 1 - 8.375 / 9");
		assertEquals(1, order.getSalesReturnOrderLines().size());
		assertEquals(0, BigDecimal.ONE.compareTo(order.getSalesReturnOrderLines().get(0).getQuantity()));
		assertEquals(refunded, lineTtc * (1 - order.getInvoiceDiscountPercent().doubleValue() / 100.0), 0.0005,
				"BC's total = the refund");
	}
}
