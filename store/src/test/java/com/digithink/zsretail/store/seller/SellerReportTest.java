package com.digithink.zsretail.store.seller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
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

import com.digithink.zsretail.core.dto.report.SalesReportRowDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.seller.SellerRefusal;
import com.digithink.zsretail.store.seller.model.Seller;
import com.digithink.zsretail.store.seller.service.SellerReport;
import com.digithink.zsretail.store.service.SalesReportService;

/**
 * 3.7.0, sellers B7 (docs/modules/sellers.md, "The report per seller"), on H2 made by Hibernate: the sales report's
 * amounts per seller (the ticket discount and the points spread), the tickets counted once per seller, the "Sans
 * vendeur" row, the total equal to the sales report's, the returns of the period at what was given back on the seller
 * of the original line, the rows shown, the seller asked, the refusals.
 */
class SellerReportTest {

	private static final LocalDate D = LocalDate.now().minusDays(20);
	private static final LocalDate ROUNDING = D.minusDays(40);

	private static SessionFactory sessions;
	private static Session session;
	private static SellerReport report;
	private static SalesReportService salesReport;
	private static Seller s01;
	private static Seller s02;
	private static Seller s04;
	private static Item item;
	private static int numbers;

	@BeforeAll
	static void database() throws Exception {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (BeanDefinition entity : scan.findCandidateComponents("com.digithink.zsretail.core.model")) {
			configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
		}
		configuration.addAnnotatedClass(Seller.class);
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:sellerreport;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		session = sessions.openSession();
		session.beginTransaction();

		s01 = seller("S01", "Sami", true);
		s02 = seller("S02", "Rania", true);
		seller("S03", "Old, never sold", false);
		s04 = seller("S04", "Old, sold", false);
		item = new Item();
		item.setItemCode("A");
		item.setName("Alpha");
		item.setType(ItemType.PRODUCT);
		session.persist(item);

		// T1: 10% ticket discount; a line of S01 (2 pieces) and one of S02
		SalesHeader t1 = ticket(D.atTime(10, 0), TransactionStatus.COMPLETED, 10.0, 27.0, null);
		line(t1, s01, "2", 16.0, 20.0);
		line(t1, s02, "1", 8.0, 10.0);
		// T2: 10 of loyalty points on a 30 ticket (20 paid): each line keeps 20/30
		SalesHeader t2 = ticket(D.atTime(11, 0), TransactionStatus.COMPLETED, null, 20.0, 10.0);
		line(t2, s01, "1", 25.0, 30.0);
		// T3: a line without a seller; T4: one of the inactive seller S04
		line(ticket(D.plusDays(1).atTime(23, 59), TransactionStatus.COMPLETED, null, 5.0, null), null, "1", 4.0, 5.0);
		line(ticket(D.plusDays(1).atTime(9, 0), TransactionStatus.COMPLETED, null, 3.0, null), s04, "0.5", 2.5, 3.0);
		// not in the report: a pending ticket, a ticket after the period
		line(ticket(D.atTime(12, 0), TransactionStatus.PENDING, null, 99.0, null), s01, "1", 80.0, 99.0);
		line(ticket(D.plusDays(2).atTime(0, 0), TransactionStatus.COMPLETED, null, 99.0, null), s01, "1", 80.0, 99.0);
		// T6, sold before the period by S02; returned in the period: the line 25 TTC, the return's total 20 (a discount)
		SalesHeader t6 = ticket(D.minusDays(5).atTime(9, 0), TransactionStatus.COMPLETED, 20.0, 40.0, null);
		SalesLine sold = line(t6, s02, "2", 41.6667, 50.0);
		giveBack(t6, sold, D.atTime(15, 0), "1", 20.8333, 25.0, 20.0);
		giveBack(t6, sold, D.plusDays(3).atTime(9, 0), "1", 20.8333, 25.0, 20.0); // after the period
		// The rounding day (ROUNDING): three tickets of 12.308 with a 5% ticket discount (11.693 paid each), one of
		// S01, one of S02, one without a seller: each row keeps 11.6926, rounded alone 3 x 11.693 = 35.079, the
		// total 35.0778 = 35.078
		for (Seller s : new Seller[] { s01, s02, null }) {
			line(ticket(ROUNDING.atTime(10, 0), TransactionStatus.COMPLETED, 5.0, 11.693, null), s, "1", 10.343, 12.308);
		}
		session.getTransaction().commit();

		report = new SellerReport();
		salesReport = new SalesReportService();
		for (Object service : new Object[] { report, salesReport }) {
			Field em = service.getClass().getDeclaredField("em");
			em.setAccessible(true);
			em.set(service, session);
		}
	}

	@AfterAll
	static void close() {
		session.close();
		sessions.close();
	}

	private static Seller seller(String code, String name, boolean active) {
		Seller s = new Seller();
		s.setCode(code);
		s.setName(name);
		s.setCardNumber("VND-" + code);
		s.setActive(active);
		session.persist(s);
		return s;
	}

	private static SalesHeader ticket(LocalDateTime at, TransactionStatus status, Double discount, Double total,
			Double points) {
		SalesHeader t = new SalesHeader();
		t.setSalesNumber("T" + (++numbers));
		t.setSalesDate(at);
		t.setStatus(status);
		t.setDiscountPercentage(discount);
		t.setTotalAmount(total);
		t.setLoyaltyDeductionAmount(points);
		session.persist(t);
		return t;
	}

	private static SalesLine line(SalesHeader t, Seller s, String quantity, double ht, double ttc) {
		SalesLine l = new SalesLine();
		l.setSalesHeader(t);
		l.setItem(item);
		l.setQuantity(new BigDecimal(quantity));
		l.setUnitPrice(ht);
		l.setUnitPriceIncludingVat(ttc);
		l.setLineTotal(ht);
		l.setLineTotalIncludingVat(ttc);
		l.setSellerId(s == null ? null : s.getId());
		session.persist(l);
		return l;
	}

	private static void giveBack(SalesHeader t, SalesLine sold, LocalDateTime at, String quantity, double ht, double ttc,
			double total) {
		ReturnHeader r = new ReturnHeader();
		r.setReturnNumber("R" + (++numbers));
		r.setReturnDate(at);
		r.setOriginalSalesHeader(t);
		r.setStatus(TransactionStatus.COMPLETED);
		r.setTotalReturnAmount(total);
		session.persist(r);
		ReturnLine l = new ReturnLine();
		l.setReturnHeader(r);
		l.setOriginalSalesLine(sold);
		l.setItem(item);
		l.setQuantity(new BigDecimal(quantity));
		l.setUnitPrice(ht);
		l.setUnitPriceIncludingVat(ttc);
		l.setLineTotal(ht);
		l.setLineTotalIncludingVat(ttc);
		session.persist(l);
	}

	private static Map<String, Object> all() {
		return report.report(D, D.plusDays(1), null);
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> rows(Map<String, Object> answer) {
		return (List<Map<String, Object>>) answer.get("rows");
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> part(Map<String, Object> answer, String key) {
		return (Map<String, Object>) answer.get(key);
	}

	private static Map<String, Object> row(Map<String, Object> answer, String code) {
		return rows(answer).stream().filter(r -> code.equals(r.get("code"))).findFirst().orElse(null);
	}

	private static BigDecimal amount(String value) {
		return new BigDecimal(value);
	}

	@Test
	@DisplayName("Each seller's sales: the sales report's amounts (discount and points spread), its tickets, the basket")
	void sellers() {
		Map<String, Object> answer = all();
		Map<String, Object> sami = row(answer, "S01");
		assertEquals(2L, sami.get("tickets"));
		assertEquals(amount("3"), sami.get("quantity"));
		assertEquals(amount("38.000"), sami.get("salesTtc")); // 20 x 0.9 + 30 x 20/30
		assertEquals(amount("31.067"), sami.get("salesHt")); // 16 x 0.9 + 25 x 20/30
		assertEquals(amount("19.000"), sami.get("averageBasket"));
		assertEquals(amount("0.000"), sami.get("returnsTtc"));
		assertEquals(amount("38.000"), sami.get("netTtc"));
		assertEquals("Sami", sami.get("name"));
		assertEquals(true, sami.get("active"));
	}

	@Test
	@DisplayName("A return of the period: on the original line's seller, at what was given back, its sale before the period")
	void returns() {
		Map<String, Object> rania = row(all(), "S02");
		assertEquals(1L, rania.get("tickets")); // T1 only: T6 was sold before the period
		assertEquals(amount("9.000"), rania.get("salesTtc"));
		assertEquals(amount("1"), rania.get("returnsQuantity"));
		assertEquals(amount("20.000"), rania.get("returnsTtc")); // 25 x 20/25: the return's total, not its line
		assertEquals(amount("16.667"), rania.get("returnsHt"));
		assertEquals(amount("-11.000"), rania.get("netTtc"));
	}

	@Test
	@DisplayName("Sans vendeur, the total = the sales report's total, a ticket of two sellers counted once for each")
	void totals() {
		Map<String, Object> answer = all();
		Map<String, Object> none = part(answer, "noSeller");
		assertEquals(1L, none.get("tickets"));
		assertEquals(amount("5.000"), none.get("salesTtc"));
		Map<String, Object> total = part(answer, "total");
		double salesReportTtc = salesReport.getSalesReport(D, D.plusDays(1), "ITEM").stream()
				.mapToDouble(SalesReportRowDTO::getTotalTtc).sum();
		assertEquals(new BigDecimal(salesReportTtc).setScale(3, java.math.RoundingMode.HALF_UP), total.get("salesTtc"));
		assertEquals(amount("55.000"), total.get("salesTtc")); // 38 + 9 + 5 + 3
		BigDecimal rowsTtc = rows(answer).stream().map(r -> (BigDecimal) r.get("salesTtc"))
				.reduce((BigDecimal) none.get("salesTtc"), BigDecimal::add);
		assertEquals(total.get("salesTtc"), rowsTtc);
		assertEquals(4L, total.get("tickets")); // T1, T2, T3, T4
		long rowsTickets = rows(answer).stream().mapToLong(r -> (Long) r.get("tickets")).sum() + (Long) none.get("tickets");
		assertEquals(5L, rowsTickets); // T1 counted for Sami and for Rania
		assertEquals(amount("20.000"), total.get("returnsTtc"));
		assertEquals(amount("35.000"), total.get("netTtc"));
	}

	@Test
	@DisplayName("The rows: the active sellers and the sellers with figures, by sales; an inactive seller without any left out")
	void rowsShown() {
		assertEquals(List.of("S01", "S02", "S04"), rows(all()).stream().map(r -> r.get("code")).collect(Collectors.toList()));
		assertEquals(false, row(all(), "S04").get("active"));
		// a period without anything: the active sellers at zero, no basket
		Map<String, Object> empty = report.report(D.minusDays(100), D.minusDays(99), null);
		assertEquals(List.of("S01", "S02"), rows(empty).stream().map(r -> r.get("code")).collect(Collectors.toList()));
		assertNull(row(empty, "S01").get("averageBasket"));
		assertEquals(0L, part(empty, "total").get("tickets"));
	}

	@Test
	@DisplayName("A seller asked: that row only, no Sans vendeur row, the total still the store's")
	void oneSeller() {
		Map<String, Object> answer = report.report(D, D.plusDays(1), s02.getId());
		assertEquals(1, rows(answer).size());
		assertEquals(amount("20.000"), rows(answer).get(0).get("returnsTtc"));
		assertNull(answer.get("noSeller"));
		assertEquals(amount("55.000"), part(answer, "total").get("salesTtc"));
		assertEquals(1, rows(report.report(D, D.plusDays(1), s01.getId())).size());
	}

	@Test
	@DisplayName("A ticket discount's thousandths: the rows always add up to the total row, the total the sales report's")
	void rounding() {
		Map<String, Object> answer = report.report(ROUNDING, ROUNDING, null);
		Map<String, Object> total = part(answer, "total");
		double salesReportTtc = salesReport.getSalesReport(ROUNDING, ROUNDING, "ITEM").stream()
				.mapToDouble(SalesReportRowDTO::getTotalTtc).sum();
		assertEquals(amount("35.078"), total.get("salesTtc")); // 3 x 12.308 x 0.95 = 35.0778
		assertEquals(new BigDecimal(salesReportTtc).setScale(3, java.math.RoundingMode.HALF_UP), total.get("salesTtc"));
		for (String key : new String[] { "salesTtc", "salesHt", "netTtc", "netHt", "returnsTtc" }) {
			BigDecimal rows = rows(answer).stream().map(r -> (BigDecimal) r.get(key))
					.reduce((BigDecimal) part(answer, "noSeller").get(key), BigDecimal::add);
			assertEquals(total.get(key), rows, key);
		}
		// each row within a thousandth of its own rounding (11.693): two keep it, one gives a thousandth back
		List<BigDecimal> ttc = new java.util.ArrayList<>();
		rows(answer).stream().filter(r -> ((Long) r.get("tickets")) > 0).forEach(r -> ttc.add((BigDecimal) r.get("salesTtc")));
		ttc.add((BigDecimal) part(answer, "noSeller").get("salesTtc"));
		ttc.sort(null);
		assertEquals(List.of(amount("11.692"), amount("11.693"), amount("11.693")), ttc);
		// a seller asked: its row as in the whole report (the share made before the seller is picked out)
		Map<String, Object> sami = row(answer, "S01");
		assertEquals(sami.get("salesTtc"), rows(report.report(ROUNDING, ROUNDING, s01.getId())).get(0).get("salesTtc"));
	}

	@Test
	@DisplayName("Refusals: a period ending before it starts (400), an unknown seller (404)")
	void refusals() {
		SellerRefusal period = assertThrows(SellerRefusal.class, () -> report.report(D, D.minusDays(1), null));
		assertEquals(400, period.getStatus());
		assertEquals(SellerRefusal.REPORT_PERIOD, period.getCode());
		SellerRefusal unknown = assertThrows(SellerRefusal.class, () -> report.report(D, D, 999_999L));
		assertEquals(404, unknown.getStatus());
	}
}
