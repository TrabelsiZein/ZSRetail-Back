package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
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

import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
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
import com.digithink.zsretail.store.dto.ConventionLimitDTO;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;

/**
 * 3.6.0, conventions limits L5: the returns around option B and the limits, over the real repositories and their JPQL
 * (Hibernate over an in-memory H2 database, as ConventionUsageTest). What a return gives back: the use (option B: when
 * every counted line is returned in full), the amount (its share by quantity of each line's STORED convention amount, to
 * the month of the original sale); and a new sale after it, priced and saved within the limits (ConventionSaleLimit's
 * recount under the card's lock, the real counts).
 * <p>
 * Each test's data is written as the completing saves write it (convention_use, convention_amount), then returned the
 * way processReturn does it (the return lines saved, then ConventionUsage.returned).
 */
class ConventionReturnTest {

	private static final long CARD = 2L;
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 15, 0);
	private static SessionFactory sessions;
	private static final AtomicLong NEXT = new AtomicLong(1);

	private Session session;
	private SalesHeaderRepository headers;
	private SalesLineRepository lines;
	private ReturnHeaderRepository returnHeaders;
	private ReturnLineRepository returnLines;
	private ConventionCardRepository cards;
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
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:conventionreturn;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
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
		cards = repositories.getRepository(ConventionCardRepository.class);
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

	/** A line as the save stores it: its pieces, its TTC, its convention amount (null: a line that does not count). */
	private static final class L {
		final String quantity;
		final double ttc;
		final Double amount;

		L(String quantity, double ttc, Double amount) {
			this.quantity = quantity;
			this.ttc = ttc;
			this.amount = amount;
		}
	}

	private static L line(String quantity, double ttc, Double amount) {
		return new L(quantity, ttc, amount);
	}

	/** A sold ticket of the card, its use, its lines (in this order: lineOf(ticket, i)). */
	private SalesHeader sold(Long card, LocalDateTime completed, Boolean use, String notes, Integer table, L... ls) {
		return tx(() -> {
			SalesHeader t = new SalesHeader();
			t.setSalesNumber("T-" + NEXT.getAndIncrement());
			t.setSalesDate(completed.minusMinutes(5));
			t.setCompletedDate(completed);
			t.setStatus(TransactionStatus.COMPLETED);
			t.setConventionCardId(card);
			t.setConventionUse(use);
			t.setNotes(notes);
			t.setTableNumber(table);
			t.setCashierSession(till);
			session.persist(t);
			for (L spec : ls) {
				SalesLine l = new SalesLine();
				l.setSalesHeader(t);
				l.setItem(item);
				l.setQuantity(new BigDecimal(spec.quantity));
				l.setUnitPrice(spec.ttc);
				l.setUnitPriceIncludingVat(spec.ttc);
				l.setLineTotal(spec.ttc);
				l.setLineTotalIncludingVat(spec.ttc);
				l.setConventionAmount(spec.amount);
				session.persist(l);
			}
			return t;
		});
	}

	private SalesHeader sold(LocalDateTime completed, Boolean use, L... ls) {
		return sold(CARD, completed, use, null, null, ls);
	}

	/** The ticket's lines in the order they were written. */
	private List<SalesLine> linesOf(SalesHeader ticket) {
		return tx(() -> {
			List<SalesLine> all = new ArrayList<>(lines.findBySalesHeader(session.get(SalesHeader.class, ticket.getId())));
			all.sort((a, b) -> Long.compare(a.getId(), b.getId()));
			return all;
		});
	}

	/**
	 * A return as processReturn makes it: the return and its lines saved ({quantity} of each line given by its index),
	 * then option B over the ticket's lines and every return of it.
	 */
	private void returnLines(SalesHeader ticket, LocalDateTime date, Object... indexAndQuantity) {
		List<SalesLine> sold = linesOf(ticket);
		tx(() -> {
			SalesHeader sale = session.get(SalesHeader.class, ticket.getId());
			ReturnHeader r = new ReturnHeader();
			r.setReturnNumber("R-" + NEXT.getAndIncrement());
			r.setReturnDate(date);
			r.setOriginalSalesHeader(sale);
			r.setStatus(TransactionStatus.COMPLETED);
			session.persist(r);
			for (int i = 0; i < indexAndQuantity.length; i += 2) {
				ReturnLine rl = new ReturnLine();
				rl.setReturnHeader(r);
				rl.setOriginalSalesLine(session.get(SalesLine.class, sold.get((Integer) indexAndQuantity[i]).getId()));
				rl.setItem(item);
				rl.setQuantity(new BigDecimal((String) indexAndQuantity[i + 1]));
				rl.setUnitPrice(0.0);
				rl.setUnitPriceIncludingVat(0.0);
				rl.setLineTotal(0.0);
				rl.setLineTotalIncludingVat(0.0);
				session.persist(rl);
			}
			return null;
		});
		tx(() -> {
			SalesHeader sale = session.get(SalesHeader.class, ticket.getId());
			if (sale.getConventionUse() == null) {
				return null; // processReturn: no benefit, nothing more runs
			}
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

	// ─── 1 to 4: what a return gives back ────────────────────────────

	@Test
	@DisplayName("1. A full return in one go: the use comes back, the whole amount goes back to the month")
	void fullReturn() {
		SalesHeader t = sold(NOW.withHour(10), true, line("1", 20.0, 18.0), line("2", 14.0, 12.6));
		counts(at(NOW), 1, 1, 30.6);
		returnLines(t, NOW.withHour(11), 0, "1", 1, "2");
		assertEquals(Boolean.FALSE, useOf(t));
		counts(at(NOW), 0, 0, 0.0);
	}

	@Test
	@DisplayName("2. A partial return: the use stays, only the returned line's stored amount goes back")
	void partialReturn() {
		SalesHeader t = sold(NOW.withHour(10), true, line("1", 20.0, 18.0), line("1", 14.0, 12.6));
		returnLines(t, NOW.withHour(11), 1, "1");
		assertEquals(Boolean.TRUE, useOf(t));
		counts(at(NOW), 1, 1, 18.0);
	}

	@Test
	@DisplayName("3. Two partial returns that together close the last counted line: the use comes back at the second")
	void twoPartials() {
		SalesHeader t = sold(NOW.withHour(10), true, line("2", 20.0, 18.0), line("1", 5.0, 4.5));
		returnLines(t, NOW.withHour(11), 0, "1", 1, "1"); // line 1: 1 of 2, line 2 in full
		assertEquals(Boolean.TRUE, useOf(t), "line 1 still holds a piece");
		counts(at(NOW), 1, 1, 9.0);
		returnLines(t, NOW.withHour(12), 0, "1"); // its last piece
		assertEquals(Boolean.FALSE, useOf(t));
		counts(at(NOW), 0, 0, 0.0);
	}

	@Test
	@DisplayName("4. Convention lines and public lines: all the convention lines returned give the use back, the public"
			+ " ones staying")
	void publicLinesStay() {
		SalesHeader t = sold(NOW.withHour(10), true, line("1", 20.0, 16.0), line("3", 9.0, null), line("1", 5.0, 4.0));
		returnLines(t, NOW.withHour(11), 0, "1", 2, "1");
		assertEquals(Boolean.FALSE, useOf(t));
		counts(at(NOW), 0, 0, 0.0);
	}

	// ─── 5 to 7: how much goes back ──────────────────────────────────

	@Test
	@DisplayName("5. A capped ticket: the amount given back is the line's STORED convention amount, never its TTC")
	void cappedLine() {
		SalesHeader capped = sold(NOW.withHour(9), true, line("1", 30.0, 12.5)); // 30.000 TTC, 12.500 counted (capped)
		sold(NOW.withHour(10), true, line("1", 47.5, 47.5)); // the month at 60.000
		counts(at(NOW), 2, 2, 60.0);
		returnLines(capped, NOW.withHour(11), 0, "1");
		counts(at(NOW), 1, 1, 47.5); // 12.500 back, not 30.000
	}

	@Test
	@DisplayName("6. Quantity 3, one piece returned: a third of the stored amount; the millimes are rounded on the month"
			+ " only, the last piece taking the line to 0 (3.333 + 3.333 + 3.334 given back)")
	void thirds() {
		SalesHeader t = sold(NOW.withHour(10), true, line("3", 10.0, 10.0));
		returnLines(t, NOW.withHour(11), 0, "1");
		counts(at(NOW), 1, 1, 6.667); // 3.333 given back
		returnLines(t, NOW.withHour(12), 0, "1");
		counts(at(NOW), 1, 1, 3.333); // 3.334 given back
		returnLines(t, NOW.withHour(13), 0, "1");
		counts(at(NOW), 0, 0, 0.0); // 3.333 given back: 10.000 in all, the use back
		assertEquals(Boolean.FALSE, useOf(t));
	}

	@Test
	@DisplayName("7. A reserved ticket discount: every goods line counts (its factor in the stored amount); the use comes"
			+ " back only when every goods line is returned")
	void reservedTicketDiscount() {
		// 10 % ticket discount reserved to the convention: 20.000 and 10.000 TTC count 18.000 and 9.000; the stamp none
		SalesHeader t = sold(NOW.withHour(10), true, line("1", 20.0, 18.0), line("1", 10.0, 9.0),
				line("1", 1.0, null));
		returnLines(t, NOW.withHour(11), 0, "1");
		assertEquals(Boolean.TRUE, useOf(t), "a goods line left: the use stays");
		counts(at(NOW), 1, 1, 9.0);
		returnLines(t, NOW.withHour(12), 1, "1");
		assertEquals(Boolean.FALSE, useOf(t), "every goods line returned (the stamp is no goods line)");
		counts(at(NOW), 0, 0, 0.0);
	}

	// ─── 8 and 9: the month, the split table ─────────────────────────

	@Test
	@DisplayName("8. Sold on the last day of a month, returned the next: the original month's uses and amount change,"
			+ " today's and this month's do not")
	void nextMonthReturn() {
		LocalDateTime lastDay = LocalDateTime.of(2026, 11, 30, 23, 50);
		SalesHeader november = sold(lastDay, true, line("1", 25.0, 25.0));
		sold(NOW.withHour(9), true, line("1", 8.0, 8.0)); // December's own ticket
		counts(at(lastDay), 1, 1, 25.0);
		counts(at(NOW), 1, 1, 8.0);

		returnLines(november, NOW.withHour(10), 0, "1"); // returned on 1 December
		counts(at(lastDay), 0, 0, 0.0); // November: the use and the amount given back
		counts(at(NOW), 1, 1, 8.0); // December: unchanged (the return is no ticket of December)
	}

	@Test
	@DisplayName("9. A split table: the use comes back only when every part with a benefit is returned in full")
	void splitTable() {
		SalesHeader rest = sold(CARD, NOW.withHour(14), false, null, 3, line("1", 9.0, 9.0));
		String from = SalesHeaderService.SPLIT_FROM + rest.getSalesNumber();
		SalesHeader first = sold(CARD, NOW.withHour(12), true, from, 3, line("1", 10.0, 10.0));
		SalesHeader second = sold(CARD, NOW.withHour(13), false, from, 3, line("2", 6.0, 6.0));
		returnLines(first, NOW.withHour(15), 0, "1");
		returnLines(second, NOW.withHour(15), 0, "1"); // half of the second part
		returnLines(rest, NOW.withHour(15), 0, "1");
		assertEquals(Boolean.TRUE, useOf(first), "the second part still holds a piece");
		returnLines(second, NOW.withHour(16), 0, "1");
		assertEquals(Boolean.FALSE, useOf(first), "every part returned in full: the table's use back");
		counts(at(NOW.withHour(17)), 0, 0, 0.0);
	}

	// ─── 10: nothing new runs ────────────────────────────────────────

	@Test
	@DisplayName("10. No card, or a card with no benefit: the return runs nothing new (the use stays null); a card whose"
			+ " convention has NO limit still gives its use back (L1 counts limits or not), with no lock and no count")
	void nothingNew() {
		SalesHeader noCard = sold(null, NOW.withHour(10), null, null, null, line("1", 20.0, null));
		SalesHeader noBenefit = sold(NOW.withHour(10), null, line("1", 20.0, null));
		returnLines(noCard, NOW.withHour(11), 0, "1");
		returnLines(noBenefit, NOW.withHour(11), 0, "1");
		assertNull(useOf(noCard));
		assertNull(useOf(noBenefit));

		SalesHeader noLimit = sold(NOW.withHour(12), true, line("1", 20.0, 20.0));
		returnLines(noLimit, NOW.withHour(13), 0, "1");
		assertEquals(Boolean.FALSE, useOf(noLimit), "the use given back as for any card (one UPDATE)");
		assertNull(tx(() -> usage.limitOf(CARD, null, NOW)), "no limit: nothing counted");
		AtomicInteger locks = new AtomicInteger();
		ConventionSaleLimit save = new ConventionSaleLimit(countingLocks(locks), usage, () -> NOW);
		assertFalse(tx(() -> save.check(result(null), Arrays.asList(new ConventionSaleLimit.Line(20.0, true, 20.0)),
				1.0, () -> true, null)), "no limit: the save counts itself");
		assertEquals(0, locks.get(), "no lock");
	}

	// ─── 11: a new sale after a return ───────────────────────────────

	@Test
	@DisplayName("11. After a return that frees a use: the price is the convention's again and the save passes (no 409);"
			+ " before it, both refused")
	void newSaleAfterUseFreed() {
		ConventionResolver.Limits limits = new ConventionResolver.Limits(2, null, 60.0);
		SalesHeader first = sold(NOW.withHour(9), true, line("1", 25.0, 25.0));
		sold(NOW.withHour(10), true, line("1", 20.0, 20.0));
		ConventionLimitDTO before = tx(() -> usage.limitOf(CARD, limits, NOW));
		assertEquals(ConventionLimitDTO.USES_PER_DAY_REACHED, before.getCode(), "2/2 today: priced public");
		ConventionSaleLimit save = new ConventionSaleLimit(cards, usage, () -> NOW);
		List<ConventionSaleLimit.Line> ticket = Collections.singletonList(new ConventionSaleLimit.Line(10.0, true, 10.0));
		ConventionSaleRefusal refused = assertThrows(ConventionSaleRefusal.class,
				() -> tx(() -> save.check(result(limits), ticket, 1.0, () -> true, 15.0)));
		assertEquals(ConventionSaleLimit.USES_PER_DAY, refused.getCode());

		returnLines(first, NOW.withHour(11), 0, "1"); // full return: the use and 25.000 back
		ConventionLimitDTO after = tx(() -> usage.limitOf(CARD, limits, NOW));
		assertNull(after.getCode(), "1/2 today: the convention's price again");
		assertEquals(40.0, after.getRemaining(), 1e-9);
		tx(() -> save.check(result(limits), ticket, 1.0, () -> true, 40.0)); // no 409
	}

	@Test
	@DisplayName("11. After a partial return that frees an amount: the cap is lifted by exactly what came back and the save"
			+ " passes")
	void newSaleAfterAmountFreed() {
		ConventionResolver.Limits limits = new ConventionResolver.Limits(null, null, 60.0);
		SalesHeader big = sold(NOW.withHour(9), true, line("2", 50.0, 50.0));
		sold(NOW.withHour(10), true, line("1", 10.0, 10.0));
		assertEquals(ConventionLimitDTO.AMOUNT_PER_MONTH_REACHED, tx(() -> usage.limitOf(CARD, limits, NOW)).getCode());
		ConventionSaleLimit save = new ConventionSaleLimit(cards, usage, () -> NOW);
		List<ConventionSaleLimit.Line> ticket = Collections.singletonList(new ConventionSaleLimit.Line(20.0, true, 20.0));
		assertEquals(ConventionSaleLimit.AMOUNT, assertThrows(ConventionSaleRefusal.class,
				() -> tx(() -> save.check(result(limits), ticket, 1.0, () -> true, 0.0))).getCode());

		returnLines(big, NOW.withHour(11), 0, "1"); // 1 of 2 pieces: 25.000 back, the use stays
		assertEquals(Boolean.TRUE, useOf(big));
		ConventionLimitDTO after = tx(() -> usage.limitOf(CARD, limits, NOW));
		assertNull(after.getCode());
		assertEquals(25.0, after.getRemaining(), 1e-9);
		tx(() -> save.check(result(limits), ticket, 1.0, () -> true, 25.0)); // 20.000 within 25.000: no 409
	}

	// ─── Fixtures ────────────────────────────────────────────────────

	/** The sale check's result for the card: a convention, these limits (null: none), a reserved line. */
	private static ConventionSaleCheck.Result result(ConventionResolver.Limits limits) {
		return new ConventionSaleCheck.Result(1L, CARD, limits, Collections.singleton(70L), false);
	}

	/** A card repository that counts the locks asked (the only call the save makes on it). */
	private ConventionCardRepository countingLocks(AtomicInteger locks) {
		return (ConventionCardRepository) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { ConventionCardRepository.class }, (proxy, method, args) -> {
					if ("lockById".equals(method.getName())) {
						locks.incrementAndGet();
						return java.util.Optional.empty();
					}
					return method.invoke(cards, args);
				});
	}
}
