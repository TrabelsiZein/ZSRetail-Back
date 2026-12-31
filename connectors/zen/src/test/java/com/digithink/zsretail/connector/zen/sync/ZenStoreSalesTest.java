package com.digithink.zsretail.connector.zen.sync;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.connector.zen.config.ZenConfig;
import com.digithink.zsretail.connector.zen.config.ZenProperties;
import com.digithink.zsretail.connector.zen.connector.ZenConnector;
import com.digithink.zsretail.connector.zen.client.ZenRestClient;
import com.digithink.zsretail.connector.zen.mapper.ZenMapper;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpInvoiceResult;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketLineDTO;

/**
 * 3.7.0, ZEN own stores (steps Z4 and Z5): a ZEN own store's tickets and invoices against a mock server (no live call):
 * the body of POST salesOrders (variants cut from the item code, a line without one, the reduction, pricesIncludingVAT
 * false, the invoice fields), never twice (the lookup by ticketNo), why a post failed, the invoice looked up in
 * salesInvoices first and after a POST without an answer, the invoice fields set by PATCH, a PDF that failed; the guard
 * of the store's writes, none of them on the franchise head office.
 */
class ZenStoreSalesTest {

	static final String COMPANY_ID = "89c8b192-3f2e-f111-9f24-7ced8db3f120";
	static final String ROOT = "http://bc.test:7048/ZEN/api/sat/zsretail/v1.0/companies(" + COMPANY_ID + ")/";
	static final String ORDER_ID = "0b4a9c2e-1d2f-4e3a-8b5c-6d7e8f901234";
	static final String LOCATION_ROW = "locations?$filter=code%20eq%20'MAG01'&$select=code,name,customerNo,lastModifiedDateTime";
	static final String PDF = Base64.getEncoder().encodeToString("%PDF-1.4 facture".getBytes(StandardCharsets.UTF_8));

	private MockRestServiceServer server;
	private ZenStoreSales sales;

	@BeforeEach
	void setUp() {
		ZenProperties properties = new ZenProperties();
		properties.setBaseUrl("http://bc.test:7048/ZEN");
		properties.setCompany("ESP");
		properties.setCompanyId(COMPANY_ID);
		properties.setUsername("user");
		properties.setPassword("secret");
		properties.setDefaultVat(19);
		RestTemplate template = ZenConfig.restTemplate(properties, true);
		server = MockRestServiceServer.bindTo(template).build();
		ErpStoreLocation location = new ErpStoreLocation() {
			@Override
			public String defaultLocationCode() {
				return "MAG01";
			}

			@Override
			public List<String> defaultResponsibilityCenters() {
				return Collections.emptyList();
			}
		};
		sales = new ZenStoreSales(new ZenRestClient(template, properties), location, new ZenMapper(19));
	}

	private static ErpTicketLineDTO line(String code, String quantity, String unitPrice, String discount, String ttc,
			String promotion) {
		ErpTicketLineDTO line = new ErpTicketLineDTO();
		line.setItemExternalId(code);
		line.setQuantity(new BigDecimal(quantity));
		line.setUnitPrice(new BigDecimal(unitPrice));
		line.setDiscountPercentage(discount == null ? null : new BigDecimal(discount));
		line.setTotalAmountIncludingVat(new BigDecimal(ttc));
		line.setPromotionCode(promotion);
		return line;
	}

	/** Two variants (one discounted, with a promotion), the stamp (no variant), a ticket-wide reduction of 10.000 TTC. */
	static ErpTicketDTO ticket() {
		ErpTicketDTO ticket = new ErpTicketDTO();
		ticket.setTicketNumber("T0001");
		ticket.setSaleDate(LocalDateTime.of(2026, 12, 8, 15, 30));
		ticket.setTotalAmount(new BigDecimal("191.000"));
		ticket.setCashierSessionId("C0042");
		ticket.setTicketDiscountAmount(new BigDecimal("10.000"));
		ErpTicketLineDTO stamp = line("TIMBRE", "1", "1.000", null, "1.000", null);
		stamp.setTaxStamp(true);
		ticket.setLines(new ArrayList<>(Arrays.asList(
				line("43ZCTUD00~003", "2", "50.42017", "10", "108.000", "PROMO01"),
				line("14ZDU05~ 001 ", "1", "75.63025", null, "92.000", null), stamp)));
		return ticket;
	}

	private void customer() {
		server.expect(requestTo(ROOT + LOCATION_ROW)).andRespond(withSuccess(
				"{\"value\":[{\"code\":\"MAG01\",\"customerNo\":\"C0001\"}]}", MediaType.APPLICATION_JSON));
	}

	private void noOrderOfTicket() {
		server.expect(requestTo(ROOT + "salesOrders?$filter=ticketNo%20eq%20'T0001'")).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess("{\"value\":[]}", MediaType.APPLICATION_JSON));
	}

	@Test
	@DisplayName("itemParts, the reverse of itemCode: cut at the first ~, no ~ no variant, a blank variant none")
	void itemParts() {
		assertArrayEquals(new String[] { "43ZCTUD00", "003" }, ZenMapper.itemParts(" 43ZCTUD00~003 "));
		assertArrayEquals(new String[] { "A", "B~C" }, ZenMapper.itemParts("A~B~C"), "the first ~ only");
		assertArrayEquals(new String[] { "TIMBRE", null }, ZenMapper.itemParts("TIMBRE"));
		assertArrayEquals(new String[] { "A", null }, ZenMapper.itemParts("A~ "));
		assertEquals("43ZCTUD00~003", ZenMapper.itemCode(ZenMapper.itemParts("43ZCTUD00~003")[0],
				ZenMapper.itemParts("43ZCTUD00~003")[1]));
	}

	@Test
	@DisplayName("A ticket: looked up by ticketNo, then one POST salesOrders, header and lines: variants cut from the code,"
			+ " the stamp without one, pricesIncludingVAT false, prices before VAT, the reduction as a %, no invoice fields")
	void ticketBody() {
		noOrderOfTicket();
		customer();
		server.expect(requestTo(ROOT + "salesOrders")).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.ticketNo").value("T0001"))
				.andExpect(jsonPath("$.customerNo").value("C0001"))
				.andExpect(jsonPath("$.locationCode").value("MAG01"))
				.andExpect(jsonPath("$.orderDate").value("2026-12-08"))
				.andExpect(jsonPath("$.postingDate").value("2026-12-08"))
				.andExpect(jsonPath("$.fenceNo").value("C0042"))
				.andExpect(jsonPath("$.pricesIncludingVAT").value(false))
				.andExpect(jsonPath("$.ticketAmount").value(191.0))
				.andExpect(jsonPath("$.invoiceDiscountPercent").value(5.0))
				.andExpect(jsonPath("$.discountPercent").value(5.0))
				.andExpect(jsonPath("$.invoiceDiscountAmount").doesNotExist())
				.andExpect(jsonPath("$.vatRegistrationNo").doesNotExist())
				.andExpect(jsonPath("$.billToName").doesNotExist())
				.andExpect(jsonPath("$.amountIncludingVAT").doesNotExist())
				.andExpect(jsonPath("$.salesOrderLines.length()").value(3))
				.andExpect(jsonPath("$.promotionNo").doesNotExist())
				.andExpect(jsonPath("$.conventionNo").doesNotExist())
				.andExpect(jsonPath("$.salesOrderLines[0].lineNo").value(10000))
				.andExpect(jsonPath("$.salesOrderLines[0].itemNo").value("43ZCTUD00"))
				.andExpect(jsonPath("$.salesOrderLines[0].variantCode").value("003"))
				.andExpect(jsonPath("$.salesOrderLines[0].quantity").value(2))
				.andExpect(jsonPath("$.salesOrderLines[0].unitPrice").value(50.42017))
				.andExpect(jsonPath("$.salesOrderLines[0].lineDiscountPercent").value(10))
				.andExpect(jsonPath("$.salesOrderLines[0].promotionNo").value("PROMO01"))
				.andExpect(jsonPath("$.salesOrderLines[1].itemNo").value("14ZDU05"))
				.andExpect(jsonPath("$.salesOrderLines[1].variantCode").value("001"))
				.andExpect(jsonPath("$.salesOrderLines[1].lineDiscountPercent").value(0))
				.andExpect(jsonPath("$.salesOrderLines[1].promotionNo").value(""))
				.andExpect(jsonPath("$.salesOrderLines[2].lineNo").value(30000))
				.andExpect(jsonPath("$.salesOrderLines[2].itemNo").value("TIMBRE"))
				.andExpect(jsonPath("$.salesOrderLines[2].variantCode").doesNotExist())
				.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(
						"{\"id\":\"" + ORDER_ID + "\",\"number\":\"SO-00001\",\"ticketNo\":\"T0001\","
								+ "\"orderStatus\":\"Entered\",\"amountIncludingVAT\":191}"));

		ErpOperationResult result = sales.pushTicket(ticket());

		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("SO-00001", result.getExternalReference());
		assertTrue(result.getMessage().contains("posted as sales order SO-00001"), result.getMessage());
		assertFalse(result.isAlreadyInErp());
	}

	@Test
	@DisplayName("3.13.1: the promotion of the whole ticket and its convention in the header; a code over 20 characters is"
			+ " left out, the ticket posted, the result warned")
	void headerCodes() {
		ErpTicketDTO ticket = ticket();
		ticket.setPromotionCode("PANIER10");
		ticket.setConventionCode("STEG");
		ticket.getLines().get(0).setPromotionCode("PROMO-DE-FIN-D-ANNEE-2026");
		noOrderOfTicket();
		customer();
		server.expect(requestTo(ROOT + "salesOrders")).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.promotionNo").value("PANIER10"))
				.andExpect(jsonPath("$.conventionNo").value("STEG"))
				.andExpect(jsonPath("$.salesOrderLines[0].promotionNo").value(""))
				.andExpect(jsonPath("$.salesOrderLines[0].conventionNo").doesNotExist())
				.andRespond(withSuccess("{\"number\":\"SO-00004\",\"orderStatus\":\"Entered\"}",
						MediaType.APPLICATION_JSON));

		ErpOperationResult result = sales.pushTicket(ticket);

		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("SO-00004", result.getExternalReference());
		assertEquals(Collections.singletonList("promotionNo not sent: the code PROMO-DE-FIN-D-ANNEE-2026 has 25 characters,"
				+ " Business Central takes 20; the tickets and returns are sent without it"), result.getWarnings());
	}

	@Test
	@DisplayName("A ticket prepared for an invoice carries its name and fiscal registration; the local stamp (no ERP item)"
			+ " is left out, warned")
	void invoiceFieldsInTheTicket() {
		ErpTicketDTO ticket = ticket();
		ticket.setPosInvoice(true);
		ticket.setFiscalRegistration(" 1234567A/M/000 ");
		ticket.setInvoiceCustomerName("Client comptoir");
		ticket.getLines().get(2).setItemExternalId(ZenMapper.LOCAL_TAX_STAMP);
		noOrderOfTicket();
		customer();
		server.expect(requestTo(ROOT + "salesOrders")).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.vatRegistrationNo").value("1234567A/M/000"))
				.andExpect(jsonPath("$.billToName").value("Client comptoir"))
				.andExpect(jsonPath("$.salesOrderLines.length()").value(2))
				.andRespond(withSuccess("{\"number\":\"SO-00002\",\"orderStatus\":\"Entered\"}",
						MediaType.APPLICATION_JSON));

		ErpOperationResult result = sales.pushTicket(ticket);

		server.verify();
		assertTrue(result.isSuccess());
		assertEquals(Collections.singletonList(ZenMapper.NO_TAX_STAMP_ITEM), result.getWarnings());
	}

	@Test
	@DisplayName("Never twice: a ticket already in Business Central answers its order and amount, nothing posted; the"
			+ " filter refused (400 not filterable): posted anyway, warned once")
	void duplicates() {
		server.expect(requestTo(ROOT + "salesOrders?$filter=ticketNo%20eq%20'T0001'")).andRespond(withSuccess(
				"{\"value\":[{\"number\":\"SO-00001\",\"ticketNo\":\"T0001\",\"orderStatus\":\"Posted\","
						+ "\"amountIncludingVAT\":190.5}]}", MediaType.APPLICATION_JSON));
		ErpOperationResult known = sales.pushTicket(ticket());
		server.verify();
		assertTrue(known.isSuccess());
		assertTrue(known.isAlreadyInErp(), "core compares the amounts (ErpAmountConflict)");
		assertEquals("SO-00001", known.getExternalReference());
		assertTrue(known.getMessage().contains("already in Business Central as sales order SO-00001"));

		server.reset();
		server.expect(requestTo(ROOT + "salesOrders?$filter=ticketNo%20eq%20'T0001'")).andRespond(
				withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"message\":\"Field 'ticketNo' is not filterable\"}}"));
		customer();
		server.expect(requestTo(ROOT + "salesOrders")).andExpect(method(HttpMethod.POST)).andRespond(
				withSuccess("{\"number\":\"SO-00003\",\"orderStatus\":\"Entered\"}", MediaType.APPLICATION_JSON));
		ErpOperationResult posted = sales.pushTicket(ticket());
		server.verify();
		assertTrue(posted.isSuccess());
		assertEquals(Collections.singletonList(ZenStoreSales.NO_DOUBLE_GUARD), posted.getWarnings());
	}

	@Test
	@DisplayName("Why a ticket failed: refused (400, BC's text), no answer after the POST (it may exist: looked up next"
			+ " run), not reached (nothing sent)")
	void ticketFailures() {
		noOrderOfTicket();
		customer();
		server.expect(requestTo(ROOT + "salesOrders")).andExpect(method(HttpMethod.POST)).andRespond(
				withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"code\":\"Internal_RecordNotFound\",\"message\":\"Item 43ZCTUD00 does not"
								+ " exist.\"}}"));
		ErpOperationResult refused = sales.pushTicket(ticket());
		server.verify();
		assertFalse(refused.isSuccess());
		assertEquals(ErpFailure.REFUSED, refused.getFailure());
		assertTrue(refused.getMessage().contains("Internal_RecordNotFound: Item 43ZCTUD00 does not exist."),
				refused.getMessage());

		server.reset();
		noOrderOfTicket();
		server.expect(requestTo(ROOT + "salesOrders")).andExpect(method(HttpMethod.POST))
				.andRespond(withException(new SocketTimeoutException("Read timed out")));
		ErpOperationResult noAnswer = sales.pushTicket(ticket());
		server.verify();
		assertEquals(ErpFailure.NO_ANSWER, noAnswer.getFailure());
		assertTrue(noAnswer.getMessage().contains("the next run looks it up"), noAnswer.getMessage());

		server.reset();
		server.expect(requestTo(ROOT + "salesOrders?$filter=ticketNo%20eq%20'T0001'"))
				.andRespond(withException(new ConnectException("Connection refused")));
		ErpOperationResult down = sales.pushTicket(ticket());
		server.verify();
		assertEquals(ErpFailure.NOT_REACHABLE, down.getFailure());
	}

	private void noInvoiceOfOrder() {
		server.expect(requestTo(ROOT + "salesInvoices?$filter=orderNo%20eq%20'SO-00001'"))
				.andExpect(method(HttpMethod.GET)).andRespond(withSuccess("{\"value\":[]}", MediaType.APPLICATION_JSON));
	}

	@Test
	@DisplayName("The invoice: not in salesInvoices, the order already carrying the fields, one POST shipAndInvoice"
			+ " { orderNo }, the PDF decoded")
	void invoice() {
		noInvoiceOfOrder();
		server.expect(requestTo(ROOT + "salesOrders?$filter=number%20eq%20'SO-00001'")).andRespond(withSuccess(
				"{\"value\":[{\"id\":\"" + ORDER_ID + "\",\"number\":\"SO-00001\",\"vatRegistrationNo\":\"1234567A/M/000\","
						+ "\"billToName\":\"CLIENT COMPTOIR\"}]}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "shipAndInvoice")).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.orderNo").value("SO-00001"))
				.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(
						"{\"orderNo\":\"SO-00001\",\"invoiceNo\":\"PSI-00001\",\"invoicePdfBase64\":\"" + PDF
								+ "\",\"pdfError\":\"\"}"));

		ErpInvoiceResult result = sales.requestInvoice("SO-00001", "1234567A/M/000", "Client comptoir");

		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("PSI-00001", result.getInvoiceNo());
		assertEquals("%PDF-1.4 facture", new String(result.getPdf(), StandardCharsets.UTF_8));
		assertEquals("zen: sales order SO-00001 shipped and invoiced as PSI-00001", result.getMessage());
	}

	@Test
	@DisplayName("The invoice fields: the order without them is changed first (PATCH salesOrders(id), If-Match its etag),"
			+ " read again, then invoiced; not kept: refused, no shipAndInvoice")
	void invoiceFieldsPatch() {
		noInvoiceOfOrder();
		server.expect(requestTo(ROOT + "salesOrders?$filter=number%20eq%20'SO-00001'")).andRespond(withSuccess(
				"{\"value\":[{\"@odata.etag\":\"W/\\\"JzQ0O0\\\"\",\"id\":\"" + ORDER_ID + "\",\"number\":\"SO-00001\","
						+ "\"vatRegistrationNo\":\"\",\"billToName\":\"\"}]}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "salesOrders(" + ORDER_ID + ")")).andExpect(method(HttpMethod.PATCH))
				.andExpect(header("If-Match", "W/\"JzQ0O0\""))
				.andExpect(jsonPath("$.vatRegistrationNo").value("1234567A/M/000"))
				.andExpect(jsonPath("$.billToName").value("Client comptoir"))
				.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "salesOrders?$filter=number%20eq%20'SO-00001'")).andRespond(withSuccess(
				"{\"value\":[{\"id\":\"" + ORDER_ID + "\",\"number\":\"SO-00001\",\"vatRegistrationNo\":\"1234567A/M/000\","
						+ "\"billToName\":\"Client comptoir\"}]}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "shipAndInvoice")).andExpect(method(HttpMethod.POST)).andRespond(withSuccess(
				"{\"orderNo\":\"SO-00001\",\"invoiceNo\":\"PSI-00002\",\"invoicePdfBase64\":\"" + PDF + "\"}",
				MediaType.APPLICATION_JSON));

		ErpInvoiceResult result = sales.requestInvoice("SO-00001", " 1234567A/M/000 ", "Client comptoir");

		server.verify();
		assertTrue(result.isSuccess());
		assertTrue(result.getMessage().contains("its invoice name and matricule set on the order first"),
				result.getMessage());

		server.reset();
		noInvoiceOfOrder();
		server.expect(requestTo(ROOT + "salesOrders?$filter=number%20eq%20'SO-00001'")).andRespond(withSuccess(
				"{\"value\":[{\"id\":\"" + ORDER_ID + "\",\"number\":\"SO-00001\"}]}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "salesOrders(" + ORDER_ID + ")")).andExpect(method(HttpMethod.PATCH))
				.andExpect(header("If-Match", "*")).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "salesOrders?$filter=number%20eq%20'SO-00001'")).andRespond(withSuccess(
				"{\"value\":[{\"id\":\"" + ORDER_ID + "\",\"number\":\"SO-00001\"}]}", MediaType.APPLICATION_JSON));
		ErpInvoiceResult refused = sales.requestInvoice("SO-00001", "1234567A/M/000", null);
		server.verify();
		assertFalse(refused.isSuccess());
		assertEquals(ErpFailure.REFUSED, refused.getFailure());
		assertTrue(refused.getMessage().contains("did not keep the invoice name and matricule"), refused.getMessage());
	}

	@Test
	@DisplayName("Already invoiced: found in salesInvoices by orderNo, answered with its PDF, nothing posted")
	void alreadyInvoiced() {
		server.expect(requestTo(ROOT + "salesInvoices?$filter=orderNo%20eq%20'SO-00001'")).andRespond(withSuccess(
				"{\"value\":[{\"number\":\"PSI-00001\",\"orderNo\":\"SO-00001\",\"ticketNo\":\"T0001\","
						+ "\"invoicePdfBase64\":\"" + PDF + "\"}]}", MediaType.APPLICATION_JSON));

		ErpInvoiceResult result = sales.requestInvoice("SO-00001", "1234567A/M/000", "Client comptoir");

		server.verify();
		assertTrue(result.isSuccess());
		assertEquals("PSI-00001", result.getInvoiceNo());
		assertEquals(16, result.getPdf().length);
		assertTrue(result.getMessage().contains("already invoiced in Business Central as PSI-00001"));
	}

	@Test
	@DisplayName("shipAndInvoice without an answer in time: looked up in salesInvoices at once; found, invoiced; not found,"
			+ " the failure NO_ANSWER (the next run looks it up before asking again)")
	void timeoutLookup() {
		noInvoiceOfOrder();
		server.expect(requestTo(ROOT + "shipAndInvoice")).andExpect(method(HttpMethod.POST))
				.andRespond(withException(new SocketTimeoutException("Read timed out")));
		server.expect(requestTo(ROOT + "salesInvoices?$filter=orderNo%20eq%20'SO-00001'")).andRespond(withSuccess(
				"{\"value\":[{\"number\":\"PSI-00009\",\"orderNo\":\"SO-00001\",\"invoicePdfBase64\":\"" + PDF + "\"}]}",
				MediaType.APPLICATION_JSON));
		ErpInvoiceResult found = sales.requestInvoice("SO-00001", null, null);
		server.verify();
		assertTrue(found.isSuccess(), found.getMessage());
		assertEquals("PSI-00009", found.getInvoiceNo());
		assertTrue(found.getMessage().contains("shipAndInvoice gave no answer in time"), found.getMessage());

		server.reset();
		noInvoiceOfOrder();
		server.expect(requestTo(ROOT + "shipAndInvoice")).andExpect(method(HttpMethod.POST))
				.andRespond(withException(new SocketTimeoutException("Read timed out")));
		noInvoiceOfOrder();
		ErpInvoiceResult notYet = sales.requestInvoice("SO-00001", null, null);
		server.verify();
		assertFalse(notYet.isSuccess());
		assertEquals(ErpFailure.NO_ANSWER, notYet.getFailure());

		server.reset();
		server.expect(requestTo(ROOT + "salesInvoices?$filter=orderNo%20eq%20'SO-00001'"))
				.andRespond(withException(new ConnectException("Connection refused")));
		ErpInvoiceResult down = sales.requestInvoice("SO-00001", null, null);
		server.verify();
		assertEquals(ErpFailure.NOT_REACHABLE, down.getFailure(), "BC down: nothing posted, sent later by the job");
	}

	@Test
	@DisplayName("pdfError: 201 with the invoice number and an empty PDF is an invoice done, its PDF missing, said")
	void pdfError() {
		noInvoiceOfOrder();
		server.expect(requestTo(ROOT + "shipAndInvoice")).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(
						"{\"orderNo\":\"SO-00001\",\"invoiceNo\":\"PSI-00003\",\"invoicePdfBase64\":\"\","
								+ "\"pdfError\":\"Report 1306 failed\"}"));

		ErpInvoiceResult result = sales.requestInvoice("SO-00001", null, null);

		server.verify();
		assertTrue(result.isSuccess());
		assertEquals("PSI-00003", result.getInvoiceNo());
		assertNull(result.getPdf());
		assertTrue(result.getMessage().endsWith("; invoice done but its PDF is missing: Business Central could not make it"
				+ " (Report 1306 failed)"), result.getMessage());
	}

	@Test
	@DisplayName("The guard: a ZEN own store may POST salesOrders and shipAndInvoice and PATCH salesOrders(guid), nothing"
			+ " else; the franchise head office none of them")
	void guard() {
		ZenConfig.GetOnly store = new ZenConfig.GetOnly("commandesVente", true);
		ZenConfig.GetOnly headOffice = new ZenConfig.GetOnly("commandesVente");
		assertTrue(store.storeWriteAllowed(request(HttpMethod.POST, ROOT + "salesOrders")));
		assertTrue(store.storeWriteAllowed(request(HttpMethod.POST, ROOT + "shipAndInvoice")));
		assertTrue(store.storeWriteAllowed(request(HttpMethod.PATCH, ROOT + "salesOrders(" + ORDER_ID + ")")));
		assertFalse(store.storeWriteAllowed(request(HttpMethod.PATCH, ROOT + "salesOrders(" + ORDER_ID + ")/salesOrderLines")));
		assertFalse(store.storeWriteAllowed(request(HttpMethod.POST, ROOT + "salesOrders?x=1")));
		assertFalse(store.storeWriteAllowed(request(HttpMethod.POST, ROOT + "stockPoints")), "a page no step writes");
		assertFalse(store.storeWriteAllowed(request(HttpMethod.DELETE, ROOT + "salesOrders(" + ORDER_ID + ")")));
		assertFalse(headOffice.storeWriteAllowed(request(HttpMethod.POST, ROOT + "salesOrders")));
		assertFalse(headOffice.storeWriteAllowed(request(HttpMethod.POST, ROOT + "shipAndInvoice")));
		assertFalse(headOffice.storeWriteAllowed(request(HttpMethod.PATCH, ROOT + "salesOrders(" + ORDER_ID + ")")));
	}

	static org.springframework.http.HttpRequest request(HttpMethod method, String uri) {
		return new org.springframework.http.HttpRequest() {
			@Override
			public HttpMethod getMethod() {
				return method;
			}

			@Override
			public String getMethodValue() {
				return method.name();
			}

			@Override
			public java.net.URI getURI() {
				return java.net.URI.create(uri.replace("'", "%27").replace(" ", "%20"));
			}

			@Override
			public org.springframework.http.HttpHeaders getHeaders() {
				return new org.springframework.http.HttpHeaders();
			}
		};
	}

	@Test
	@DisplayName("The connector: a ZEN own store's ticket and invoice through ZenStoreSales; the franchise head office"
			+ " (none) answers a failure and not supported for the invoice, nothing sent")
	void connector() {
		ZenConnector headOffice = new ZenConnector((ZenInvoices) null, null, null, null);
		assertFalse(headOffice.pushTicket(ticket()).isSuccess());
		assertThrows(com.digithink.zsretail.erp.api.ErpNotSupportedException.class,
				() -> headOffice.requestInvoice("SO-00001", null, null));
		server.verify();

		ZenConnector store = new ZenConnector((ZenInvoices) null, null, null, sales);
		server.expect(requestTo(ROOT + "salesInvoices?$filter=orderNo%20eq%20'SO-00001'")).andRespond(withSuccess(
				"{\"value\":[{\"number\":\"PSI-00001\",\"orderNo\":\"SO-00001\"}]}", MediaType.APPLICATION_JSON));
		ErpInvoiceResult result = store.requestInvoice("SO-00001", null, null);
		server.verify();
		assertEquals("PSI-00001", result.getInvoiceNo());
		assertTrue(result.getMessage().endsWith("; no PDF in the answer"), result.getMessage());
		assertThrows(IllegalStateException.class, () -> new ZenConfig.GetOnly("commandesVente").intercept(
				request(HttpMethod.POST, ROOT + "salesOrders"), new byte[0], (req, body) -> null));
	}
}
