package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.domain.Specification;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.store.controller.ReturnHeaderAPITestAccess;

/**
 * After the exchange step 3 screen test (F8): the Returns list read in one query (ReturnHistoryRows), run as it is with
 * Hibernate over an in-memory H2 database and the whole core model (no Spring context). The rows carry what the list
 * answered from the entities (the cashier and the ticket checked against ReturnHeaderAPI's own cashierOf and
 * originalInfo), the paging and the sort (newest first) are the same, and every filter works (the type and the voucher
 * status were refused by Hibernate before: a string against the enum column).
 * <p>
 * Returns, oldest first: R4 (voucher V3 PENDING past its expiry), R1 (simple return of T-1, made by "maker", session
 * S1), R2 (voucher V1 PENDING with its customer, another store's ticket STORE-D-T9, no maker: S1's cashier), R3 (voucher
 * V2 COMPLETED with 2.0 given up, the exchange ticket T-2, no maker, no session).
 */
class ReturnHistoryRowsTest {

	private static SessionFactory sessions;
	private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 10, 9, 0);
	private static ReturnHeader r1;
	private static ReturnHeader r2;
	private static ReturnHeader r3;
	private static long t2Id;

	@BeforeAll
	static void database() {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (BeanDefinition entity : scan.findCandidateComponents("com.digithink.zsretail.core.model")) {
			try {
				configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
			} catch (ClassNotFoundException e) {
				throw new IllegalStateException(e);
			}
		}
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:returnhistory;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		try (Session s = sessions.openSession()) {
			s.beginTransaction();
			UserAccount maker = user(s, "maker", "Maker One");
			UserAccount cashier = user(s, "caisse5", "Caisse Cinq");
			CashierSession session = new CashierSession();
			session.setSessionNumber("S1");
			session.setCashier(cashier);
			session.setOpenedAt(T0.minusHours(1));
			session.setOpeningCash(0.0);
			s.persist(session);
			Customer customer = new Customer();
			customer.setName("Client Un");
			customer.setCustomerCode("C1");
			customer.setPhone("00");
			s.persist(customer);
			SalesHeader t1 = ticket(s, "T-1", 30.0);
			SalesHeader t2 = ticket(s, "T-2", 12.0);
			t2Id = t2.getId();

			ReturnHeader r4 = returnOf(s, "RET-4", T0, ReturnType.RETURN_VOUCHER, null, null);
			voucher(s, r4, "VOU-3", TransactionStatus.PENDING, LocalDate.now().minusDays(1), null, null);
			r1 = returnOf(s, "RET-1", T0.plusHours(1), ReturnType.SIMPLE_RETURN, maker, session);
			r1.setOriginalSalesHeader(t1);
			r2 = returnOf(s, "RET-2", T0.plusHours(2), ReturnType.RETURN_VOUCHER, null, session);
			voucher(s, r2, "VOU-1", TransactionStatus.PENDING, LocalDate.now().plusDays(30), customer, null);
			r2.setOriginalStoreCode("STORE-D");
			r2.setOriginalStoreName("Boutique D");
			r2.setOriginalSalesNumber("STORE-D-T9");
			r2.setOriginalSalesDate(T0.minusDays(1));
			r3 = returnOf(s, "RET-3", T0.plusHours(3), ReturnType.RETURN_VOUCHER, null, null);
			voucher(s, r3, "VOU-2", TransactionStatus.COMPLETED, LocalDate.now().minusDays(3), null, 2.0);
			r3.setExchangeSalesHeaderId(t2.getId());
			s.getTransaction().commit();
		}
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	private static UserAccount user(Session s, String username, String fullName) {
		UserAccount user = new UserAccount();
		user.setUsername(username);
		user.setFullName(fullName);
		user.setPassword("x");
		s.persist(user);
		return user;
	}

	private static SalesHeader ticket(Session s, String number, double total) {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber(number);
		ticket.setSalesDate(T0.minusDays(2));
		ticket.setTotalAmount(total);
		s.persist(ticket);
		return ticket;
	}

	/** The return's voucher (a voucher needs its return: made after it, then set on it). */
	private static ReturnVoucher voucher(Session s, ReturnHeader header, String number, TransactionStatus status,
			LocalDate expiry, Customer customer, Double forfeited) {
		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setReturnHeader(header);
		voucher.setVoucherNumber(number);
		voucher.setVoucherAmount(20.0);
		voucher.setUsedAmount(status == TransactionStatus.COMPLETED ? 18.0 : 0.0);
		voucher.setStatus(status);
		voucher.setExpiryDate(expiry);
		voucher.setCustomer(customer);
		voucher.setForfeitedAmount(forfeited);
		voucher.setNotes("note " + number);
		s.persist(voucher);
		header.setReturnVoucher(voucher);
		return voucher;
	}

	private static ReturnHeader returnOf(Session s, String number, LocalDateTime at, ReturnType type, UserAccount maker,
			CashierSession session) {
		ReturnHeader header = new ReturnHeader();
		header.setReturnNumber(number);
		header.setReturnDate(at);
		header.setReturnType(type);
		header.setTotalReturnAmount(20.0);
		header.setCreatedByUser(maker);
		header.setCashierSession(session);
		s.persist(header);
		return header;
	}

	private static ReturnHistoryRows.PageRows read(Specification<ReturnHeader> filters, int page, int size) {
		try (Session s = sessions.openSession()) {
			return ReturnHistoryRows.read(s, filters, page, size);
		}
	}

	private static ReturnHistoryRows.PageRows all(int page, int size) {
		return read(ReturnHistoryRows.filters(null, null, null, null, null, null, null), page, size);
	}

	private static List<Object> numbers(ReturnHistoryRows.PageRows rows) {
		return rows.rows.stream().map(r -> r.get("returnNumber")).collect(Collectors.toList());
	}

	private static Map<String, Map<String, Object>> byNumber() {
		return all(0, 50).rows.stream().collect(Collectors.toMap(r -> (String) r.get("returnNumber"), Function.identity()));
	}

	@Test
	@DisplayName("newest first, paged, with the total; a page past the end is empty with the total")
	void pagingAndSort() {
		ReturnHistoryRows.PageRows first = all(0, 2);
		assertEquals(4, first.total);
		assertEquals(List.of("RET-3", "RET-2"), numbers(first));
		assertEquals(List.of("RET-1", "RET-4"), numbers(all(1, 2)));
		ReturnHistoryRows.PageRows past = all(5, 2);
		assertTrue(past.rows.isEmpty());
		assertEquals(4, past.total);
	}

	@Test
	@DisplayName("the cashier and the ticket as ReturnHeaderAPI makes them from the entities")
	void sameCashierAndTicket() {
		Map<String, Map<String, Object>> rows = byNumber();
		try (Session s = sessions.openSession()) {
			for (String number : List.of("RET-1", "RET-2", "RET-3", "RET-4")) {
				ReturnHeader entity = s.createQuery("from ReturnHeader where returnNumber = :n", ReturnHeader.class)
						.setParameter("n", number).getSingleResult();
				Map<String, Object> row = rows.get(number);
				assertEquals(ReturnHeaderAPITestAccess.cashierOf(entity), row.get("createdByUser"), number + " cashier");
				assertEquals(ReturnHeaderAPITestAccess.originalInfo(entity), row.get("originalSalesHeader"), number + " ticket");
				assertEquals(ReturnHeaderAPITestAccess.originalInfo(entity) != null, row.containsKey("originalSalesHeader"));
				assertTrue(row.containsKey("createdByUser"), number + ": the key is always there (null without a cashier)");
			}
		}
		assertEquals("maker", ((Map<?, ?>) rows.get("RET-1").get("createdByUser")).get("username"), "the maker");
		assertEquals("caisse5", ((Map<?, ?>) rows.get("RET-2").get("createdByUser")).get("username"), "the session's cashier");
		assertNull(rows.get("RET-3").get("createdByUser"));
		assertEquals("STORE-D", ((Map<?, ?>) rows.get("RET-2").get("originalSalesHeader")).get("storeCode"));
	}

	@Test
	@DisplayName("the return's fields, the voucher's (customer and given-up part only when set), the exchange ticket")
	void fieldsVoucherAndExchange() {
		Map<String, Map<String, Object>> rows = byNumber();
		Map<String, Object> one = rows.get("RET-1");
		assertEquals(r1.getId(), one.get("id"));
		assertEquals(T0.plusHours(1), one.get("returnDate"));
		assertEquals(ReturnType.SIMPLE_RETURN, one.get("returnType"));
		assertEquals(20.0, one.get("totalReturnAmount"));
		assertEquals(TransactionStatus.COMPLETED, one.get("status"));
		assertFalse(one.containsKey("returnVoucher"), "no voucher: no key");
		assertFalse(one.containsKey("exchangeSalesHeaderId"), "not an exchange: no key");

		Map<?, ?> v1 = (Map<?, ?>) rows.get("RET-2").get("returnVoucher");
		assertEquals("VOU-1", v1.get("voucherNumber"));
		assertEquals(TransactionStatus.PENDING, v1.get("status"));
		assertEquals("Client Un", v1.get("customerName"));
		assertTrue(v1.get("customerId") instanceof Long);
		assertFalse(v1.containsKey("forfeitedAmount"));
		assertEquals("note VOU-1", v1.get("notes"));

		Map<String, Object> three = rows.get("RET-3");
		Map<?, ?> v2 = (Map<?, ?>) three.get("returnVoucher");
		assertEquals(2.0, v2.get("forfeitedAmount"));
		assertEquals(18.0, v2.get("usedAmount"));
		assertFalse(v2.containsKey("customerId"));
		assertEquals(t2Id, three.get("exchangeSalesHeaderId"));
		assertEquals("T-2", three.get("exchangeSalesNumber"));

		ReturnHistoryRows.PageRows page = all(0, 50);
		int i = numbers(page).indexOf("RET-2");
		assertEquals(r2.getCashierSession().getId(), page.sessionIds.get(i), "the session id for the POS machine column");
		assertNull(page.sessionIds.get(numbers(page).indexOf("RET-3")));
		assertNull(page.voucherIds.get(numbers(page).indexOf("RET-1")));
	}

	@Test
	@DisplayName("every filter: type, voucher status (PENDING, USED, EXPIRED), search, session, dates, sync")
	void filters() {
		assertEquals(List.of("RET-3", "RET-2", "RET-4"), numbers(read(f(null, "RETURN_VOUCHER", null, null, null), 0, 10)));
		assertEquals(List.of("RET-1"), numbers(read(f(null, "SIMPLE_RETURN", null, null, null), 0, 10)));
		assertEquals(0, read(f(null, "NO_SUCH_TYPE", null, null, null), 0, 10).total);
		assertEquals(List.of("RET-2", "RET-4"), numbers(read(f(null, null, "PENDING", null, null), 0, 10)));
		assertEquals(List.of("RET-3"), numbers(read(f(null, null, "USED", null, null), 0, 10)));
		assertEquals(List.of("RET-3"), numbers(read(f(null, null, "COMPLETED", null, null), 0, 10)));
		assertEquals(List.of("RET-4"), numbers(read(f(null, null, "EXPIRED", null, null), 0, 10)));
		assertEquals(0, read(f(null, null, "NO_SUCH_STATUS", null, null), 0, 10).total);
		assertEquals(List.of("RET-1"), numbers(read(f("t-1", null, null, null, null), 0, 10)), "this store's ticket");
		assertEquals(List.of("RET-2"), numbers(read(f("store-d-t9", null, null, null, null), 0, 10)), "another store's");
		assertEquals(List.of("RET-2"), numbers(read(f("vou-1", null, null, null, null), 0, 10)), "the voucher number");
		ReturnHistoryRows.PageRows searched = read(f("ret", null, null, null, null), 0, 3);
		assertEquals(4, searched.total, "the search's count");
		assertEquals(List.of("RET-3", "RET-2", "RET-1"), numbers(searched));
		assertEquals(List.of("RET-2"), numbers(read(f("ret", null, "PENDING", null, null), 0, 1)));
		assertEquals(2, read(f("ret", null, "PENDING", null, null), 0, 1).total);
		assertEquals(List.of("RET-2", "RET-1"), numbers(read(f(null, null, null, "S1", null), 0, 10)));
		assertEquals(List.of("RET-3", "RET-2", "RET-4", "RET-1").size(),
				read(f(null, null, null, null, "all"), 0, 10).total);
		assertEquals(4, read(f(null, null, null, null, "NOT_SYNCHED"), 0, 10).total);
		assertEquals(4, read(f(null, null, null, null, "unknown"), 0, 10).total, "an unknown sync status filters nothing");
		assertEquals(List.of("RET-2", "RET-1"), numbers(read(ReturnHistoryRows.filters(T0.plusMinutes(30),
				T0.plusHours(2), null, null, null, null, null), 0, 10)));
	}

	private static Specification<ReturnHeader> f(String search, String type, String voucherStatus, String session,
			String sync) {
		return ReturnHistoryRows.filters(null, null, search, type, voucherStatus, sync, session);
	}
}
