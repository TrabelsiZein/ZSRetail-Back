package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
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
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.domain.Specification;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.store.dto.TicketsExportDTO;

/**
 * 3.1.2, the Excel export of the tickets history: {@link TicketsHistoryExport} over the list's own filters
 * ({@link SalesHeaderService#ticketsHistorySpec}), its queries run as they are with Hibernate over an in-memory H2
 * database (every entity of core). Three tickets: T-3 (today, two lines, cash and card, a customer), T-2 (yesterday, one
 * line, cash, a parfum) and T-1 (40 days ago, cancelled).
 * <ul>
 * <li>every ticket newest first, the lines in the tickets' order, the line count and quantity, the payments by method in
 * the methods' display order, the cashier;</li>
 * <li>the list's filters: the period, the status, the payment method, the search, the family;</li>
 * <li>the limit: the newest tickets, truncated, the count of all; the unit cost only with the right;</li>
 * <li>3.7.0, sellers B7: a line's seller code and name, none without a seller;</li>
 * <li>3.14.0, "Tickets avec lignes": one row per line with its ticket, one for a ticket without lines, the same filters, the
 * cost only with the right, no file above the limit.</li>
 * </ul>
 */
class TicketsHistoryExportTest {

	private static final LocalDate TODAY = LocalDate.now();

	private static SessionFactory sessions;
	private static Session session;
	private static TicketsHistoryExport export;
	private static PaymentMethod card;
	private static ItemFamily parfums;
	private static UserAccount first;
	private static UserAccount second;

	@BeforeAll
	static void database() throws Exception {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (BeanDefinition entity : scan.findCandidateComponents("com.digithink.zsretail.core.model")) {
			configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
		}
		configuration.addAnnotatedClass(com.digithink.zsretail.store.seller.model.Seller.class); // 3.7.0, sellers B7
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:ticketsexport;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		session = sessions.openSession();
		session.beginTransaction();

		parfums = new ItemFamily();
		parfums.setCode("F1");
		parfums.setName("Parfums");
		session.persist(parfums);
		Item alpha = item("A", "Alpha", parfums);
		Item bravo = item("B", "Bravo", null);
		// Card first in the display order, cash second: the columns follow the order, not the first ticket read
		card = method("Carte", 2, PaymentMethodType.CLIENT_TPE);
		PaymentMethod cash = method("Espèces", 1, PaymentMethodType.CLIENT_ESPECES);
		UserAccount cashier = new UserAccount();
		cashier.setUsername("cashier1");
		cashier.setPassword("-");
		cashier.setFullName("Caissier Un");
		session.persist(cashier);
		CashierSession till = new CashierSession();
		till.setSessionNumber("S-1");
		till.setCashier(cashier);
		till.setOpenedAt(TODAY.minusDays(40).atTime(8, 0));
		till.setOpeningCash(0.0);
		session.persist(till);
		Customer customer = new Customer();
		customer.setCustomerCode("C-9");
		customer.setName("Société Nour");
		customer.setPhone("-");
		session.persist(customer);

		SalesHeader old = ticket("T-1", TODAY.minusDays(40).atTime(10, 0), TransactionStatus.CANCELLED, 5.0, till);
		line(old, bravo, "1", 5.0, null);
		SalesHeader yesterday = ticket("T-2", TODAY.minusDays(1).atTime(18, 0), TransactionStatus.COMPLETED, 30.0, till);
		com.digithink.zsretail.store.seller.model.Seller sami = new com.digithink.zsretail.store.seller.model.Seller();
		sami.setCode("S01");
		sami.setName("Sami");
		sami.setCardNumber("VND-000001");
		sami.setActive(false); // 3.7.0: a seller deactivated since keeps his name on the lines
		session.persist(sami);
		line(yesterday, alpha, "1", 30.0, "12.5").setSellerId(sami.getId());
		yesterday.setConventionId(7L); // 3.6.0, conventions B5: sold with a card of convention 7
		yesterday.setConventionCardId(70L);
		pay(yesterday, cash, 30.0);
		SalesHeader today = ticket("T-3", TODAY.atTime(9, 30), TransactionStatus.COMPLETED, 70.0, till);
		today.setCustomer(customer);
		line(today, bravo, "2", 40.0, null);
		line(today, bravo, "0.5", 30.0, null);
		pay(today, cash, 20.0);
		pay(today, card, 50.0);
		// 3.9.0: T-3 was made by another user than its session's cashier; T-2 by the cashier; T-1 has no user
		second = new UserAccount();
		second.setUsername("cashier2");
		second.setPassword("-");
		second.setFullName("Caissier Deux");
		session.persist(second);
		today.setCreatedByUser(second);
		yesterday.setCreatedByUser(cashier);
		first = cashier;
		session.getTransaction().commit();

		export = new TicketsHistoryExport();
		Field em = TicketsHistoryExport.class.getDeclaredField("entityManager");
		em.setAccessible(true);
		em.set(export, session);
	}

	@AfterAll
	static void close() {
		session.close();
		sessions.close();
	}

	private static Item item(String code, String name, ItemFamily family) {
		Item item = new Item();
		item.setItemCode(code);
		item.setName(name);
		item.setType(ItemType.PRODUCT);
		item.setItemFamily(family);
		session.persist(item);
		return item;
	}

	private static PaymentMethod method(String name, int order, PaymentMethodType type) {
		PaymentMethod method = new PaymentMethod();
		method.setCode(name.toUpperCase());
		method.setName(name);
		method.setDisplayOrder(order);
		method.setType(type);
		session.persist(method);
		return method;
	}

	private static SalesHeader ticket(String number, LocalDateTime at, TransactionStatus status, double total,
			CashierSession till) {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber(number);
		ticket.setSalesDate(at);
		ticket.setStatus(status);
		ticket.setTotalAmount(total);
		ticket.setCashierSession(till);
		session.persist(ticket);
		return ticket;
	}

	private static SalesLine line(SalesHeader ticket, Item item, String quantity, double total, String cost) {
		SalesLine line = new SalesLine();
		line.setSalesHeader(ticket);
		line.setItem(item);
		line.setQuantity(new BigDecimal(quantity));
		line.setUnitPrice(total);
		line.setUnitPriceIncludingVat(total);
		line.setLineTotal(total);
		line.setLineTotalIncludingVat(total);
		line.setUnitCost(cost == null ? null : new BigDecimal(cost));
		session.persist(line);
		return line;
	}

	private static void pay(SalesHeader ticket, PaymentMethod method, double amount) {
		Payment payment = new Payment();
		payment.setSalesHeader(ticket);
		payment.setPaymentMethod(method);
		payment.setTotalAmount(amount);
		session.persist(payment);
	}

	private static Specification<SalesHeader> filters(String dateFrom, String status, String paymentMethodId,
			String search, String familyId) {
		return SalesHeaderService.ticketsHistorySpec(dateFrom, null, status, null, paymentMethodId, search, null, null,
				familyId, null, null, null);
	}

	private static List<String> numbers(TicketsExportDTO answer) {
		return answer.getTickets().stream().map(TicketsExportDTO.Ticket::getSalesNumber).collect(Collectors.toList());
	}

	@Test
	@DisplayName("No filter: every ticket newest first, the lines in the tickets' order, counts, payments by method in"
			+ " display order, the ticket's cashier; no unit cost without the right")
	void everything() {
		TicketsExportDTO answer = export.export(filters(null, null, null, null, null), false, 100);
		assertEquals(Arrays.asList("T-3", "T-2", "T-1"), numbers(answer));
		assertEquals(3, answer.getTotalTickets());
		assertFalse(answer.isTruncated());
		assertEquals(Arrays.asList("Espèces", "Carte"), answer.getPaymentMethods());
		assertEquals(Arrays.asList("T-3", "T-3", "T-2", "T-1"),
				answer.getLines().stream().map(TicketsExportDTO.Line::getSalesNumber).collect(Collectors.toList()));
		TicketsExportDTO.Ticket today = answer.getTickets().get(0);
		assertEquals(2, today.getLineCount());
		assertEquals(0, new BigDecimal("2.5").compareTo(today.getQuantity()));
		assertEquals(20.0, today.getPayments().get("Espèces"), 0.0005);
		assertEquals(50.0, today.getPayments().get("Carte"), 0.0005);
		assertEquals("Caissier Deux", today.getCashier(), "the ticket's own user");
		assertEquals("Caissier Un", answer.getTickets().get(2).getCashier(), "no user: the session's cashier");
		assertEquals("S-1", today.getSessionNumber());
		assertEquals("C-9", today.getCustomerCode());
		assertEquals("Société Nour", today.getCustomerName());
		assertEquals("COMPLETED", today.getStatus());
		TicketsExportDTO.Line parfum = answer.getLines().get(2);
		assertEquals("A", parfum.getItemCode());
		assertEquals("Parfums", parfum.getFamilyName());
		assertNull(parfum.getUnitCost(), "the unit cost only with the margins right");
		// 3.7.0, sellers B7: the line's seller, by code and name; none on the lines without one
		assertEquals("S01", parfum.getSellerCode());
		assertEquals("Sami", parfum.getSellerName());
		assertNull(answer.getLines().get(0).getSellerCode());
		assertNull(answer.getLines().get(0).getSellerName());
		assertTrue(answer.getTickets().get(2).getPayments().isEmpty());
	}

	@Test
	@DisplayName("The list's filters: period, status, payment method, search on the customer, family")
	void filtersOfTheList() {
		String yesterday = TODAY.minusDays(1).toString();
		assertEquals(Arrays.asList("T-3", "T-2"), numbers(export.export(filters(yesterday, null, null, null, null), false, 100)));
		assertEquals(Arrays.asList("T-1"), numbers(export.export(filters(null, "CANCELLED", null, null, null), false, 100)));
		assertEquals(Arrays.asList("T-3"),
				numbers(export.export(filters(null, null, card.getId().toString(), null, null), false, 100)));
		assertEquals(Arrays.asList("T-3"), numbers(export.export(filters(null, null, null, "nour", null), false, 100)));
		assertEquals(Arrays.asList("T-2"),
				numbers(export.export(filters(null, null, null, null, parfums.getId().toString()), false, 100)));
		assertEquals(Arrays.asList("T-3", "T-2", "T-1"), numbers(export.export(filters(null, "all", "all", "", "all"), false, 100)));
	}

	private static List<String> ofCashier(String cashierId, String status) {
		return numbers(export.export(SalesHeaderService.ticketsHistorySpec(null, null, status, null, null, null, null,
				null, null, null, cashierId, null), false, 100));
	}

	@Test
	@DisplayName("3.9.0: the Cashier filter reads the ticket's own user, not its session's cashier; a ticket without a user"
			+ " stays with the session's cashier; all: no filter")
	void cashierFilter() {
		assertEquals(Arrays.asList("T-3"), ofCashier(second.getId().toString(), null));
		assertEquals(Arrays.asList("T-2", "T-1"), ofCashier(first.getId().toString(), null));
		assertEquals(Arrays.asList("T-1"), ofCashier(first.getId().toString(), "CANCELLED"));
		assertEquals(Arrays.asList("T-3", "T-2", "T-1"), ofCashier("all", null));
		assertEquals(Arrays.asList(), ofCashier("999999", null));
	}

	@Test
	@DisplayName("3.6.0, conventions B5: the Convention filter, the tickets of that convention (the list's and the export's);"
			+ " blank, all or unreadable: no filter; with the others")
	void conventionFilter() {
		assertEquals(Arrays.asList("T-2"), numbers(export.export(filters(null, null, null, null, null)
				.and(SalesHeaderService.ofConvention(" 7 ")), false, 100)));
		assertEquals(Arrays.asList(), numbers(export.export(filters(null, "CANCELLED", null, null, null)
				.and(SalesHeaderService.ofConvention("7")), false, 100)));
		assertEquals(Arrays.asList(), numbers(export.export(filters(null, null, null, null, null)
				.and(SalesHeaderService.ofConvention("8")), false, 100)));
		for (String none : new String[] { null, "", "all", "x" }) {
			assertEquals(Arrays.asList("T-3", "T-2", "T-1"), numbers(export.export(filters(null, null, null, null, null)
					.and(SalesHeaderService.ofConvention(none)), false, 100)), "no filter: " + none);
		}
	}

	private static List<String> lineRows(Specification<SalesHeader> filters, int max) {
		return export.lines(filters, false, max).stream()
				.map(row -> row.getSalesNumber() + " " + row.getItemCode() + " " + row.getLineTotal())
				.collect(Collectors.toList());
	}

	@Test
	@DisplayName("3.14.0, with the lines: one row per line in the order of the file, its ticket repeated; the seller; the unit"
			+ " cost only with the right")
	void withLines() {
		Specification<SalesHeader> all = filters(null, null, null, null, null);
		assertEquals(Arrays.asList("T-3 B 40.0", "T-3 B 30.0", "T-2 A 30.0", "T-1 B 5.0"), lineRows(all, 4));
		TicketsExportDTO.TicketLine today = export.lines(all, false, 4).get(1);
		assertEquals(Arrays.asList("COMPLETED", "Caissier Deux", "S-1", "C-9", "Société Nour", "Bravo"),
				Arrays.asList(today.getStatus(), today.getCashier(), today.getSessionNumber(), today.getCustomerCode(),
						today.getCustomerName(), today.getItemName()));
		assertEquals(TODAY.atTime(9, 30), today.getSalesDate());
		assertNull(today.getDiscountSource());
		TicketsExportDTO.TicketLine parfum = export.lines(all, false, 4).get(2);
		assertEquals(Arrays.asList("Parfums", "S01", "Sami"),
				Arrays.asList(parfum.getFamilyName(), parfum.getSellerCode(), parfum.getSellerName()));
		assertNull(parfum.getUnitCost(), "no margins right: no cost");
		assertEquals(0, new BigDecimal("12.5").compareTo(export.lines(all, true, 4).get(2).getUnitCost()));
	}

	@Test
	@DisplayName("3.14.0, with the lines: the list's filters, each counted as it is read (the limit is their exact number of rows)")
	void withLinesFilters() {
		assertEquals(Arrays.asList("T-2 A 30.0"), lineRows(filters(null, null, null, null, parfums.getId().toString()), 1));
		assertEquals(Arrays.asList("T-3 B 40.0", "T-3 B 30.0"), lineRows(filters(null, null, card.getId().toString(), "nour", null), 2));
		assertEquals(Arrays.asList("T-1 B 5.0"), lineRows(filters(null, "CANCELLED", null, null, null), 1));
		assertEquals(Arrays.asList("T-2 A 30.0", "T-1 B 5.0"), lineRows(SalesHeaderService.ticketsHistorySpec(null, null, null,
				null, null, null, null, null, null, null, first.getId().toString(), "S-1"), 2));
		assertEquals(Arrays.asList("T-2 A 30.0"), lineRows(filters(null, null, null, null, null)
				.and(SalesHeaderService.ofConvention("7")), 1));
	}

	@Test
	@DisplayName("3.14.0, with the lines: a ticket without lines has one row and counts for one; where a discount comes from;"
			+ " above the limit no file, with both numbers")
	void withoutLinesAndLimit() {
		Specification<SalesHeader> all = filters(null, null, null, null, null);
		session.beginTransaction();
		try {
			CashierSession till = session.createQuery("from CashierSession", CashierSession.class).getSingleResult();
			ticket("T-4", TODAY.atTime(10, 0), TransactionStatus.PENDING, 0, till);
			Promotion promotion = new Promotion();
			promotion.setCode("ETE");
			promotion.setName("Été");
			promotion.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
			promotion.setScope(PromotionScope.CART);
			promotion.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
			session.persist(promotion);
			SalesLine promoted = session.createQuery("from SalesLine l where l.salesHeader.salesNumber = 'T-1'", SalesLine.class)
					.getSingleResult();
			promoted.setDiscountSource("PROMOTION");
			promoted.setPromotion(promotion);
			session.flush();
			List<TicketsExportDTO.TicketLine> rows = export.lines(all, true, 5);
			assertEquals(5, rows.size());
			assertEquals("T-4", rows.get(0).getSalesNumber());
			assertEquals("PENDING", rows.get(0).getStatus());
			assertNull(rows.get(0).getItemCode());
			assertNull(rows.get(0).getQuantity());
			assertEquals(Arrays.asList("PROMOTION", "ETE", "Été"), Arrays.asList(rows.get(4).getDiscountSource(),
					rows.get(4).getPromotionCode(), rows.get(4).getPromotionName()));
			ExportLimit.TooManyRows refused = assertThrows(ExportLimit.TooManyRows.class, () -> export.lines(all, true, 4));
			assertEquals("{total=5, max=4}", refused.body().get("params").toString());
		} finally {
			session.getTransaction().rollback();
			session.clear();
		}
	}

	@Test
	@DisplayName("The limit: the newest tickets and their lines only, truncated, the count of all; the unit cost with the"
			+ " right")
	void limitAndCost() {
		TicketsExportDTO answer = export.export(filters(null, null, null, null, null), true, 2);
		assertEquals(Arrays.asList("T-3", "T-2"), numbers(answer));
		assertTrue(answer.isTruncated());
		assertEquals(3, answer.getTotalTickets());
		assertEquals(3, answer.getLines().size());
		assertEquals(0, new BigDecimal("12.5").compareTo(answer.getLines().get(2).getUnitCost()));
		assertTrue(answer.isWithCost());
	}
}
