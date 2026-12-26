package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.HoSession;
import com.digithink.zsretail.headoffice.model.HoSessionCount;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.HoTicketPayment;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoSessionRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.12.0: the credit of an exchange is not money to count, on the head office's sessions too (docs/modules/cash-sessions.md,
 * "The credit of an exchange"), on H2 with the real queries. The copies carry no mark of the credit: it is the first
 * payment of an exchange's new ticket, so the copies already received are read right. Every session opens with 200.000.
 */
class ExchangeCreditSessionsTest {

	private static final String VOUCHER = "RETURN_VOUCHER";

	private static AnnotationConfigApplicationContext context;
	private static TransactionTemplate transaction;
	private static ConsolidatedSalesService service;
	private static Store gremda;
	private static Store other;
	private static int next = 1;

	@BeforeAll
	static void database() {
		context = JpaContext.start("exchange-credit-sessions", "headoffice", Collections.emptyMap());
		transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
		service = new ConsolidatedSalesService(context.getBean(HoTicketRepository.class),
				context.getBean(HoSessionRepository.class), context.getBean(HoReturnRepository.class),
				context.getBean(StoreRepository.class), context.getBean(PaymentMethodRepository.class));
		PaymentMethod cash = new PaymentMethod();
		cash.setCode("CLIENT_ESPECES");
		cash.setName("Espèces");
		cash.setType(PaymentMethodType.CLIENT_ESPECES);
		context.getBean(PaymentMethodRepository.class).save(cash);
		gremda = store("GREMDA");
		other = store("OTHER");
	}

	@AfterAll
	static void close() {
		context.close();
	}

	private static Store store(String code) {
		Store store = new Store();
		store.setCode(code);
		store.setName(code);
		store.setApiKeyHash(code);
		return context.getBean(StoreRepository.class).save(store);
	}

	/** A session finally closed: the cash expected and counted, the vouchers counted (null: no row). */
	private static Long session(Store store, String number, double cash, Double vouchers) {
		HoSession session = new HoSession();
		session.setStore(store);
		session.setSessionNumber(number);
		session.setOpenedAt(LocalDateTime.now());
		session.setStatus("TERMINATED");
		session.setOpeningCash(200.0);
		session.setRealCash(cash);
		double total = cash + (vouchers == null ? 0.0 : vouchers);
		session.setPosUserClosureCash(total);
		session.setResponsibleClosureCash(total);
		for (String counter : new String[] { "POS_USER", "RESPONSIBLE" }) {
			count(session, counter, null, cash);
			if (vouchers != null) {
				count(session, counter, VOUCHER, vouchers);
			}
		}
		return context.getBean(HoSessionRepository.class).save(session).getId();
	}

	private static void count(HoSession session, String counter, String code, double total) {
		HoSessionCount count = new HoSessionCount();
		count.setSession(session);
		count.setLineNo(session.getCounts().size() + 1);
		count.setCounterType(counter);
		count.setPaymentMethodCode(code);
		count.setPaymentMethodName(code == null ? null : "Bon de Retour");
		count.setLineTotal(total);
		session.getCounts().add(count);
	}

	/** A ticket's copy, its payments "code amount" in the store's order; {@code returned}: the exchange's return, or null. */
	private static void ticket(Store store, String session, String status, String returned, Object... codesAndAmounts) {
		HoTicket ticket = new HoTicket();
		ticket.setStore(store);
		ticket.setSalesNumber("T" + next++);
		ticket.setSalesDate(LocalDateTime.now());
		ticket.setStatus(status);
		ticket.setSessionNumber(session);
		ticket.setExchangeReturnNumber(returned);
		double total = 0;
		for (int i = 0; i < codesAndAmounts.length; i += 2) {
			HoTicketPayment payment = new HoTicketPayment();
			payment.setTicket(ticket);
			payment.setLineNo(i / 2 + 1);
			payment.setPaymentMethodCode((String) codesAndAmounts[i]);
			payment.setPaymentMethodName(VOUCHER.equals(codesAndAmounts[i]) ? "Bon de Retour" : "Espèces");
			payment.setAmount((Double) codesAndAmounts[i + 1]);
			total += payment.getAmount();
			ticket.getPayments().add(payment);
		}
		ticket.setTotalAmount(total);
		context.getBean(HoTicketRepository.class).save(ticket);
	}

	private static void returned(Store store, String number, double amount) {
		HoReturn header = new HoReturn();
		header.setStore(store);
		header.setReturnNumber(number);
		header.setReturnDate(LocalDateTime.now());
		header.setStatus("COMPLETED");
		header.setReturnType("RETURN_VOUCHER");
		header.setTotalReturnAmount(amount);
		header.setSessionNumber("another session"); // its totals are not looked at here
		context.getBean(HoReturnRepository.class).save(header);
	}

	/** The three exchanges of the screen test: 209.700 of credits, 230.100 in cash. */
	private static void threeExchanges(Store store, String session) {
		double[][] amounts = { { 100.0, 50.1 }, { 59.7, 80.0 }, { 50.0, 100.0 } };
		for (double[] pair : amounts) {
			String number = "R" + next++;
			returned(store, number, pair[0]);
			ticket(store, session, "COMPLETED", number, VOUCHER, pair[0], "CLIENT_ESPECES", pair[1]);
		}
	}

	private static <R> R done(Callable<R> call) {
		return transaction.execute(status -> {
			try {
				return call.call();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> listed(Store store, String number) {
		Map<String, Object> page = done(() -> service.sessions(ConsolidatedSalesService.HistoryQuery.of(null, null,
				store.getId(), null, null, number, null, null)));
		List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("content");
		assertEquals(1, rows.size());
		return rows.get(0);
	}

	private static Map<String, Object> detail(Long id) {
		return done(() -> service.session(id).get());
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> voucherRow(Map<String, Object> detail) {
		return ((List<Map<String, Object>>) detail.get("paymentSummary")).stream()
				.filter(row -> VOUCHER.equals(row.get("code"))).findFirst().orElse(null);
	}

	/** The list and the detail say the same. */
	private static void assertDifference(Store store, String number, Long id, double difference) {
		assertEquals(difference, listed(store, number).get("cashDifference"));
		assertEquals(difference, listed(store, number).get("responsibleDifference"));
		Map<?, ?> session = (Map<?, ?>) detail(id).get("session");
		assertEquals(difference, session.get("cashDifference"));
		assertEquals(difference, session.get("responsibleDifference"));
	}

	@Test
	@DisplayName("Only exchanges: no difference; the credit on its method's row, expected 0")
	void onlyExchanges() {
		threeExchanges(gremda, "S1");
		threeExchanges(other, "S1"); // the same number at another store
		Long id = session(gremda, "S1", 430.1, null);
		assertDifference(gremda, "S1", id, 0.0);
		Map<String, Object> detail = detail(id);
		assertEquals(439.8, (Double) detail.get("totalSalesAmount"), 1e-9);
		Map<String, Object> row = voucherRow(detail);
		assertEquals("Bon de Retour", row.get("name"));
		assertEquals(0.0, row.get("systemAmount"));
		assertNull(row.get("deltaPOS"));
		assertEquals(false, row.get("systemOnly"));
		assertEquals(209.7, row.get("exchangeCreditAmount"));
		assertEquals(3L, row.get("exchangeCreditCount"));
		assertEquals(true, row.get("exchangeCreditOnly"));
	}

	@Test
	@DisplayName("Only paper vouchers: as before, one missing is a shortage")
	void onlyPaperVouchers() {
		ticket(gremda, "S2", "COMPLETED", null, VOUCHER, 40.0, "CLIENT_ESPECES", 20.0);
		Long right = session(gremda, "S2", 220.0, 40.0);
		assertDifference(gremda, "S2", right, 0.0);
		Map<String, Object> row = voucherRow(detail(right));
		assertEquals(40.0, row.get("systemAmount"));
		assertFalse(row.containsKey("exchangeCreditAmount") || row.containsKey("exchangeCreditOnly"));
		ticket(gremda, "S3", "COMPLETED", null, VOUCHER, 40.0, "CLIENT_ESPECES", 20.0);
		assertDifference(gremda, "S3", session(gremda, "S3", 220.0, null), -40.0);
	}

	@Test
	@DisplayName("Both, a paper voucher on an exchange's own ticket too: only the papers are expected")
	void both() {
		threeExchanges(gremda, "S4");
		ticket(gremda, "S4", "COMPLETED", null, VOUCHER, 40.0);
		returned(gremda, "R-paper", 10.0);
		ticket(gremda, "S4", "COMPLETED", "R-paper", VOUCHER, 10.0, VOUCHER, 15.0);
		Long id = session(gremda, "S4", 430.1, 55.0);
		assertDifference(gremda, "S4", id, 0.0);
		Map<String, Object> row = voucherRow(detail(id));
		assertEquals(55.0, row.get("systemAmount"));
		assertEquals(0.0, row.get("deltaPOS"));
		assertEquals(219.7, row.get("exchangeCreditAmount"));
		assertEquals(false, row.get("exchangeCreditOnly"));
	}

	@Test
	@DisplayName("Goods given back worth nothing: no credit payment, the first payment is the customer's; a cancelled ticket"
			+ " not read; a return not received yet: the credit all the same")
	void whatIsNoCredit() {
		returned(gremda, "R-zero", 0.0);
		ticket(gremda, "S5", "COMPLETED", "R-zero", VOUCHER, 30.0, "CLIENT_ESPECES", 5.0);
		ticket(gremda, "S5", "CANCELLED", "R-cancelled", VOUCHER, 70.0);
		ticket(gremda, "S5", "COMPLETED", "R-not-received", VOUCHER, 12.0);
		Long id = session(gremda, "S5", 205.0, 30.0);
		assertDifference(gremda, "S5", id, 0.0);
		assertEquals(30.0, voucherRow(detail(id)).get("systemAmount"));
		assertEquals(12.0, voucherRow(detail(id)).get("exchangeCreditAmount"));
		assertEquals(Arrays.asList(1L, false), Arrays.asList(voucherRow(detail(id)).get("exchangeCreditCount"),
				voucherRow(detail(id)).get("exchangeCreditOnly")));
	}
}
