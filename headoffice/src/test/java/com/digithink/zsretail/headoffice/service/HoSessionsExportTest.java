package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.headoffice.controller.HoListExportAPI;
import com.digithink.zsretail.headoffice.model.HoReturn;
import com.digithink.zsretail.headoffice.model.HoSession;
import com.digithink.zsretail.headoffice.model.HoSessionCount;
import com.digithink.zsretail.headoffice.model.HoSessionScanned;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.HoTicketPayment;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoSessionRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ConsolidatedSalesService.HistoryQuery;

/**
 * 3.14.0, the Excel file of the head office's sessions (docs/modules/list-exports.md), on H2 with the real queries: the
 * list's own rows, totals and differences included, for every session of its filters; the limit; the right.
 */
class HoSessionsExportTest {

	private static final String RIGHT = "read:admin-headoffice-sessions";
	/** More than the 2,100 parameters SQL Server takes. */
	private static final int MANY = 2200;

	private static AnnotationConfigApplicationContext context;
	private static ConsolidatedSalesService service;
	private static TransactionTemplate transaction;
	private static Store gremda;
	private static Store lafrane;
	private static Store many;
	private static int next = 1;

	@BeforeAll
	static void database() {
		context = JpaContext.start("ho-sessions-export", "headoffice", Collections.singletonMap("node.type", "HEAD_OFFICE"),
				ConsolidatedSalesService.class);
		service = context.getBean(ConsolidatedSalesService.class);
		transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
		PaymentMethod scanned = new PaymentMethod();
		scanned.setCode("TICKET_RESTO");
		scanned.setName("Ticket restaurant");
		scanned.setType(PaymentMethodType.CLIENT_CHEQUE);
		scanned.setBehaviour(PaymentMethodBehaviour.SCANNED_TICKETS);
		context.getBean(PaymentMethodRepository.class).save(scanned);
		gremda = store("GREMDA", "Boutique Gremda");
		lafrane = store("LAFRANE", "Boutique Lafrane");
		many = store("MANY", "Boutique Many");

		// Everything at once: two tickets and one not sold, two returns, movements, scanned tickets on their face
		HoSession full = session(gremda, "S-1", at(10), "TERMINATED", 200.0, 480.5, 481.0);
		full.setClosedAt(at(10).plusHours(9));
		full.setCashierLogin("cash1");
		full.setCashierName("Caissier Un");
		full.setCashMovementsIn(50.0);
		full.setCashMovementsOut(20.0);
		full.setVerifiedByLogin("resp");
		full.setVerifiedAt(at(11));
		full.setVerificationNotes("Un billet de trop");
		count(full, "TICKET_RESTO");
		scanned(full, 52.0, 50.0);
		scanned(full, 31.5, 31.0);
		// The same number in another store; its scanned tickets counted, their expected values not sent: no difference
		HoSession older = session(lafrane, "S-1", at(11), "CLOSED", 100.0, 150.0, null);
		older.setCashierLogin("cash2");
		count(older, "TICKET_RESTO");
		// An exchange: its credit is in the sales, not in the drawer
		HoSession exchange = session(lafrane, "S-2", at(12), "CLOSED", 100.0, 130.0, null);
		count(exchange, null);
		save(Arrays.asList(full, older, exchange, session(gremda, "S-3", at(13), "OPENED", 80.0, null, null)));
		tickets(Arrays.asList(ticket(gremda, "S-1", "COMPLETED", null, 150.0, 50.25), ticket(gremda, "S-1", "REFUNDED", null, 30.0),
				ticket(gremda, "S-1", "CANCELLED", null, 999.0), ticket(lafrane, "S-1", "COMPLETED", null, 77.0),
				ticket(lafrane, "S-2", "COMPLETED", "R-X", 40.0, 30.0), ticket(gremda, "S-3", "COMPLETED", null, 12.0)));
		returns(Arrays.asList(returned(gremda, "S-1", "R-1", "SIMPLE_RETURN", 10.0),
				returned(gremda, "S-1", "R-2", "RETURN_VOUCHER", 25.0), returned(lafrane, "S-2", "R-X", "RETURN_VOUCHER", 40.0)));

		save(IntStream.range(0, MANY).mapToObj(k -> session(many, "M-" + k, at(20).plusMinutes(k), "CLOSED", 100.0, 100.0 + k, null))
				.collect(Collectors.toList()));
		tickets(IntStream.range(0, MANY).mapToObj(k -> ticket(many, "M-" + k, "COMPLETED", null, 1.0 + k)).collect(Collectors.toList()));
	}

	@AfterAll
	static void close() {
		context.close();
	}

	private static void save(List<HoSession> list) {
		context.getBean(HoSessionRepository.class).saveAll(list);
	}

	private static void tickets(List<HoTicket> list) {
		context.getBean(HoTicketRepository.class).saveAll(list);
	}

	private static void returns(List<HoReturn> list) {
		context.getBean(HoReturnRepository.class).saveAll(list);
	}

	private static LocalDateTime at(int day) {
		return LocalDateTime.of(2026, 6, day, 9, 30);
	}

	private static Store store(String code, String name) {
		Store store = new Store();
		store.setCode(code);
		store.setName(name);
		store.setApiKeyHash(code);
		return context.getBean(StoreRepository.class).save(store);
	}

	private static HoSession session(Store store, String number, LocalDateTime opened, String status, double opening,
			Double closing, Double finalClosing) {
		HoSession session = new HoSession();
		session.setStore(store);
		session.setSessionNumber(number);
		session.setOpenedAt(opened);
		session.setStatus(status);
		session.setOpeningCash(opening);
		session.setPosUserClosureCash(closing);
		session.setResponsibleClosureCash(finalClosing);
		return session;
	}

	private static void count(HoSession session, String code) {
		HoSessionCount count = new HoSessionCount();
		count.setSession(session);
		count.setLineNo(session.getCounts().size() + 1);
		count.setCounterType("POS_USER");
		count.setPaymentMethodCode(code);
		count.setLineTotal(1.0);
		session.getCounts().add(count);
	}

	private static void scanned(HoSession session, double face, double net) {
		HoSessionScanned scanned = new HoSessionScanned();
		scanned.setSession(session);
		scanned.setPaymentMethodCode("TICKET_RESTO");
		scanned.setFaceTotal(face);
		scanned.setNetTotal(net);
		session.getScanned().add(scanned);
	}

	private static HoTicket ticket(Store store, String session, String status, String exchange, double... payments) {
		HoTicket ticket = new HoTicket();
		ticket.setStore(store);
		ticket.setSalesNumber("T" + next++);
		ticket.setSalesDate(at(10));
		ticket.setStatus(status);
		ticket.setSessionNumber(session);
		ticket.setExchangeReturnNumber(exchange);
		double total = 0;
		for (double amount : payments) {
			HoTicketPayment payment = new HoTicketPayment();
			payment.setTicket(ticket);
			payment.setLineNo(ticket.getPayments().size() + 1);
			payment.setAmount(amount);
			ticket.getPayments().add(payment);
			total += amount;
		}
		ticket.setTotalAmount(total);
		return ticket;
	}

	private static HoReturn returned(Store store, String session, String number, String type, double total) {
		HoReturn row = new HoReturn();
		row.setStore(store);
		row.setReturnNumber(number);
		row.setReturnDate(at(10));
		row.setReturnType(type);
		row.setStatus("COMPLETED");
		row.setSessionNumber(session);
		row.setTotalReturnAmount(total);
		return row;
	}

	private static List<Map<String, Object>> file(Store store, String from, String to, String number, String status) {
		return service.sessionsExport(HistoryQuery.of(null, null, store == null ? null : store.getId(), from, to, number,
				status, null), ExportLimit.MAX_ROWS);
	}

	@Test
	@DisplayName("Every value of a session; its differences with the movements and the scanned tickets on their face")
	void values() {
		Map<String, Object> row = file(gremda, null, null, "S-1", null).get(0);
		assertEquals("GREMDA", row.get("storeCode"));
		assertEquals("Boutique Gremda", row.get("storeName"));
		assertEquals("S-1", row.get("sessionNumber"));
		assertEquals("Caissier Un", row.get("cashierFullName"));
		assertEquals("TERMINATED", row.get("status"));
		assertEquals(at(10), row.get("openedAt"));
		assertEquals(at(10).plusHours(9), row.get("closedAt"));
		assertEquals(200.0, row.get("openingCash"));
		assertEquals(2L, row.get("salesCount"), "the cancelled ticket is not a sale");
		assertEquals(230.25, row.get("totalSalesAmount"));
		assertEquals(2L, row.get("returnsCount"));
		assertEquals(35.0, row.get("totalReturnsAmount"));
		assertEquals(480.5, row.get("posUserClosureCash"));
		assertEquals(481.0, row.get("responsibleClosureCash"));
		// 200 + 230.25 - 10 (the return in cash) + 2.5 (the faces) + 30 (the movements) = 452.75
		assertEquals(27.75, row.get("cashDifference"));
		assertEquals(28.25, row.get("responsibleDifference"));
		assertEquals("resp", row.get("verifiedByName"), "the login without a name");
		assertEquals(at(11), row.get("verifiedAt"));
		assertEquals("Un billet de trop", row.get("verificationNotes"));
	}

	@Test
	@DisplayName("No difference without the scanned tickets' expected values nor for an open session; an exchange's credit is not counted")
	void differences() {
		List<Map<String, Object>> rows = file(null, null, "2026-06-15", null, null);
		assertEquals(Arrays.asList("S-3", "S-2", "S-1", "S-1"),
				rows.stream().map(row -> row.get("sessionNumber")).collect(Collectors.toList()));
		assertEquals(12.0, rows.get(0).get("totalSalesAmount"));
		assertNull(rows.get(0).get("cashDifference"));
		assertEquals(70.0, rows.get(1).get("totalSalesAmount"));
		assertEquals(0.0, rows.get(1).get("cashDifference"), "100 + 70 - 40 of credit");
		assertEquals("LAFRANE", rows.get(2).get("storeCode"));
		assertEquals(77.0, rows.get(2).get("totalSalesAmount"), "S-1 of Lafrane, not S-1 of Gremda");
		assertNull(rows.get(2).get("cashDifference"));
		assertEquals("cash2", rows.get(2).get("cashierFullName"));
	}

	@Test
	@DisplayName("Each filter gives the list's rows, all its pages, in its order, every value the same")
	@SuppressWarnings("unchecked")
	void sameAsTheList() {
		for (Object[] f : new Object[][] { { null, null, null, null, null }, { gremda, null, null, null, null },
				{ null, "2026-06-11", "2026-06-12", null, null }, { null, null, null, "s-1", null },
				{ null, null, null, null, "OPENED" }, { null, null, null, null, "TERMINATED" }, { null, null, null, null, "NONE" },
				{ lafrane, "2026-06-12T09:30", null, "S", "all" }, { many, null, null, "M-21", "CLOSED" } }) {
			List<Map<String, Object>> shown = new ArrayList<>();
			Map<String, Object> answer;
			do {
				HistoryQuery page = HistoryQuery.of(shown.size() / 200, 200, f[0] == null ? null : ((Store) f[0]).getId(),
						(String) f[1], (String) f[2], (String) f[3], (String) f[4], null);
				answer = transaction.execute(status -> service.sessions(page));
				shown.addAll((List<Map<String, Object>>) answer.get("content"));
			} while (((List<?>) answer.get("content")).size() == 200);
			assertEquals(((Long) answer.get("totalElements")).intValue(), shown.size(), Arrays.toString(f));
			assertEquals(shown, file((Store) f[0], (String) f[1], (String) f[2], (String) f[3], (String) f[4]), Arrays.toString(f));
		}
	}

	@Test
	@DisplayName("More sessions than SQL Server takes parameters: each with its own sales")
	void manySessions() {
		List<Map<String, Object>> rows = file(many, null, null, null, null);
		assertEquals(MANY, rows.size());
		for (int k = 0; k < MANY; k++) {
			assertEquals("M-" + (MANY - 1 - k), rows.get(k).get("sessionNumber"));
			assertEquals((double) MANY - k, rows.get(k).get("totalSalesAmount"));
			assertEquals(-1.0, rows.get(k).get("cashDifference"));
		}
	}

	@Test
	@DisplayName("At the limit the file is made; above it nothing, and how many rows the filters give")
	void limit() {
		HistoryQuery query = HistoryQuery.of(null, null, many.getId(), null, null, null, null, null);
		assertEquals(MANY, service.sessionsExport(query, MANY).size());
		ExportLimit.TooManyRows refused = assertThrows(ExportLimit.TooManyRows.class, () -> service.sessionsExport(query, MANY - 1));
		assertEquals("{total=2200, max=2199}", refused.body().get("params").toString());
	}

	@Test
	@DisplayName("The address: 403 without the page's right, 409 above the limit, 400 for a date it cannot read, else the rows")
	void address() {
		CurrentUserProvider users = mock(CurrentUserProvider.class);
		HoListExportAPI api = new HoListExportAPI(null, null, null, service, users);
		ResponseEntity<?> refused = api.sessions(null, null, null, null, null);
		assertEquals(403, refused.getStatusCodeValue());
		assertEquals("RIGHT_MISSING", ((Map<?, ?>) refused.getBody()).get("code"));

		when(users.currentUserHasPermission(RIGHT)).thenReturn(true);
		assertEquals(400, api.sessions(null, "yesterday", null, null, null).getStatusCodeValue());
		ResponseEntity<?> file = api.sessions(gremda.getId(), null, null, null, null);
		assertEquals(200, file.getStatusCodeValue());
		assertEquals(2, ((List<?>) ((Map<?, ?>) file.getBody()).get("rows")).size());

		HoSessionRepository huge = mock(HoSessionRepository.class);
		when(huge.countList(anyLong(), any(), any(), any(), any())).thenReturn(93_000L);
		ResponseEntity<?> tooMany = new HoListExportAPI(null, null, null, new ConsolidatedSalesService(null, huge, null, null, null),
				users).sessions(null, null, null, null, null);
		assertEquals(409, tooMany.getStatusCodeValue());
		assertEquals("{total=93000, max=50000}", ((Map<?, ?>) tooMany.getBody()).get("params").toString());
	}
}
