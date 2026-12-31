package com.digithink.zsretail.connector.zen.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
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

import com.digithink.zsretail.connector.zen.client.ZenRestClient;
import com.digithink.zsretail.connector.zen.config.ZenConfig;
import com.digithink.zsretail.connector.zen.config.ZenProperties;
import com.digithink.zsretail.connector.zen.connector.ZenConnector;
import com.digithink.zsretail.connector.zen.mapper.ZenMapper;
import com.digithink.zsretail.erp.api.ErpNotSupportedException;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.dto.ErpClosingPaymentDTO;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpReturnLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpSessionDTO;

/**
 * 3.7.0, ZEN own stores (steps Z6 and Z7): a ZEN own store's returns and closings against a mock server (no live call):
 * the body of POST salesReturnOrders (variants cut from the item code, a line without one, the reduction,
 * pricesIncludingVAT false, no returnReasonCode), never twice (the lookup by ticketNo, a row of another location or in
 * Double, the filter refused, Double answered); the body of POST posClosings (several payment methods, a cash refund,
 * every payment's customer), never twice (the lookup by store and number, BC's "déjà reçue"), a refusal; the guard of
 * the store's writes; the franchise head office (no ZenStoreSales) as before.
 */
class ZenStoreReturnsClosingsTest {

	static final String ROOT = ZenStoreSalesTest.ROOT;
	static final String RETURN_TICKET_NO = "MAG01-RET-202612-000001";
	static final String RETURN_LOOKUP = "salesReturnOrders?$filter=ticketNo%20eq%20'" + RETURN_TICKET_NO + "'";
	static final String CLOSING_LOOKUP = "posClosings?$filter=locationCode%20eq%20'MAG01'%20and%20fenceNo%20eq%20'C0042'";
	static final String NONE = "{\"value\":[]}";

	private MockRestServiceServer server;
	private ZenStoreSales sales;

	@BeforeEach
	void setUp() {
		ZenProperties properties = new ZenProperties();
		properties.setBaseUrl("http://bc.test:7048/ZEN");
		properties.setCompany("ESP");
		properties.setCompanyId(ZenStoreSalesTest.COMPANY_ID);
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

	private void customer() {
		server.expect(requestTo(ROOT + ZenStoreSalesTest.LOCATION_ROW)).andRespond(withSuccess(
				"{\"value\":[{\"code\":\"MAG01\",\"customerNo\":\"C0001\"}]}", MediaType.APPLICATION_JSON));
	}

	private static ErpReturnLineDTO line(String code, String quantity, String unitPrice, String ttc, String discount,
			String promotion) {
		ErpReturnLineDTO line = new ErpReturnLineDTO();
		line.setItemExternalId(code);
		line.setQuantity(new BigDecimal(quantity));
		line.setUnitPrice(new BigDecimal(unitPrice));
		line.setLineTotalIncludingVat(new BigDecimal(ttc));
		line.setDiscountPercentage(discount == null ? null : new BigDecimal(discount));
		line.setPromotionCode(promotion);
		return line;
	}

	/**
	 * Two variants (one discounted, with a promotion) and a line without variant; the lines' TTC 151.000, refunded
	 * 135.900: the sale's ticket-wide reduction of 10 %.
	 */
	static ErpReturnDTO ret() {
		ErpReturnDTO ret = new ErpReturnDTO();
		ret.setReturnNumber("RET-202612-000001");
		ret.setReturnDate(LocalDateTime.of(2026, 12, 8, 17, 5));
		ret.setOriginalSalesNumber("T0001");
		ret.setCashierSessionId("C0042");
		ret.setTotalReturnAmount(new BigDecimal("135.900"));
		ret.getLines().add(line("43ZCTUD00~003", "1", "50.42017", "60.000", null, null));
		ret.getLines().add(line("14ZDU05~001", "2", "42.01681", "90.000", "10", "PROMO10"));
		ret.getLines().add(line("SAC", "1", "0.84034", "1.000", null, null));
		return ret;
	}

	/** Three payment methods (cash, a cheque with its title, a card) and one return refunded in cash. */
	static ErpSessionDTO session() {
		ErpSessionDTO session = new ErpSessionDTO();
		session.setSessionNumber("C0042");
		session.setLocationCode("MAG01");
		session.setPostingDate(LocalDate.of(2026, 12, 8));
		session.setTicketCount(3);
		session.setReturnCount(2);
		session.setClosingAmount(170.5);
		session.setReturnCashedCount(1);
		session.setReturnCashedAmount(20.0);
		session.setCashierName("Amira K.");
		session.setCashierClosingAmount(150.5);
		session.setResponsibleName(" ");
		ErpClosingPaymentDTO cash = payment("ESPECES", "90.0", "T0001");
		ErpClosingPaymentDTO cheque = payment("CHEQUES", "50.5", "T0002");
		cheque.setTitleNo("CHQ123456");
		cheque.setDueDate(LocalDate.of(2026, 12, 15));
		cheque.setDrawerName("Ben Salah Mohamed");
		ErpClosingPaymentDTO card = payment("CARTE", "30.0", "T0003");
		session.getPayments().addAll(Arrays.asList(cash, cheque, card));
		return session;
	}

	private static ErpClosingPaymentDTO payment(String paymentClass, String amount, String ticketNo) {
		ErpClosingPaymentDTO payment = new ErpClosingPaymentDTO();
		payment.setPaymentClass(paymentClass);
		payment.setAmount(new BigDecimal(amount));
		payment.setTicketNo(ticketNo);
		return payment;
	}

	// ─── Z6: returns ─

	@Test
	@DisplayName("A return: one POST salesReturnOrders, header and lines; variants cut from the code, a line without"
			+ " variant, the reduction as %, pricesIncludingVAT false, no returnReasonCode")
	void returnBody() {
		server.expect(requestTo(ROOT + RETURN_LOOKUP)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		customer();
		server.expect(requestTo(ROOT + "salesReturnOrders")).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.ticketNo").value(RETURN_TICKET_NO))
				.andExpect(jsonPath("$.originalTicketNo").value("T0001"))
				.andExpect(jsonPath("$.customerNo").value("C0001"))
				.andExpect(jsonPath("$.locationCode").value("MAG01"))
				.andExpect(jsonPath("$.orderDate").value("2026-12-08"))
				.andExpect(jsonPath("$.postingDate").value("2026-12-08"))
				.andExpect(jsonPath("$.fenceNo").value("C0042"))
				.andExpect(jsonPath("$.ticketAmount").value(135.9))
				.andExpect(jsonPath("$.invoiceDiscountPercent").value(10))
				.andExpect(jsonPath("$.discountPercent").value(10))
				.andExpect(jsonPath("$.invoiceDiscountAmount").doesNotExist())
				.andExpect(jsonPath("$.pricesIncludingVAT").value(false))
				.andExpect(jsonPath("$.orderStatus").doesNotExist())
				.andExpect(jsonPath("$.salesReturnOrderLines.length()").value(3))
				.andExpect(jsonPath("$.promotionNo").doesNotExist())
				.andExpect(jsonPath("$.conventionNo").doesNotExist())
				.andExpect(jsonPath("$.salesReturnOrderLines[0].lineNo").value(10000))
				.andExpect(jsonPath("$.salesReturnOrderLines[0].itemNo").value("43ZCTUD00"))
				.andExpect(jsonPath("$.salesReturnOrderLines[0].variantCode").value("003"))
				.andExpect(jsonPath("$.salesReturnOrderLines[0].quantity").value(1))
				.andExpect(jsonPath("$.salesReturnOrderLines[0].unitPrice").value(50.42017))
				.andExpect(jsonPath("$.salesReturnOrderLines[0].lineDiscountPercent").value(0))
				.andExpect(jsonPath("$.salesReturnOrderLines[0].promotionNo").value(""))
				.andExpect(jsonPath("$.salesReturnOrderLines[0].returnReasonCode").doesNotExist())
				.andExpect(jsonPath("$.salesReturnOrderLines[1].lineNo").value(20000))
				.andExpect(jsonPath("$.salesReturnOrderLines[1].itemNo").value("14ZDU05"))
				.andExpect(jsonPath("$.salesReturnOrderLines[1].variantCode").value("001"))
				.andExpect(jsonPath("$.salesReturnOrderLines[1].quantity").value(2))
				.andExpect(jsonPath("$.salesReturnOrderLines[1].lineDiscountPercent").value(10))
				.andExpect(jsonPath("$.salesReturnOrderLines[1].promotionNo").value("PROMO10"))
				.andExpect(jsonPath("$.salesReturnOrderLines[2].lineNo").value(30000))
				.andExpect(jsonPath("$.salesReturnOrderLines[2].itemNo").value("SAC"))
				.andExpect(jsonPath("$.salesReturnOrderLines[2].variantCode").doesNotExist())
				.andExpect(jsonPath("$.salesReturnOrderLines[2].returnReasonCode").doesNotExist())
				.andRespond(withSuccess("{\"id\":\"r1\",\"number\":\"PSRO-0001\",\"ticketNo\":\"" + RETURN_TICKET_NO
						+ "\",\"orderStatus\":\"Entered\",\"amountIncludingVAT\":135.9}", MediaType.APPLICATION_JSON));
		ErpOperationResult result = sales.pushReturn(ret());
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("PSRO-0001", result.getExternalReference());
		assertFalse(result.isAlreadyInErp());
		assertTrue(result.getWarnings().isEmpty(), String.valueOf(result.getWarnings()));
		assertTrue(result.getMessage().contains("posted as sales return order PSRO-0001"), result.getMessage());
	}

	@Test
	@DisplayName("3.13.1: the original ticket's promotion and convention in the header; a code over 20 characters is left"
			+ " out, the return posted, the result warned")
	void headerCodes() {
		ErpReturnDTO ret = ret();
		ret.setPromotionCode("PANIER10");
		ret.setConventionCode("CONVENTION-STEG-TUNIS-2026");
		server.expect(requestTo(ROOT + RETURN_LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		customer();
		server.expect(requestTo(ROOT + "salesReturnOrders")).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.promotionNo").value("PANIER10"))
				.andExpect(jsonPath("$.conventionNo").doesNotExist())
				.andExpect(jsonPath("$.salesReturnOrderLines[1].promotionNo").value("PROMO10"))
				.andRespond(withSuccess("{\"number\":\"PSRO-0004\",\"orderStatus\":\"Entered\"}",
						MediaType.APPLICATION_JSON));

		ErpOperationResult result = sales.pushReturn(ret);

		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals(Collections.singletonList("conventionNo not sent: the code CONVENTION-STEG-TUNIS-2026 has 26"
				+ " characters, Business Central takes 20; the tickets and returns are sent without it"),
				result.getWarnings());
	}

	@Test
	@DisplayName("A return never twice: found by ticketNo (not a row of another location, not Double first): its number,"
			+ " the amounts compared by core, nothing posted; the filter refused: posted, warned; Double answered: a"
			+ " success with a warning; the lookup failing: nothing posted; a ticketNo over 30: nothing sent")
	void returnDuplicates() {
		server.expect(requestTo(ROOT + RETURN_LOOKUP)).andRespond(withSuccess("{\"value\":["
				+ "{\"number\":\"PSRO-0009\",\"locationCode\":\"MAG02\",\"orderStatus\":\"Entered\"},"
				+ "{\"number\":\"PSRO-0002\",\"locationCode\":\"MAG01\",\"orderStatus\":\"Double\"},"
				+ "{\"number\":\"PSRO-0001\",\"locationCode\":\"MAG01\",\"orderStatus\":\"Posted\",\"amountIncludingVAT\":135.9}]}",
				MediaType.APPLICATION_JSON));
		ErpOperationResult known = sales.pushReturn(ret());
		server.verify();
		assertTrue(known.isSuccess(), known.getMessage());
		assertEquals("PSRO-0001", known.getExternalReference());
		assertTrue(known.isAlreadyInErp(), "core compares the amounts (ErpAmountConflict)");
		assertEquals(0, new BigDecimal("135.9").compareTo(known.getErpAmount()));
		assertTrue(known.getMessage().contains("not posted again"), known.getMessage());

		server.reset();
		server.expect(requestTo(ROOT + RETURN_LOOKUP)).andRespond(withStatus(HttpStatus.BAD_REQUEST)
				.contentType(MediaType.APPLICATION_JSON)
				.body("{\"error\":{\"message\":\"Field 'ticketNo' is not filterable\"}}"));
		customer();
		server.expect(requestTo(ROOT + "salesReturnOrders")).andExpect(method(HttpMethod.POST))
				.andRespond(withSuccess("{\"number\":\"PSRO-0003\",\"orderStatus\":\"Double\"}",
						MediaType.APPLICATION_JSON));
		ErpOperationResult doubled = sales.pushReturn(ret());
		server.verify();
		assertTrue(doubled.isSuccess(), doubled.getMessage());
		assertEquals("PSRO-0003", doubled.getExternalReference());
		assertEquals(Arrays.asList(ZenStoreSales.NO_RETURN_DOUBLE_GUARD,
				ZenStoreSales.doubleWarning(RETURN_TICKET_NO, "PSRO-0003")), doubled.getWarnings());

		server.reset();
		server.expect(requestTo(ROOT + RETURN_LOOKUP)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
		ErpOperationResult lookupFailed = sales.pushReturn(ret());
		server.verify();
		assertFalse(lookupFailed.isSuccess());

		server.reset();
		ErpReturnDTO tooLong = ret();
		tooLong.setReturnNumber("RET-202612-000001-ABCDEFGH");
		ErpOperationResult refused = sales.pushReturn(tooLong);
		server.verify();
		assertFalse(refused.isSuccess());
		assertTrue(refused.getMessage().contains("Business Central takes 30"), refused.getMessage());
	}

	@Test
	@DisplayName("A return posted without an answer in time: NO_ANSWER (the next run's lookup finds it); refused: its text")
	void returnFailures() {
		server.expect(requestTo(ROOT + RETURN_LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		customer();
		server.expect(requestTo(ROOT + "salesReturnOrders")).andExpect(method(HttpMethod.POST))
				.andRespond(withException(new SocketTimeoutException("Read timed out")));
		ErpOperationResult noAnswer = sales.pushReturn(ret());
		server.verify();
		assertFalse(noAnswer.isSuccess());
		assertEquals(ErpFailure.NO_ANSWER, noAnswer.getFailure());

		server.reset();
		server.expect(requestTo(ROOT + RETURN_LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "salesReturnOrders")).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"code\":\"BadRequest\",\"message\":\"Variant 999 does not exist\"}}"));
		ErpOperationResult refused = sales.pushReturn(ret());
		server.verify();
		assertFalse(refused.isSuccess());
		assertEquals(ErpFailure.REFUSED, refused.getFailure());
		assertTrue(refused.getMessage().contains("Variant 999 does not exist"), refused.getMessage());
	}

	// ─── Z7: closings ─

	@Test
	@DisplayName("A closing: one POST posClosings, its payments inside (three methods, each its payment class and the"
			+ " store's customer), the cash refund in cashedReturnCount / cashedReturnAmount, blanks left out")
	void closingBody() {
		server.expect(requestTo(ROOT + CLOSING_LOOKUP)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		customer();
		server.expect(requestTo(ROOT + "posClosings")).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.locationCode").value("MAG01"))
				.andExpect(jsonPath("$.fenceNo").value("C0042"))
				.andExpect(jsonPath("$.postingDate").value("2026-12-08"))
				.andExpect(jsonPath("$.closingAmount").value(170.5))
				.andExpect(jsonPath("$.ticketCount").value(3))
				.andExpect(jsonPath("$.returnCount").value(2))
				.andExpect(jsonPath("$.cashedReturnCount").value(1))
				.andExpect(jsonPath("$.cashedReturnAmount").value(20.0))
				.andExpect(jsonPath("$.cashierName").value("Amira K."))
				.andExpect(jsonPath("$.cashierClosingAmount").value(150.5))
				.andExpect(jsonPath("$.responsibleName").doesNotExist())
				.andExpect(jsonPath("$.responsibleClosingAmount").doesNotExist())
				.andExpect(jsonPath("$.payments.length()").value(3))
				.andExpect(jsonPath("$.payments[0].paymentClass").value("ESPECES"))
				.andExpect(jsonPath("$.payments[0].customerNo").value("C0001"))
				.andExpect(jsonPath("$.payments[0].amount").value(90.0))
				.andExpect(jsonPath("$.payments[0].ticketNo").value("T0001"))
				.andExpect(jsonPath("$.payments[0].titleNo").doesNotExist())
				.andExpect(jsonPath("$.payments[0].locationCode").doesNotExist())
				.andExpect(jsonPath("$.payments[0].fenceNo").doesNotExist())
				.andExpect(jsonPath("$.payments[1].paymentClass").value("CHEQUES"))
				.andExpect(jsonPath("$.payments[1].customerNo").value("C0001"))
				.andExpect(jsonPath("$.payments[1].amount").value(50.5))
				.andExpect(jsonPath("$.payments[1].titleNo").value("CHQ123456"))
				.andExpect(jsonPath("$.payments[1].dueDate").value("2026-12-15"))
				.andExpect(jsonPath("$.payments[1].drawerName").value("Ben Salah Mohamed"))
				.andExpect(jsonPath("$.payments[2].paymentClass").value("CARTE"))
				.andExpect(jsonPath("$.payments[2].amount").value(30.0))
				.andRespond(withSuccess("{\"id\":\"c1\",\"locationCode\":\"MAG01\",\"fenceNo\":\"C0042\","
						+ "\"receiptsAmount\":170.5,\"receiptCount\":3,\"netClosingAmount\":150.5,"
						+ "\"justification\":\"Totally\"}", MediaType.APPLICATION_JSON));
		ErpOperationResult result = sales.pushClosing(session());
		server.verify();
		assertTrue(result.isSuccess(), result.getMessage());
		assertEquals("C0042", result.getExternalReference(), "the session number, as ParaFendri's");
		assertFalse(result.isAlreadyInErp());
		assertTrue(result.getMessage().contains("posted with 3 payments"), result.getMessage());
		assertTrue(result.getMessage().contains("justification Totally"), result.getMessage());
	}

	@Test
	@DisplayName("A closing never twice: found by store and number: nothing posted, its receipts compared by core; sent"
			+ " again after a lost answer, BC's 400 \"déjà reçue\" is a success; the filter refused: posted, warned")
	void closingDuplicates() {
		server.expect(requestTo(ROOT + CLOSING_LOOKUP)).andRespond(withSuccess("{\"value\":[{\"id\":\"c1\","
				+ "\"locationCode\":\"MAG01\",\"fenceNo\":\"C0042\",\"receiptsAmount\":170.5,\"receiptCount\":3,"
				+ "\"justification\":\"Totally\"}]}", MediaType.APPLICATION_JSON));
		ErpOperationResult known = sales.pushClosing(session());
		server.verify();
		assertTrue(known.isSuccess(), known.getMessage());
		assertEquals("C0042", known.getExternalReference());
		assertTrue(known.isAlreadyInErp());
		assertEquals(0, new BigDecimal("170.5").compareTo(known.getErpAmount()));
		assertEquals(Integer.valueOf(3), known.getErpCount());

		server.reset();
		server.expect(requestTo(ROOT + CLOSING_LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		customer();
		server.expect(requestTo(ROOT + "posClosings")).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body(("{\"error\":{\"code\":\"Internal_ServerError\",\"message\":\"La clôture C0042 du"
								+ " magasin MAG01 a déjà été reçue.\"}}").getBytes(StandardCharsets.UTF_8)));
		ErpOperationResult again = sales.pushClosing(session());
		server.verify();
		assertTrue(again.isSuccess(), again.getMessage());
		assertEquals("C0042", again.getExternalReference());
		assertTrue(again.getMessage().contains("already received"), again.getMessage());

		server.reset();
		server.expect(requestTo(ROOT + CLOSING_LOOKUP)).andRespond(withStatus(HttpStatus.BAD_REQUEST)
				.contentType(MediaType.APPLICATION_JSON)
				.body("{\"error\":{\"message\":\"Field 'fenceNo' is not filterable\"}}"));
		server.expect(requestTo(ROOT + "posClosings")).andExpect(method(HttpMethod.POST))
				.andRespond(withSuccess("{\"id\":\"c2\",\"justification\":\"Partially\"}", MediaType.APPLICATION_JSON));
		ErpOperationResult unguarded = sales.pushClosing(session());
		server.verify();
		assertTrue(unguarded.isSuccess(), unguarded.getMessage());
		assertEquals(Collections.singletonList(ZenStoreSales.NO_CLOSING_DOUBLE_GUARD), unguarded.getWarnings());
	}

	@Test
	@DisplayName("A closing refused (an unknown payment class): a failure with BC's text, nothing kept; no answer in time:"
			+ " NO_ANSWER (the next run looks it up)")
	void closingFailures() {
		server.expect(requestTo(ROOT + CLOSING_LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		customer();
		server.expect(requestTo(ROOT + "posClosings")).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body(("{\"error\":{\"code\":\"BadRequest\",\"message\":\"Le mode de paiement CARTE"
								+ " n'existe pas.\"}}").getBytes(StandardCharsets.UTF_8)));
		ErpOperationResult refused = sales.pushClosing(session());
		server.verify();
		assertFalse(refused.isSuccess());
		assertEquals(ErpFailure.REFUSED, refused.getFailure());
		assertTrue(refused.getMessage().contains("Le mode de paiement CARTE n'existe pas."), refused.getMessage());

		server.reset();
		server.expect(requestTo(ROOT + CLOSING_LOOKUP)).andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "posClosings")).andExpect(method(HttpMethod.POST))
				.andRespond(withException(new SocketTimeoutException("Read timed out")));
		ErpOperationResult noAnswer = sales.pushClosing(session());
		server.verify();
		assertFalse(noAnswer.isSuccess());
		assertEquals(ErpFailure.NO_ANSWER, noAnswer.getFailure());
	}

	// ─── The guard and the connector ─

	@Test
	@DisplayName("The guard: a ZEN own store may POST salesReturnOrders and posClosings (no query), nothing else there;"
			+ " the franchise head office neither")
	void guard() {
		ZenConfig.GetOnly store = new ZenConfig.GetOnly("commandesVente", true);
		ZenConfig.GetOnly headOffice = new ZenConfig.GetOnly("commandesVente");
		for (String page : Arrays.asList("salesReturnOrders", "posClosings")) {
			assertTrue(store.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.POST, ROOT + page)), page);
			assertFalse(store.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.POST, ROOT + page + "?$top=1")),
					page + " with a query");
			assertFalse(headOffice.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.POST, ROOT + page)),
					"head office " + page);
		}
		assertFalse(store.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.PATCH,
				ROOT + "posClosings(" + ZenStoreSalesTest.ORDER_ID + ")")), "no PATCH of a closing");
		assertFalse(store.storeWriteAllowed(ZenStoreSalesTest.request(HttpMethod.POST, ROOT + "posClosings(x)/payments")),
				"no payment sent alone");
	}

	@Test
	@DisplayName("The connector: a ZEN own store's return and closing through ZenStoreSales; the franchise head office"
			+ " (none) answers not supported, as before, nothing sent")
	void connector() {
		ZenConnector headOffice = new ZenConnector((ZenInvoices) null, null, null, null);
		assertThrows(ErpNotSupportedException.class, () -> headOffice.pushReturn(ret()));
		assertThrows(ErpNotSupportedException.class, () -> headOffice.pushClosing(session()));
		server.verify();

		ZenConnector store = new ZenConnector((ZenInvoices) null, null, null, sales);
		server.expect(requestTo(ROOT + CLOSING_LOOKUP)).andRespond(withSuccess("{\"value\":[{\"id\":\"c1\","
				+ "\"receiptsAmount\":170.5,\"receiptCount\":3}]}", MediaType.APPLICATION_JSON));
		assertTrue(store.pushClosing(session()).isAlreadyInErp());
		server.verify();
	}
}
