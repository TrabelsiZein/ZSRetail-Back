package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import javax.persistence.Entity;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;

/**
 * 3.6.0, conventions limits L1: ConventionUsage over the real repositories and their JPQL (Hibernate over an in-memory
 * H2 database, no Spring context, core's entities): a card's uses of the day and the month and its amount of the month
 * (sold tickets only, by completedDate, the calendar month's boundaries), the returns giving their share back to the
 * month of the original sale, and option B (the return that closes a ticket's last counted line gives its use back; a
 * split table's use once all its parts are returned).
 */
class ConventionUsageTest {

	private static final long CARD = 2L;
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 15, 0);
	private static SessionFactory sessions;
	private static final AtomicLong NEXT = new AtomicLong(1);

	private Session session;
	private SalesHeaderRepository headers;
	private SalesLineRepository lines;
	private ReturnHeaderRepository returnHeaders;
	private ReturnLineRepository returnLines;
	private ConventionUsage usage;
	private CashierSession till;
	private Item item;

	@BeforeAll
	static void database() {
		Configuration configuration = new Configuration();
		ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
		scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		for (String base : new String[] { "com.digithink.zsretail.core.model",
				"com.digithink.zsretail.core.convention.model" }) {
			for (BeanDefinition entity : scan.findCandidateComponents(base)) {
				try {
					configuration.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
				} catch (ClassNotFoundException e) {
					throw new IllegalStateException(e);
				}
			}
		}
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:conventionusage;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	@BeforeEach
	void open() {
		session = sessions.openSession();
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(session);
		headers = repositories.getRepository(SalesHeaderRepository.class);
		lines = repositories.getRepository(SalesLineRepository.class);
		returnHeaders = repositories.getRepository(ReturnHeaderRepository.class);
		returnLines = repositories.getRepository(ReturnLineRepository.class);
		usage = new ConventionUsage(headers, lines, returnHeaders, returnLines);
		tx(() -> {
			for (String entity : new String[] { "ReturnLine", "ReturnHeader", "SalesLine", "SalesHeader", "CashierSession",
					"UserAccount", "Item" }) {
				session.createQuery("delete from " + entity).executeUpdate();
			}
			UserAccount cashier = new UserAccount();
			cashier.setUsername("cashier");
			cashier.setPassword("x");
			session.persist(cashier);
			till = new CashierSession();
			till.setSessionNumber("S-1");
			till.setCashier(cashier);
			till.setOpenedAt(NOW.minusDays(40));
			till.setOpeningCash(0.0);
			session.persist(till);
			item = new Item();
			item.setItemCode("PEINT");
			item.setName("Peinture");
			session.persist(item);
			return null;
		});
	}

	@AfterEach
	void closeSession() {
		session.close();
	}

	private <T> T tx(Supplier<T> work) {
		session.beginTransaction();
		try {
			T result = work.get();
			session.getTransaction().commit();
			return result;
		} catch (RuntimeException e) {
			session.getTransaction().rollback();
			throw e;
		} finally {
			session.clear();
		}
	}

	// ─── The data, as the completing saves write it ──────────────────

	/** A ticket of a card, its use, one line of 2 pieces per amount (null: a line not counted, 10.000 TTC). */
	private SalesHeader ticket(Long card, TransactionStatus status, LocalDateTime completed, Boolean use,
			Double... amounts) {
		return ticket(card, status, completed, use, null, null, amounts);
	}

	private SalesHeader ticket(Long card, TransactionStatus status, LocalDateTime completed, Boolean use, String notes,
			Integer table, Double... amounts) {
		return tx(() -> {
			SalesHeader t = new SalesHeader();
			t.setSalesNumber("T-" + NEXT.getAndIncrement());
			t.setSalesDate(completed.minusMinutes(5));
			t.setCompletedDate(completed);
			t.setStatus(status);
			t.setConventionCardId(card);
			t.setConventionUse(use);
			t.setNotes(notes);
			t.setTableNumber(table);
			t.setCashierSession(till);
			session.persist(t);
			for (Double amount : amounts) {
				SalesLine l = new SalesLine();
				l.setSalesHeader(t);
				l.setItem(item);
				l.setQuantity(new BigDecimal("2"));
				double ttc = amount == null ? 10.0 : amount;
				l.setUnitPrice(ttc / 2);
				l.setUnitPriceIncludingVat(ttc / 2);
				l.setLineTotal(ttc);
				l.setLineTotalIncludingVat(ttc);
				l.setConventionAmount(amount);
				session.persist(l);
			}
			return t;
		});
	}

	private SalesHeader sold(LocalDateTime completed, Boolean use, Double... amounts) {
		return ticket(CARD, TransactionStatus.COMPLETED, completed, use, amounts);
	}

	/** A return of {@code quantity} pieces of each line of the ticket that counts (its convention amount). */
	private void returnOf(SalesHeader ticket, String quantity, LocalDateTime date) {
		tx(() -> {
			SalesHeader sale = session.get(SalesHeader.class, ticket.getId());
			ReturnHeader r = new ReturnHeader();
			r.setReturnNumber("R-" + NEXT.getAndIncrement());
			r.setReturnDate(date);
			r.setOriginalSalesHeader(sale);
			r.setStatus(TransactionStatus.COMPLETED);
			session.persist(r);
			for (SalesLine sold : lines.findBySalesHeader(sale)) {
				if (sold.getConventionAmount() == null) {
					continue;
				}
				ReturnLine rl = new ReturnLine();
				rl.setReturnHeader(r);
				rl.setOriginalSalesLine(sold);
				rl.setItem(item);
				rl.setQuantity(new BigDecimal(quantity));
				rl.setUnitPrice(0.0);
				rl.setUnitPriceIncludingVat(0.0);
				rl.setLineTotal(0.0);
				rl.setLineTotalIncludingVat(0.0);
				session.persist(rl);
			}
			return null;
		});
	}

	/** Option B as processReturn calls it, the return already saved: the ticket's lines and what its returns took. */
	private void givenBack(SalesHeader ticket) {
		tx(() -> {
			SalesHeader sale = session.get(SalesHeader.class, ticket.getId());
			ReturnHeaderService.Returned returned = ReturnHeaderService.Returned
					.of(returnHeaders.findAllByOriginalSalesHeader(sale), returnLines);
			usage.returned(sale, lines.findBySalesHeader(sale), returned::quantity);
			return null;
		});
	}

	private Boolean useOf(SalesHeader ticket) {
		return tx(() -> session.get(SalesHeader.class, ticket.getId()).getConventionUse());
	}

	private ConventionUsage.Usage at(LocalDateTime now) {
		return tx(() -> usage.of(CARD, now));
	}

	private static void counts(ConventionUsage.Usage u, long today, long month, double amount) {
		assertEquals(today, u.usesToday, "uses today: " + u);
		assertEquals(month, u.usesThisMonth, "uses this month: " + u);
		assertEquals(amount, u.amountThisMonth, 1e-9, "amount this month: " + u);
	}

	// ─── The counts ──────────────────────────────────────────────────

	@Test
	@DisplayName("Uses of the day and the month, the amount of the month: only the card's sold tickets of this month; a"
			+ " part that is not the use counts its amount, not a use")
	void counts() {
		sold(NOW.withHour(10), true, 10.0, 5.0, null); // today: a use, 15.000 counted, a public line
		sold(NOW.withHour(11), true, 20.0); // today
		sold(NOW.withDayOfMonth(3), true, 7.0); // this month
		sold(NOW.withHour(12), false, 4.0); // a later part of a split table: its amount, not a use
		sold(NOW.withHour(13), null, (Double) null); // the card, no benefit
		ticket(CARD, TransactionStatus.PENDING, NOW.withHour(9), null, 100.0); // held
		ticket(CARD, TransactionStatus.CANCELLED, NOW.withHour(9), true, 50.0); // cancelled
		ticket(3L, TransactionStatus.COMPLETED, NOW.withHour(9), true, 99.0); // another card
		ticket(null, TransactionStatus.COMPLETED, NOW.withHour(9), null, (Double) null); // no card
		sold(LocalDateTime.of(2026, 10, 31, 23, 59, 59), true, 30.0); // last month
		counts(at(NOW), 2, 3, 46.0);
	}

	@Test
	@DisplayName("A card with no ticket: 0, 0, 0")
	void nothing() {
		counts(at(NOW), 0, 0, 0.0);
	}

	@Test
	@DisplayName("The month's boundary: 30 Nov 23:59:59 is November's, 1 Dec 00:00 December's (day and month)")
	void monthBoundary() {
		sold(LocalDateTime.of(2026, 11, 30, 23, 59, 59), true, 10.0);
		sold(LocalDateTime.of(2026, 12, 1, 0, 0, 0), true, 20.0);
		counts(at(LocalDateTime.of(2026, 11, 30, 23, 59, 59)), 1, 1, 10.0);
		counts(at(LocalDateTime.of(2026, 12, 1, 0, 0, 1)), 1, 1, 20.0);
		counts(at(LocalDateTime.of(2026, 12, 1, 18, 0)), 1, 1, 20.0);
		counts(at(LocalDateTime.of(2026, 11, 29, 8, 0)), 0, 1, 10.0);
	}

	@Test
	@DisplayName("A return gives its share back to the month of the original sale (a November sale returned in December:"
			+ " November lowers, December does not); a partial return gives no use back")
	void returnToTheOriginalMonth() {
		SalesHeader november = sold(LocalDateTime.of(2026, 11, 20, 10, 0), true, 30.0); // 2 pieces
		SalesHeader december = sold(LocalDateTime.of(2026, 12, 2, 10, 0), true, 8.0);
		returnOf(november, "1", LocalDateTime.of(2026, 12, 3, 9, 0));
		givenBack(november);
		counts(at(LocalDateTime.of(2026, 11, 30, 12, 0)), 0, 1, 15.0);
		counts(at(LocalDateTime.of(2026, 12, 5, 12, 0)), 0, 1, 8.0);
		assertEquals(Boolean.TRUE, useOf(november), "a partial return: the use stays");

		returnOf(november, "1", LocalDateTime.of(2026, 12, 4, 9, 0)); // the last piece
		givenBack(november);
		counts(at(LocalDateTime.of(2026, 11, 30, 12, 0)), 0, 0, 0.0);
		assertEquals(Boolean.FALSE, useOf(november), "option B: the full return gives the use back");
		assertEquals(Boolean.TRUE, useOf(december));
	}

	@Test
	@DisplayName("Option B: the use comes back only when every counted line is returned in full (a public line left"
			+ " unreturned does not matter)")
	void optionB() {
		SalesHeader t = sold(NOW.withHour(10), true, 12.0, 6.0, null);
		tx(() -> {
			SalesHeader sale = session.get(SalesHeader.class, t.getId());
			SalesLine first = lines.findBySalesHeader(sale).stream().filter(l -> Double.valueOf(12.0).equals(l.getConventionAmount()))
					.findFirst().get();
			// one counted line returned in full, the other not
			usage.returned(sale, lines.findBySalesHeader(sale),
					id -> id.equals(first.getId()) ? new BigDecimal("2") : BigDecimal.ZERO);
			return null;
		});
		assertEquals(Boolean.TRUE, useOf(t));
		counts(at(NOW), 1, 1, 18.0);
		returnOf(t, "2", NOW.withHour(12)); // both counted lines, in full
		givenBack(t);
		assertEquals(Boolean.FALSE, useOf(t));
		counts(at(NOW), 0, 0, 0.0);
	}

	@Test
	@DisplayName("A split table (two parts and the rest, one use on the first part): its use comes back only once all"
			+ " three are returned in full, whichever is returned last")
	void splitTable() {
		SalesHeader rest = ticket(CARD, TransactionStatus.COMPLETED, NOW.withHour(14), false, null, 3, 9.0);
		String from = SalesHeaderService.SPLIT_FROM + rest.getSalesNumber();
		SalesHeader first = ticket(CARD, TransactionStatus.COMPLETED, NOW.withHour(12), true, from, 3, 10.0);
		SalesHeader second = ticket(CARD, TransactionStatus.COMPLETED, NOW.withHour(13), false, from, 3, 5.0);
		counts(at(NOW.withHour(15)), 1, 1, 24.0);

		returnOf(first, "2", NOW.withHour(15));
		givenBack(first);
		assertEquals(Boolean.TRUE, useOf(first), "the second part and the rest still hold their lines");
		returnOf(rest, "2", NOW.withHour(15));
		givenBack(rest);
		assertEquals(Boolean.TRUE, useOf(first), "the second part still holds its line");
		returnOf(second, "2", NOW.withHour(16));
		givenBack(second);
		assertEquals(Boolean.FALSE, useOf(first), "the last part returned: the table's use back");
		assertEquals(Boolean.FALSE, useOf(second));
		assertEquals(Boolean.FALSE, useOf(rest));
		counts(at(NOW.withHour(17)), 0, 0, 0.0);
	}

	@Test
	@DisplayName("A part's partial return: what it took back is its share of the line (5 of 10 for 1 of 2 pieces)")
	void kept() {
		assertEquals(10.0, ConventionUsage.kept(10.0, new BigDecimal("2"), BigDecimal.ZERO));
		assertEquals(5.0, ConventionUsage.kept(10.0, new BigDecimal("2"), BigDecimal.ONE), 1e-12);
		assertEquals(0.0, ConventionUsage.kept(10.0, new BigDecimal("2"), new BigDecimal("2")));
		assertEquals(7.5, ConventionUsage.kept(10.0, new BigDecimal("0.4"), new BigDecimal("0.1")), 1e-12, "decimals");
	}
}
