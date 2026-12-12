package com.digithink.zsretail.store.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.digithink.zsretail.connector.parafendri.client.ParafendriRestClient;
import com.digithink.zsretail.connector.parafendri.config.ParafendriConfig;
import com.digithink.zsretail.connector.parafendri.config.ParafendriProperties;
import com.digithink.zsretail.connector.parafendri.connector.ParafendriConnector;
import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.core.erp.service.ErpCommunicationService;
import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.erp.api.ErpHttpCall;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.dto.ErpOperationResult;
import com.digithink.zsretail.store.erp.repository.PaymentHeaderRepository;
import com.digithink.zsretail.store.erp.repository.PaymentLineRepository;
import com.digithink.zsretail.support.Installations;

/**
 * 3.6.0 (ParaFendri, API v1.2 § 5): SessionExportService with a connector posting tickets whole sends a TERMINATED
 * session and its payments in ONE POST posClosings, end to end: the store's service, the real synchronization manager
 * and ParaFendri's connector on a mock server (no live POST). One line per payment with its ticket, cash = received
 * minus change; left out: return vouchers, methods not sent to the ERP, pending, cancelled and split-bill tickets, a line
 * of 0 or less (one WARNING row naming the ticket). closingAmount = the payments sent; the cash refunds
 * (SIMPLE_RETURN) as cashedReturn*. Success: erpNo, TOTALLY_SYNCHED, the payments synchronized; failure: nothing.
 */
class SessionExportWholeSessionTest {

	static final String COMPANY = "http://bc.test:7048/BC280/api/sat/zsretail/v1.0/companies("
			+ "6b29fc40-ca47-1067-b31d-00dd010662da)/";
	static final String CLOSINGS = COMPANY + "posClosings";
	static final String LOOKUP = CLOSINGS
			+ "?$filter=locationCode%20eq%20'PV-GREMDA'%20and%20fenceNo%20eq%20'SES-0051'";
	static final String CUSTOMER = COMPANY + "stockPoints?$filter=locationCode%20eq%20'PV-GREMDA'&$top=1";
	static final String CUSTOMER_ROW = "{\"value\":[{\"locationCode\":\"PV-GREMDA\",\"itemNo\":\"X\","
			+ "\"customerNo\":\"C-GREMDA\"}]}";
	static final String NONE = "{\"value\":[]}";

	private MockRestServiceServer server;
	private ErpCommunicationService communications;
	private CashierSessionRepository sessions;
	private SalesHeaderRepository sales;
	private ReturnHeaderRepository returns;
	private PaymentRepository payments;
	private GeneralSetupService setup;
	private SessionExportService service;
	private CashierSession session;
	private final List<SalesHeader> tickets = new ArrayList<>();
	private final List<ReturnHeader> sessionReturns = new ArrayList<>();

	private final PaymentMethod cash = paymentMethod("CLT-ESP", PaymentMethodType.CLIENT_ESPECES, true);
	private final PaymentMethod cheque = paymentMethod("CLT-CHQ", PaymentMethodType.CLIENT_CHEQUE, true);
	private final PaymentMethod voucher = paymentMethod("BON", PaymentMethodType.RETURN_VOUCHER, false);
	private final PaymentMethod cardOff = paymentMethod("CB", PaymentMethodType.CLIENT_TPE, false);

	@BeforeEach
	void setUp() {
		ParafendriProperties properties = new ParafendriProperties();
		properties.setBaseUrl("http://bc.test:7048/BC280");
		properties.setCompanyId("6b29fc40-ca47-1067-b31d-00dd010662da");
		properties.setUsername("user");
		properties.setPassword("secret");
		RestTemplate template = ParafendriConfig.restTemplate(properties);
		server = MockRestServiceServer.bindTo(template).build();
		ErpStoreLocation location = new ErpStoreLocation() {
			@Override
			public String defaultLocationCode() {
				return "PV-GREMDA";
			}

			@Override
			public List<String> defaultResponsibilityCenters() {
				return Collections.emptyList();
			}
		};
		communications = mock(ErpCommunicationService.class);
		ErpSynchronizationManager manager = new ErpSynchronizationManager(
				new ParafendriConnector(new ParafendriRestClient(template, properties), location), communications);

		sessions = mock(CashierSessionRepository.class);
		sales = mock(SalesHeaderRepository.class);
		returns = mock(ReturnHeaderRepository.class);
		payments = mock(PaymentRepository.class);
		setup = mock(GeneralSetupService.class);
		when(setup.findValueByCode("DEFAULT_LOCATION")).thenReturn("PV-GREMDA");
		service = new SessionExportService(manager, sessions, setup, sales, returns, payments,
				mock(PaymentHeaderRepository.class), mock(PaymentLineRepository.class), parafendri(), communications);

		session = new CashierSession();
		session.setSessionNumber("SES-0051");
		session.setStatus(SessionStatus.TERMINATED);
		session.setClosedAt(LocalDateTime.of(2026, 11, 30, 18, 0));
		session.setCashier(user("Caissier 1"));
		session.setPosUserClosureCash(120.5);
		session.setVerifiedBy(user("Responsable 1"));
		session.setResponsibleClosureCash(120.5);
		session.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		when(sales.findByCashierSession(session)).thenReturn(tickets);
		when(returns.findByCashierSession(session)).thenReturn(sessionReturns);
	}

	private static MockEnvironment parafendri() {
		MockEnvironment env = Installations.type("store");
		env.setProperty("erp.connector", "parafendri");
		return env;
	}

	private static UserAccount user(String name) {
		UserAccount user = new UserAccount();
		user.setUsername(name.toLowerCase().replace(' ', '.'));
		user.setFullName(name);
		return user;
	}

	private static PaymentMethod paymentMethod(String code, PaymentMethodType type, boolean sendToErp) {
		PaymentMethod method = new PaymentMethod();
		method.setCode(code);
		method.setType(type);
		method.setSendToErp(sendToErp);
		return method;
	}

	private SalesHeader ticket(String number, TransactionStatus status, double change, Payment... paid) {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber(number);
		ticket.setStatus(status);
		ticket.setChangeAmount(change);
		ticket.setCashierSession(session);
		for (Payment payment : paid) {
			payment.setSalesHeader(ticket);
		}
		when(payments.findBySalesHeader(ticket)).thenReturn(Arrays.asList(paid));
		tickets.add(ticket);
		return ticket;
	}

	private static Payment paid(PaymentMethod method, double amount) {
		Payment payment = new Payment();
		payment.setPaymentMethod(method);
		payment.setTotalAmount(amount);
		payment.setSynched(false);
		return payment;
	}

	private void cashRefund(double amount) {
		ReturnHeader ret = new ReturnHeader();
		ret.setReturnType(ReturnType.SIMPLE_RETURN);
		ret.setTotalReturnAmount(amount);
		sessionReturns.add(ret);
	}

	private void voucherReturn(double amount) {
		ReturnHeader ret = new ReturnHeader();
		ret.setReturnType(ReturnType.RETURN_VOUCHER);
		ret.setTotalReturnAmount(amount);
		sessionReturns.add(ret);
	}

	private static String sample(String name) throws IOException {
		try (InputStream in = SessionExportWholeSessionTest.class.getResourceAsStream("/parafendri/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	/** 3.6.0: the calls the closing logged (one row each) and its outcome: "METHOD url status" of the last call. */
	@SuppressWarnings("unchecked")
	private String lastCall(ErpCommunicationStatus outcome) {
		ArgumentCaptor<List<ErpHttpCall>> calls = ArgumentCaptor.forClass(List.class);
		verify(communications).logCalls(eq(ErpSyncOperation.EXPORT_SESSION), calls.capture(), eq(outcome), anyString());
		ErpHttpCall last = calls.getValue().get(calls.getValue().size() - 1);
		return last.getMethod() + " " + last.getUrl() + " " + last.getStatus();
	}

	private void expectNewClosing() {
		server.expect(requestTo(LOOKUP)).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(NONE, MediaType.APPLICATION_JSON));
		server.expect(requestTo(CUSTOMER)).andRespond(withSuccess(CUSTOMER_ROW, MediaType.APPLICATION_JSON));
	}

	/** Cash 100 with 10 of change (90 sent), a cheque of 50.5 with its title, due date and drawer, a cash refund of 20. */
	private List<Payment> cashAndCheque() {
		Payment cash100 = paid(cash, 100.0);
		Payment cheque505 = paid(cheque, 50.5);
		cheque505.setTitleNumber("CHQ123456");
		cheque505.setDueDate(LocalDate.of(2026, 12, 15));
		cheque505.setDrawerName("Nom du tireur");
		ticket("PV-GREMDA251130001", TransactionStatus.COMPLETED, 10.0, cash100);
		ticket("PV-GREMDA251130002", TransactionStatus.COMPLETED, 0.0, cheque505);
		cashRefund(20.0);
		return Arrays.asList(cash100, cheque505);
	}

	@Test
	@DisplayName("Cash (with change) + cheque + a cash refund: ONE POST, the sample body; erpNo, TOTALLY_SYNCHED, payments synced")
	void cashAndChequeWithRefund() throws IOException {
		List<Payment> sent = cashAndCheque();
		expectNewClosing();
		server.expect(requestTo(CLOSINGS)).andExpect(method(HttpMethod.POST))
				.andExpect(content().json(sample("posClosing-request.json"), true))
				.andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
						.body(sample("posClosing-answer.json")));
		service.exportSession(session);
		server.verify();

		assertEquals("SES-0051", session.getErpNo());
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, session.getSynchronizationStatus());
		assertTrue(sent.stream().allMatch(Payment::getSynched), "every payment sent, synchronized");
		verify(sessions).save(session);
		// 3.6.0: one row per HTTP call (the two lookups, the POST), the last one with the outcome
		assertEquals("POST " + CLOSINGS + " 201", lastCall(ErpCommunicationStatus.SUCCESS));
	}

	@Test
	@DisplayName("The same closing sent twice: with its erpNo nothing is called; found by the lookup, nothing posted")
	void sentTwice() throws IOException {
		cashAndCheque();
		expectNewClosing();
		server.expect(requestTo(CLOSINGS)).andExpect(method(HttpMethod.POST))
				.andRespond(withSuccess(sample("posClosing-answer.json"), MediaType.APPLICATION_JSON));
		service.exportSession(session);
		server.verify();

		// Picked up again with its erpNo: no call at all
		server.reset();
		session.setSynchronizationStatus(SynchronizationStatus.PARTIALLY_SYNCHED);
		service.exportSession(session);
		server.verify();
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, session.getSynchronizationStatus());

		// Its answer lost (no erpNo here): the lookup finds it, nothing posted
		server.reset();
		session.setErpNo(null);
		session.setSynchronizationStatus(SynchronizationStatus.NOT_SYNCHED);
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess("{\"value\":[" + sample("posClosing-answer.json")
				+ "]}", MediaType.APPLICATION_JSON));
		service.exportSession(session);
		server.verify();
		assertEquals("SES-0051", session.getErpNo());
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, session.getSynchronizationStatus());
		assertNull(session.getErpConflictAmount(), "3.6.0: BC's receipts and count are ours (140.5 in 2): no conflict");
	}

	@Test
	@DisplayName("3.6.0: found with other receipts and count (another store's closing): not posted, TOTALLY_SYNCHED, BC's"
			+ " receipts kept in erp_conflict_amount, the log row a WARNING with both amounts and both counts")
	void foundNotOurs() throws IOException {
		cashAndCheque();
		String theirs = sample("posClosing-answer.json").replace("\"receiptsAmount\": 140.5", "\"receiptsAmount\": 1048.5")
				.replace("\"receiptCount\": 2", "\"receiptCount\": 11");
		server.expect(requestTo(LOOKUP)).andRespond(withSuccess("{\"value\":[" + theirs + "]}", MediaType.APPLICATION_JSON));
		service.exportSession(session);
		server.verify(); // the lookup only: nothing posted, never twice

		assertEquals("SES-0051", session.getErpNo());
		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, session.getSynchronizationStatus(), "never picked again");
		assertEquals(Double.valueOf(1048.5), session.getErpConflictAmount());
		verify(communications).logCalls(eq(ErpSyncOperation.EXPORT_SESSION), any(), eq(ErpCommunicationStatus.WARNING),
				org.mockito.ArgumentMatchers.contains("already in the ERP with a different amount: ERP 1048.500, ours"
						+ " 140.500, ERP 11 payment lines, ours 2"));
		verify(communications, never()).logCalls(any(), any(), eq(ErpCommunicationStatus.SUCCESS), any());
		// our receipts for the screens (SessionDashboardDTO.erpOurAmount): the figure the rule compared
		assertEquals(0, new java.math.BigDecimal("140.5").compareTo(service.closingPaymentsSum(session)),
				String.valueOf(service.closingPaymentsSum(session)));
	}

	@Test
	@DisplayName("An unknown payment class: BC refuses the call, nothing marked (no erpNo, NOT_SYNCHED, payments not synced)")
	void unknownPaymentClassRefused() {
		List<Payment> sent = cashAndCheque();
		expectNewClosing();
		server.expect(requestTo(CLOSINGS)).andExpect(method(HttpMethod.POST))
				.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body(("{\"error\":{\"code\":\"Internal_ServerError\",\"message\":\"La classe de paiement"
								+ " CLT-CHQ n'est pas activée (clôture SES-0051).\"}}").getBytes(StandardCharsets.UTF_8)));
		RuntimeException failed = assertThrows(RuntimeException.class, () -> service.exportSession(session));
		server.verify();
		assertTrue(failed.getMessage().contains("La classe de paiement CLT-CHQ n'est pas activée"), failed.getMessage());
		assertNull(session.getErpNo());
		assertEquals(SynchronizationStatus.NOT_SYNCHED, session.getSynchronizationStatus());
		assertFalse(sent.stream().anyMatch(Payment::getSynched), "nothing marked");
		verify(sessions, never()).save(any());
		verify(payments, never()).save(any());
		assertEquals("POST " + CLOSINGS + " 400", lastCall(ErpCommunicationStatus.ERROR));
	}

	@Test
	@DisplayName("Left out: a line of 0 or less after the change (one WARNING naming the ticket), vouchers, methods off,"
			+ " pending, cancelled and split tickets; closingAmount = the payments sent")
	void leftOut() throws IOException {
		Payment cash100 = paid(cash, 100.0);
		ticket("PV-GREMDA251130001", TransactionStatus.COMPLETED, 10.0, cash100);
		// 5 cash + a 30 voucher on a 25 ticket: change 10, the cash line -5
		Payment cash5 = paid(cash, 5.0);
		ticket("PV-GREMDA251130003", TransactionStatus.COMPLETED, 10.0, cash5, paid(voucher, 30.0));
		// 20 cash exactly given back: 0
		ticket("PV-GREMDA251130004", TransactionStatus.COMPLETED, 20.0, paid(cash, 20.0), paid(cheque, 10.0));
		ticket("PV-GREMDA251130005", TransactionStatus.COMPLETED, 0.0, paid(cardOff, 40.0));
		ticket("PV-GREMDA251130006", TransactionStatus.PENDING, 0.0, paid(cash, 11.0));
		ticket("PV-GREMDA251130007", TransactionStatus.CANCELLED, 0.0, paid(cash, 12.0));
		SalesHeader split = ticket("PV-GREMDA251130008", TransactionStatus.COMPLETED, 0.0, paid(cash, 13.0));
		split.setNotes("Split from PV-GREMDA251130001");
		voucherReturn(15.0);

		expectNewClosing();
		server.expect(requestTo(CLOSINGS)).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.closingAmount").value(100.0))
				.andExpect(jsonPath("$.ticketCount").value(5))
				.andExpect(jsonPath("$.returnCount").value(1))
				.andExpect(jsonPath("$.cashedReturnCount").value(0))
				.andExpect(jsonPath("$.cashedReturnAmount").value(0.0))
				.andExpect(jsonPath("$.payments.length()").value(2))
				.andExpect(jsonPath("$.payments[0].paymentClass").value("CLT-ESP"))
				.andExpect(jsonPath("$.payments[0].amount").value(90.0))
				.andExpect(jsonPath("$.payments[0].ticketNo").value("PV-GREMDA251130001"))
				.andExpect(jsonPath("$.payments[1].paymentClass").value("CLT-CHQ"))
				.andExpect(jsonPath("$.payments[1].amount").value(10.0))
				.andExpect(jsonPath("$.payments[1].ticketNo").value("PV-GREMDA251130004"))
				.andRespond(withSuccess(sample("posClosing-answer.json"), MediaType.APPLICATION_JSON));
		when(sessions.findByStatusInAndSynchronizationStatusNot(any(), any())).thenReturn(Arrays.asList(session));
		service.exportSessions();
		server.verify();

		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, session.getSynchronizationStatus());
		assertTrue(cash100.getSynched());
		assertFalse(cash5.getSynched(), "left out: not marked");
		verify(communications).logOperation(eq(ErpSyncOperation.EXPORT_SESSION), any(), any(),
				eq(ErpCommunicationStatus.WARNING), any(), eq("closing SES-0051: the CLT-ESP payment of ticket"
						+ " PV-GREMDA251130003 is left out, its amount after the change is -5.000 (the ERP takes only"
						+ " amounts above 0)"), any(), any());
		verify(communications).logOperation(eq(ErpSyncOperation.EXPORT_SESSION), any(), any(),
				eq(ErpCommunicationStatus.WARNING), any(), eq("closing SES-0051: the CLT-ESP payment of ticket"
						+ " PV-GREMDA251130004 is left out, its amount after the change is 0.000 (the ERP takes only"
						+ " amounts above 0)"), any(), any());
		verify(communications, times(2)).logOperation(any(), any(), any(), eq(ErpCommunicationStatus.WARNING), any(),
				any(), any(), any());
	}

	@Test
	@DisplayName("3.7.0, exchange: its return is a voucher return (not a cash refund), its ticket's payment with the"
			+ " exchange's voucher is left out, the difference paid goes as any payment; closingAmount = the payments sent")
	void exchange() throws IOException {
		voucherReturn(100.0); // the goods given back: the credit
		sessionReturns.get(0).setExchangeSalesHeaderId(1L);
		Payment credit = paid(voucher, 100.0);
		credit.setExchangeCredit(true);
		Payment cash30 = paid(cash, 30.0);
		SalesHeader sale = ticket("PV-GREMDA251130001", TransactionStatus.COMPLETED, 0.0, credit, cash30);
		sale.setExchangeReturnId(2L);

		expectNewClosing();
		server.expect(requestTo(CLOSINGS)).andExpect(method(HttpMethod.POST))
				.andExpect(jsonPath("$.closingAmount").value(30.0))
				.andExpect(jsonPath("$.ticketCount").value(1))
				.andExpect(jsonPath("$.returnCount").value(1))
				.andExpect(jsonPath("$.cashedReturnCount").value(0))
				.andExpect(jsonPath("$.cashedReturnAmount").value(0.0))
				.andExpect(jsonPath("$.payments.length()").value(1))
				.andExpect(jsonPath("$.payments[0].paymentClass").value("CLT-ESP"))
				.andExpect(jsonPath("$.payments[0].amount").value(30.0))
				.andExpect(jsonPath("$.payments[0].ticketNo").value("PV-GREMDA251130001"))
				.andRespond(withSuccess(sample("posClosing-answer.json"), MediaType.APPLICATION_JSON));
		when(sessions.findByStatusInAndSynchronizationStatusNot(any(), any())).thenReturn(Arrays.asList(session));
		service.exportSessions();
		server.verify();

		assertEquals(SynchronizationStatus.TOTALLY_SYNCHED, session.getSynchronizationStatus());
		assertTrue(cash30.getSynched());
		verify(communications, never()).logOperation(any(), any(), any(), eq(ErpCommunicationStatus.WARNING), any(),
				any(), any(), any());
	}

	@Test
	@DisplayName("Cash refunds: cashedReturnCount / Amount = the SIMPLE_RETURN returns only (one rule: closingAmounts)")
	void cashRefunds() {
		cashRefund(20.0);
		cashRefund(7.5);
		voucherReturn(15.0);
		com.digithink.zsretail.erp.api.dto.ErpSessionDTO dto = new com.digithink.zsretail.erp.api.dto.ErpSessionDTO();
		com.digithink.zsretail.erp.api.dto.ErpClosingPaymentDTO line = new com.digithink.zsretail.erp.api.dto.ErpClosingPaymentDTO();
		line.setAmount(new java.math.BigDecimal("90.0"));
		dto.getPayments().add(line);
		SessionExportService.closingAmounts(dto, sessionReturns);
		assertEquals(90.0, dto.getClosingAmount(), 0.0);
		assertEquals(Integer.valueOf(2), dto.getReturnCashedCount());
		assertEquals(27.5, dto.getReturnCashedAmount(), 0.0);
	}

	@Test
	@DisplayName("EMTOP: today's path (pushSession, then the payment headers), never pushClosing")
	void emtopUnchanged() {
		ErpSynchronizationManager manager = mock(ErpSynchronizationManager.class);
		when(manager.pushSession(any())).thenReturn(ErpOperationResult.failure("stop after the session"));
		MockEnvironment emtop = Installations.type("store");
		emtop.setProperty("erp.connector", "emtop");
		SessionExportService nav = new SessionExportService(manager, sessions, setup, sales, returns, payments,
				mock(PaymentHeaderRepository.class), mock(PaymentLineRepository.class), emtop, communications);
		assertThrows(RuntimeException.class, () -> nav.exportSession(session));
		verify(manager).pushSession(any());
		verify(manager, never()).pushClosing(any());
	}
}
