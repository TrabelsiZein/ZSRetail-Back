package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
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

import com.digithink.zsretail.core.dto.report.PromotionReportRowDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;

/**
 * 3.11.0 (ZEN, docs/modules/promotion.md, "Remise supplémentaire", B4): the promotions report on H2 made by Hibernate. The
 * same tickets on two days, the second day's lines with the part of their extra kept: every total is the same, only "dont
 * remise supplémentaire" (totalExtraDiscount) differs.
 */
class PromotionReportExtraTest {

	private static final LocalDate WITHOUT = LocalDate.of(2027, 1, 24);
	private static final LocalDate WITH = WITHOUT.plusDays(1);

	private static SessionFactory sessions;
	private static Session session;
	private static SalesReportService report;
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
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:promotionreportextra;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
		session = sessions.openSession();
		session.beginTransaction();
		item = new Item();
		item.setItemCode("A");
		item.setName("Alpha");
		item.setType(ItemType.PRODUCT);
		session.persist(item);
		Promotion half = promotion("P50");
		Promotion fixed = promotion("F30");
		Promotion cart = promotion("CART10");
		for (LocalDate day : new LocalDate[] { WITHOUT, WITH }) {
			boolean extra = day == WITH;
			SalesHeader t1 = ticket(day, TransactionStatus.COMPLETED, 96.0);
			line(t1, half, 60.0, 60.0, 40.0, extra ? 10.0 : null);
			line(t1, fixed, null, 44.0, 56.0, extra ? 14.0 : null);
			SalesHeader t2 = ticket(day, TransactionStatus.COMPLETED, 80.0);
			t2.setPromotion(cart);
			t2.setDiscountAmount(10.0);
			line(t2, half, 60.0, 135.0, 90.0, extra ? 22.5 : null);
			line(ticket(day, TransactionStatus.PENDING, 40.0), half, 60.0, 60.0, 40.0, 10.0); // held: not in the report
		}
		session.getTransaction().commit();
		report = new SalesReportService();
		Field em = SalesReportService.class.getDeclaredField("em");
		em.setAccessible(true);
		em.set(report, session);
	}

	@AfterAll
	static void close() {
		session.close();
		sessions.close();
	}

	@Test
	@DisplayName("The totals are the same with and without an extra; its part apart, 0 without one and for a ticket discount")
	void totals() {
		assertEquals("[P50 2 195.0 325.0 | 0.0, F30 1 44.0 100.0 | 0.0, CART10 1 10.0 90.0 | 0.0]", rows(WITHOUT, WITHOUT));
		assertEquals("[P50 2 195.0 325.0 | 32.5, F30 1 44.0 100.0 | 14.0, CART10 1 10.0 90.0 | 0.0]", rows(WITH, WITH));
		assertEquals("[P50 4 390.0 650.0 | 32.5, F30 2 88.0 200.0 | 14.0, CART10 2 20.0 180.0 | 0.0]", rows(WITHOUT, WITH));
	}

	/** The report of one day whose tickets are written here. */
	private static LocalDate day(int plus) {
		return WITH.plusDays(plus);
	}

	@Test
	@DisplayName("3.12.0: the free pieces under their promotion, at their value VAT included: \"2+1\", \"buy A, get B free\" beside B's own"
			+ " promotion, two free pieces; each ticket once")
	void freePieces() {
		session.beginTransaction();
		Promotion two = promotion("2PLUS1");
		Promotion gift = promotion("GIFT");
		Promotion ten = promotion("P10");
		SalesHeader t1 = ticket(day(1), TransactionStatus.COMPLETED, 200.0);
		line(t1, two, null, 0.0, 200.0, null); // the paid pieces, full price
		line(t1, two, 100.0, 100.0, 0.0, null); // the free one
		SalesHeader t2 = ticket(day(1), TransactionStatus.COMPLETED, 90.0);
		line(t2, ten, 10.0, 10.0, 90.0, null); // B, its paid pieces at a promotion of their own
		line(t2, gift, 100.0, 200.0, 0.0, null); // B, two free pieces of the offer
		line(ticket(day(1), TransactionStatus.PENDING, 0.0), gift, 100.0, 100.0, 0.0, null);
		session.getTransaction().commit();
		assertEquals("[GIFT 1 200.0 200.0 | 0.0, 2PLUS1 1 100.0 300.0 | 0.0, P10 1 10.0 100.0 | 0.0]", rows(day(1), day(1)));
	}

	@Test
	@DisplayName("3.12.0: B with its own promotion, all its pieces free under another offer (a paid line of quantity 0 beside the free"
			+ " line): the offer counts one ticket, B's own promotion is not in the report")
	void allPiecesFree() {
		session.beginTransaction();
		Promotion offer = promotion("OFFER");
		Promotion own = promotion("OWN20");
		SalesHeader t = ticket(day(5), TransactionStatus.COMPLETED, 100.0);
		line(t, null, null, 0.0, 100.0, null); // A, bought
		line(t, own, 20.0, 0.0, 0.0, null).setQuantity(BigDecimal.ZERO); // B, no piece to pay
		line(t, offer, 100.0, 100.0, 0.0, null); // B, its free piece
		session.getTransaction().commit();
		assertEquals("[OFFER 1 100.0 100.0 | 0.0]", rows(day(5), day(5)));
	}

	@Test
	@DisplayName("3.12.0: a ticket promotion's turnover leaves the fiscal stamp out: 999, not 1,000; the discount as it is")
	void stamp() {
		session.beginTransaction();
		Item stamp = new Item();
		stamp.setItemCode("TAX_STAMP");
		stamp.setName("Timbre fiscal");
		stamp.setType(ItemType.PRODUCT);
		session.persist(stamp);
		Promotion cart = promotion("CART100");
		for (int i = 0; i < 2; i++) {
			SalesHeader t = ticket(day(2 + i), TransactionStatus.COMPLETED, 900.0);
			t.setPromotion(cart);
			t.setDiscountAmount(100.0);
			line(t, null, null, 0.0, 999.0, null);
			if (i == 0) {
				line(t, null, null, 0.0, 1.0, null, stamp);
			}
		}
		session.getTransaction().commit();
		assertEquals("[CART100 1 100.0 999.0 | 0.0]", rows(day(2), day(2)));
		assertEquals("[CART100 1 100.0 1000.0 | 0.0]", rows(day(3), day(3)), "a ticket without a stamp");
	}

	@Test
	@DisplayName("3.12.0: a progressive promotion and a linked offer say their kind, for a clear name; any other promotion none")
	void kinds() {
		session.beginTransaction();
		Promotion prog = promotion("PROG");
		prog.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		prog.setBenefitType(PromotionBenefitType.PROGRESSIVE_DISCOUNT);
		Promotion linked = promotion("LINKED");
		linked.setPromotionType(PromotionType.LINKED_OFFER);
		linked.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		Promotion from3 = promotion("FROM3");
		from3.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		SalesHeader t = ticket(day(4), TransactionStatus.COMPLETED, 100.0);
		line(t, prog, null, 30.0, 70.0, null);
		line(t, linked, 100.0, 20.0, 0.0, null);
		line(t, from3, 10.0, 10.0, 90.0, null);
		Promotion cart = promotion("CART5");
		t.setPromotion(cart);
		t.setDiscountAmount(5.0);
		session.getTransaction().commit();
		assertEquals("[PROG QUANTITY_PROMOTION PROGRESSIVE, LINKED LINKED_OFFER LINKED, FROM3 QUANTITY_PROMOTION null,"
				+ " CART5 SIMPLE_DISCOUNT null]", report.getPromotionReport(day(4), day(4)).stream().map(r -> r.getPromotionCode() + " "
						+ r.getPromotionType() + " " + r.getPromotionKind()).collect(Collectors.toList()).toString());
	}

	private static String rows(LocalDate from, LocalDate to) {
		List<PromotionReportRowDTO> rows = report.getPromotionReport(from, to);
		return rows.stream().map(r -> r.getPromotionCode() + " " + r.getNbTickets() + " " + r.getTotalDiscount() + " "
				+ r.getRevenueInfluenced() + " | " + r.getTotalExtraDiscount()).collect(Collectors.toList()).toString();
	}

	private static Promotion promotion(String code) {
		Promotion p = new Promotion();
		p.setCode(code);
		p.setName(code);
		p.setPromotionType(PromotionType.SIMPLE_DISCOUNT);
		p.setScope(PromotionScope.ITEM_FAMILY);
		p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setStartDate(WITHOUT.minusDays(20));
		session.persist(p);
		return p;
	}

	private static SalesHeader ticket(LocalDate day, TransactionStatus status, double total) {
		SalesHeader t = new SalesHeader();
		t.setSalesNumber("T" + (++numbers));
		t.setSalesDate(day.atTime(10, 0));
		t.setStatus(status);
		t.setTotalAmount(total);
		session.persist(t);
		return t;
	}

	private static SalesLine line(SalesHeader t, Promotion p, Double percentage, double discount, double ttc, Double extra) {
		return line(t, p, percentage, discount, ttc, extra, item);
	}

	private static SalesLine line(SalesHeader t, Promotion p, Double percentage, double discount, double ttc, Double extra, Item item) {
		SalesLine l = new SalesLine();
		l.setSalesHeader(t);
		l.setItem(item);
		l.setQuantity(BigDecimal.ONE);
		l.setUnitPrice(100.0);
		l.setUnitPriceIncludingVat(100.0);
		l.setLineTotal(ttc);
		l.setLineTotalIncludingVat(ttc);
		l.setDiscountPercentage(percentage);
		l.setDiscountAmount(discount);
		l.setDiscountSource("PROMOTION");
		l.setPromotion(p);
		l.setPromotionExtraPercentage(extra == null ? null : 20.0);
		l.setPromotionExtraAmount(extra);
		session.persist(l);
		return l;
	}
}
