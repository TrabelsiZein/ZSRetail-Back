package com.digithink.zsretail.connector.parafendri.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;

import com.digithink.zsretail.connector.parafendri.ParafendriReturns;
import com.digithink.zsretail.connector.parafendri.ParafendriTickets;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesOrder;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesReturnOrder;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * ParaFendri, step 6: a ticket to the body of POST salesOrders (the sample salesOrder-request.json): the header, the
 * lines numbered 10000, 20000, ... by their position among the lines sent, the price before VAT as stored, the free line
 * at 100 %, the tax stamp's ERP code (without one: no stamp line, warned once), fenceNo the session. 3.6.0 (API v1.2
 * § 4.2): ticketAmount the TTC, stamp included; the ticket-wide reduction as invoiceDiscountPercent (and discountPercent),
 * its % of the goods' TTC without the stamp; invoiceDiscountAmount never in the body. The return's: the same %, derived
 * from its refund and its lines' TTC.
 */
class ParafendriSalesOrderMapperTest {

	private final ParafendriMapper mapper = new ParafendriMapper();

	static String sample(String name) throws IOException {
		try (InputStream in = ParafendriSalesOrderMapperTest.class.getResourceAsStream("/parafendri/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	@Test
	@DisplayName("The body of the POST, header and lines, exactly the sample (no orderStatus, no amountIncludingVAT:"
			+ " Business Central sets them)")
	void body() throws Exception {
		List<String> warnings = new ArrayList<>();
		ParafendriSalesOrder order = mapper.salesOrder(ParafendriTickets.ticket(), " C-GREMDA ", "PV-GREMDA", warnings);
		String body = new ObjectMapper().writeValueAsString(order);
		JSONAssert.assertEquals(sample("salesOrder-request.json"), body, true);
		assertEquals(Collections.emptyList(), warnings);
		assertTrue(!body.contains("amountIncludingVAT"), "read-only in BC (HTTP 400 when sent), header or line");
		assertTrue(!body.contains("invoiceDiscountAmount"), "never sent: it would win over the %");
	}

	@Test
	@DisplayName("The fields one by one: dates, totals, the reduction as invoiceDiscountPercent, the lines' numbers and price")
	void fields() {
		ParafendriSalesOrder order = mapper.salesOrder(ParafendriTickets.ticket(), "C-GREMDA", "PV-GREMDA", null);
		assertEquals("2026-10-31", order.getOrderDate());
		assertEquals("2026-10-31", order.getPostingDate());
		assertEquals(new BigDecimal("70.0"), order.getTicketAmount(), "the TTC paid, stamp included");
		assertEquals(new BigDecimal("4.16667"), order.getInvoiceDiscountPercent(),
				"3 / 72: the goods' TTC without the stamp, 5 decimals");
		assertEquals(order.getInvoiceDiscountPercent(), order.getDiscountPercent(), "the same %");
		assertNull(order.getInvoiceDiscountAmount());
		assertEquals("SES-0042", order.getFenceNo());
		assertEquals(4, order.getSalesOrderLines().size());
		ParafendriSalesOrder.Line free = order.getSalesOrderLines().get(2);
		assertEquals(Integer.valueOf(30000), free.getLineNo());
		assertEquals(new BigDecimal("18.90756"), free.getUnitPrice(), "never rounded");
		assertEquals(new BigDecimal("100"), free.getLineDiscountPercent());
		assertEquals("", order.getSalesOrderLines().get(0).getPromotionNo(), "no promotion: empty");
	}

	@Test
	@DisplayName("A ticket without a reduction or a session: discountPercent 0, no fenceNo")
	void defaults() {
		ErpTicketDTO ticket = ParafendriTickets.ticket();
		ticket.setTicketDiscountAmount(null);
		ticket.setDiscountPercentage(null);
		ticket.setCashierSessionId(" ");
		ParafendriSalesOrder order = mapper.salesOrder(ticket, "C-GREMDA", "PV-GREMDA", null);
		assertEquals(0, BigDecimal.ZERO.compareTo(order.getDiscountPercent()));
		assertEquals(0, BigDecimal.ZERO.compareTo(order.getInvoiceDiscountPercent()));
		assertNull(order.getFenceNo());
	}

	@Test
	@DisplayName("Step 3 part 4a: a ticket prepared for an invoice sends billToName and vatRegistrationNo; any other none")
	void invoiceFields() throws Exception {
		ErpTicketDTO invoiced = ParafendriTickets.ticket();
		invoiced.setPosInvoice(true);
		invoiced.setFiscalRegistration(" 1234567A/M/000 ");
		invoiced.setInvoiceCustomerName(" Société Test ");
		ParafendriSalesOrder order = mapper.salesOrder(invoiced, "C-GREMDA", "PV-GREMDA", null);
		assertEquals("1234567A/M/000", order.getVatRegistrationNo());
		assertEquals("Société Test", order.getBillToName());
		String body = new ObjectMapper().writeValueAsString(order);
		assertTrue(body.contains("\"vatRegistrationNo\":\"1234567A/M/000\""), body);
		assertTrue(body.contains("\"billToName\":\"Société Test\""), body);

		// Prepared without a name: the matricule alone
		invoiced.setInvoiceCustomerName(" ");
		String noName = new ObjectMapper().writeValueAsString(mapper.salesOrder(invoiced, "C-GREMDA", "PV-GREMDA", null));
		assertTrue(noName.contains("\"vatRegistrationNo\""));
		assertTrue(!noName.contains("billToName"), noName);

		// Not prepared (no invoice asked), even with a matricule left on the ticket: neither field
		for (Boolean posInvoice : new Boolean[] { null, false }) {
			ErpTicketDTO plain = ParafendriTickets.ticket();
			plain.setPosInvoice(posInvoice);
			plain.setFiscalRegistration("1234567A/M/000");
			plain.setInvoiceCustomerName("Société Test");
			String json = new ObjectMapper().writeValueAsString(mapper.salesOrder(plain, "C-GREMDA", "PV-GREMDA", null));
			assertTrue(!json.contains("vatRegistrationNo") && !json.contains("billToName"), json);
		}
	}

	@Test
	@DisplayName("reductionPercent: none / zero / no base: 0; 5 decimals; never above 100")
	void reductionPercent() {
		assertEquals(0, BigDecimal.ZERO.compareTo(ParafendriMapper.reductionPercent(null, new BigDecimal("72"))));
		assertEquals(0, BigDecimal.ZERO.compareTo(ParafendriMapper.reductionPercent(BigDecimal.ZERO, new BigDecimal("72"))));
		assertEquals(0, BigDecimal.ZERO.compareTo(ParafendriMapper.reductionPercent(new BigDecimal("-1"), new BigDecimal("72"))));
		assertEquals(0, BigDecimal.ZERO.compareTo(ParafendriMapper.reductionPercent(new BigDecimal("3"), BigDecimal.ZERO)));
		assertEquals(new BigDecimal("6.94444"), ParafendriMapper.reductionPercent(new BigDecimal("5"), new BigDecimal("72")));
		assertEquals(new BigDecimal("100"), ParafendriMapper.reductionPercent(new BigDecimal("80"), new BigDecimal("72")));
	}

	@Test
	@DisplayName("A return of a reduced ticket: the % from its refund and lines' TTC; invoiceDiscountAmount not sent")
	void returnOfAReducedTicket() throws Exception {
		ParafendriSalesReturnOrder order = mapper.salesReturnOrder(ParafendriReturns.ret(), "PV-GREMDA-RET-1", "C-GREMDA",
				"PV-GREMDA", null);
		assertEquals(new BigDecimal("73.3125"), order.getTicketAmount(), "the TTC refunded");
		assertEquals(new BigDecimal("4.16667"), order.getInvoiceDiscountPercent(), "1 - 73.3125 / 76.5");
		assertEquals(order.getInvoiceDiscountPercent(), order.getDiscountPercent());
		assertNull(order.getInvoiceDiscountAmount());
		assertTrue(!new ObjectMapper().writeValueAsString(order).contains("invoiceDiscountAmount"));

		// Not reduced: 0
		ErpReturnDTO plain = ParafendriReturns.ret();
		plain.setTotalReturnAmount(new BigDecimal("76.5"));
		plain.setDiscountPercentage(null);
		assertEquals(0, BigDecimal.ZERO.compareTo(mapper.salesReturnOrder(plain, "X", "C", "L", null)
				.getInvoiceDiscountPercent()));
	}

	@Test
	@DisplayName("The stamp without TAX_STAMP_ERP_ITEM_CODE (item TAX_STAMP): no line, the others renumbered, warned once")
	void stampWithoutItsErpCode() {
		ErpTicketDTO ticket = ParafendriTickets.ticket();
		// The stamp in the middle, as the local item (the General Setup empty): TicketExportService's fallback code
		ticket.getLines().add(1, ParafendriTickets.line(2, ParafendriMapper.LOCAL_TAX_STAMP, "1", "1.0", null, "1.0",
				null));
		ticket.getLines().remove(ticket.getLines().size() - 1);
		List<String> warnings = new ArrayList<>();
		ParafendriSalesOrder order = mapper.salesOrder(ticket, "C-GREMDA", "PV-GREMDA", warnings);
		assertEquals("10000 COS-COF-PAR-0001, 20000 COS-PAR-HOM-0007, 30000 COS-COF-PAR-0001", order.getSalesOrderLines()
				.stream().map(line -> line.getLineNo() + " " + line.getItemNo()).collect(Collectors.joining(", ")));
		assertEquals(Collections.singletonList(ParafendriMapper.NO_TAX_STAMP_ITEM), warnings);
		assertTrue(ParafendriMapper.NO_TAX_STAMP_ITEM.contains("TAX_STAMP_ERP_ITEM_CODE"));
		// Not blocked: the reduction's base still leaves the local stamp out, ticketAmount still the TTC with it
		assertEquals(new BigDecimal("4.16667"), order.getInvoiceDiscountPercent());
		assertEquals(new BigDecimal("70.0"), order.getTicketAmount());
	}

	/** 20 characters, the longest sent; one more is left out. */
	private static final String CODE_20 = "ABCDEFGHIJ1234567890";
	private static final String CODE_21 = CODE_20 + "X";

	@Test
	@DisplayName("3.13.1: the header's promotionNo and conventionNo, 20 characters at most, never on the lines for the"
			+ " convention; without one, or blank, the field is not in the body")
	void headerCodes() throws Exception {
		List<String> warnings = new ArrayList<>();
		ErpTicketDTO ticket = ParafendriTickets.ticket();
		ErpReturnDTO ret = ParafendriReturns.ret();
		for (String none : new String[] { null, " " }) {
			ticket.setPromotionCode(none);
			ticket.setConventionCode(none);
			ret.setPromotionCode(none);
			ret.setConventionCode(none);
			com.fasterxml.jackson.databind.JsonNode order = json(mapper.salesOrder(ticket, "C-GREMDA", "PV-GREMDA", warnings));
			com.fasterxml.jackson.databind.JsonNode back = json(mapper.salesReturnOrder(ret, "R-1", "C-GREMDA", "PV-GREMDA", warnings));
			assertTrue(!order.has("promotionNo") && !order.has("conventionNo"), order.toString());
			assertTrue(!back.has("promotionNo") && !back.has("conventionNo"), back.toString());
		}
		ticket.setPromotionCode(" " + CODE_20 + " ");
		ticket.setConventionCode("STEG");
		ret.setPromotionCode("PANIER10");
		ret.setConventionCode(CODE_20);
		com.fasterxml.jackson.databind.JsonNode order = json(mapper.salesOrder(ticket, "C-GREMDA", "PV-GREMDA", warnings));
		com.fasterxml.jackson.databind.JsonNode back = json(mapper.salesReturnOrder(ret, "R-1", "C-GREMDA", "PV-GREMDA", warnings));
		assertEquals(CODE_20, order.get("promotionNo").asText());
		assertEquals("STEG", order.get("conventionNo").asText());
		assertEquals("PANIER10", back.get("promotionNo").asText());
		assertEquals(CODE_20, back.get("conventionNo").asText());
		order.get("salesOrderLines").forEach(line -> assertTrue(!line.has("conventionNo"), line.toString()));
		back.get("salesReturnOrderLines").forEach(line -> assertTrue(!line.has("conventionNo"), line.toString()));
		assertEquals("", order.get("salesOrderLines").get(0).get("promotionNo").asText(), "the header's, not on the lines");
		assertEquals(Collections.emptyList(), warnings);
	}

	@Test
	@DisplayName("3.13.1: a code of 21 characters is left out, header and lines (\"\"), never cut, one warning per code"
			+ " naming it; everything else is sent as before")
	void codesTooLong() throws Exception {
		ErpTicketDTO ticket = ParafendriTickets.ticket();
		ErpReturnDTO ret = ParafendriReturns.ret();
		String expectedOrder = noPromotion(json(mapper.salesOrder(ticket, "C-GREMDA", "PV-GREMDA", null)), "salesOrderLines");
		String expectedReturn = noPromotion(json(mapper.salesReturnOrder(ret, "R-1", "C-GREMDA", "PV-GREMDA", null)),
				"salesReturnOrderLines");
		ticket.setPromotionCode(CODE_21);
		ticket.setConventionCode("C" + CODE_20);
		ticket.getLines().forEach(line -> line.setPromotionCode(CODE_21));
		ret.setPromotionCode(CODE_21);
		ret.setConventionCode("C" + CODE_20);
		ret.getLines().forEach(line -> line.setPromotionCode(CODE_21));

		List<String> expected = java.util.Arrays.asList(ParafendriMapper.codeTooLong("promotionNo", CODE_21),
				ParafendriMapper.codeTooLong("conventionNo", "C" + CODE_20));
		List<String> warnings = new ArrayList<>();
		assertEquals(expectedOrder, json(mapper.salesOrder(ticket, "C-GREMDA", "PV-GREMDA", warnings)).toString());
		assertEquals(expected, warnings, "once each, the lines' too");
		List<String> returnWarnings = new ArrayList<>();
		assertEquals(expectedReturn, json(mapper.salesReturnOrder(ret, "R-1", "C-GREMDA", "PV-GREMDA", returnWarnings)).toString());
		assertEquals(expected, returnWarnings);
		assertEquals("promotionNo not sent: the code " + CODE_21 + " has 21 characters, Business Central takes 20; the"
				+ " tickets and returns are sent without it", warnings.get(0));
		assertEquals(expectedOrder, json(mapper.salesOrder(ticket, "C-GREMDA", "PV-GREMDA", null)).toString(), "no list: no error");
	}

	private final ParafendriMapper b2c = new ParafendriMapper(java.util.Arrays.asList(" ARAMEX ", "GLOVO", ""));

	/** The tests' ticket paid so: a method's code, its N° titre, and again. */
	private static ErpTicketDTO paid(String... codesAndNumbers) {
		ErpTicketDTO ticket = ParafendriTickets.ticket();
		for (int i = 0; i < codesAndNumbers.length; i += 2) {
			com.digithink.zsretail.erp.api.dto.ErpTicketPaymentDTO payment = new com.digithink.zsretail.erp.api.dto.ErpTicketPaymentDTO();
			payment.setPaymentMethodExternalId(codesAndNumbers[i]);
			payment.setTitleNumber(codesAndNumbers[i + 1]);
			ticket.getPayments().add(payment);
		}
		return ticket;
	}

	/** The body with these payments must be the sample plus this number (null: not in the body) and creditSale true. */
	private void assertB2c(String number, List<String> expectedWarnings, String... codesAndNumbers) throws Exception {
		com.fasterxml.jackson.databind.node.ObjectNode expected = (com.fasterxml.jackson.databind.node.ObjectNode) new ObjectMapper()
				.readTree(sample("salesOrder-request.json"));
		if (number != null) {
			expected.put(ParafendriSalesOrder.PARTNER_ORDER_NO, number);
		}
		expected.put(ParafendriSalesOrder.CREDIT_SALE, true);
		List<String> warnings = new ArrayList<>();
		String body = new ObjectMapper().writeValueAsString(b2c.salesOrder(paid(codesAndNumbers), "C-GREMDA", "PV-GREMDA", warnings));
		JSONAssert.assertEquals(expected.toString(), body, true);
		assertEquals(expectedWarnings, warnings);
	}

	@Test
	@DisplayName("3.13.1: no B2C payment class, or no payment with one: exactly the body of before, no warning")
	void notB2c() throws Exception {
		List<String> warnings = new ArrayList<>();
		String before = sample("salesOrder-request.json");
		JSONAssert.assertEquals(before, new ObjectMapper().writeValueAsString(
				mapper.salesOrder(paid("ARAMEX", "AWB-1"), "C-GREMDA", "PV-GREMDA", warnings)), true);
		JSONAssert.assertEquals(before, new ObjectMapper().writeValueAsString(
				b2c.salesOrder(paid("ESP", null, "CHQ", "1234567", null, "X", " ", "Y"), "C-GREMDA", "PV-GREMDA", warnings)), true);
		assertEquals(Collections.emptyList(), warnings);
	}

	@Test
	@DisplayName("3.13.1: a B2C payment: creditSale true and its N° titre, trimmed; the code whatever its case; beside another payment")
	void b2cPayment() throws Exception {
		assertB2c("AWB-1", Collections.emptyList(), "ARAMEX", " AWB-1 ");
		assertB2c("G-7", Collections.emptyList(), "ESP", null, "CHQ", "1234567", "glovo", "G-7");
	}

	@Test
	@DisplayName("3.13.1: a N° titre of 35 characters is sent; of 36, or missing: left out with a warning, creditSale still true")
	void b2cNumberLeftOut() throws Exception {
		String number35 = "12345678901234567890123456789012345";
		assertB2c(number35, Collections.emptyList(), "ARAMEX", number35);
		assertB2c(null, Collections.singletonList(ParafendriSalesOrder.PARTNER_ORDER_NO + " not sent: the ARAMEX payment"
				+ " of ticket PV-GREMDA251031001 has a N° titre of 36 characters (" + number35 + "6), Business Central takes 35;"
				+ " the ticket is sent without it"), "ARAMEX", number35 + "6");
		for (String none : new String[] { null, " " }) {
			assertB2c(null, Collections.singletonList(ParafendriSalesOrder.PARTNER_ORDER_NO + " not sent: the ARAMEX"
					+ " payment of ticket PV-GREMDA251031001 has no N° titre; the ticket is sent without it"), "ARAMEX", none);
		}
		b2c.salesOrder(paid("ARAMEX", null, "GLOVO", null), "C-GREMDA", "PV-GREMDA", null); // no list: no error
	}

	@Test
	@DisplayName("3.13.1: two B2C payments: the first recorded gives the number, one warning naming the ticket")
	void twoB2cPayments() throws Exception {
		assertB2c("G-7", Collections.singletonList("ticket PV-GREMDA251031001 has 2 B2C payments: "
				+ ParafendriSalesOrder.PARTNER_ORDER_NO + " is the N° titre of the first recorded (GLOVO)"), "GLOVO", "G-7",
				"ARAMEX", "AWB-1");
	}

	@Test
	@DisplayName("3.13.1: the names of the two fields as Business Central publishes them, on the header")
	void b2cNames() {
		com.fasterxml.jackson.databind.JsonNode order = json(b2c.salesOrder(paid("ARAMEX", "AWB-1"), "C", "L", null));
		assertEquals("\"AWB-1\"", String.valueOf(order.get("partnerOrderNo")));
		assertEquals("true", String.valueOf(order.get("creditSale")));
	}

	private static com.fasterxml.jackson.databind.JsonNode json(Object body) {
		return new ObjectMapper().valueToTree(body);
	}

	/** The same body with promotionNo "" on every line. */
	private static String noPromotion(com.fasterxml.jackson.databind.JsonNode body, String lines) {
		body.get(lines).forEach(line -> ((com.fasterxml.jackson.databind.node.ObjectNode) line).put("promotionNo", ""));
		return body.toString();
	}
}
