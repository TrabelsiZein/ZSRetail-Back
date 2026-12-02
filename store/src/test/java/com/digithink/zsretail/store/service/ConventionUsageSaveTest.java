package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.SaleFixture.line;
import static com.digithink.zsretail.store.service.SaleFixture.promoted;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;

/**
 * 3.6.0, conventions limits L1: what the completing saves write for a ticket with a card, through the real sale save
 * (SaleFixture, with the real ConventionSaleCheck and ConventionUsage): sales_line.convention_amount (the line's TTC
 * after the ticket discount; every goods line with a reserved ticket discount; null elsewhere) and
 * sales_header.convention_use (true; false for a later part of a split table and what is left of it; null without a
 * benefit and on a held ticket). A ticket without a card writes nothing and makes no call more.
 */
class ConventionUsageSaveTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);
	private static final String CARD = "MS-0001";
	private static final long CARD_ID = 901L;

	private SaleFixture f;
	private Item a;
	private Item b;
	private Item c;

	@BeforeEach
	void setUp() {
		f = fixture();
		a = f.item("A", 11.9);
		b = f.item("B", 23.8);
		c = f.item("C", 5.95);
	}

	/** A fixture with the promotions (40 reserved to MIN-SANTE, 16 public, 73 a reserved ticket offer) and the card. */
	private static SaleFixture fixture() {
		SaleFixture f = new SaleFixture();
		f.promotion(40, "MS-PEINT10").setConventionId(1L);
		f.promotion(16, "PUB5");
		f.promotion(73, "MS-TICKET8").setConventionId(1L);
		set(f.sales, SalesHeaderService.class, "conventionSaleCheck", new ConventionSaleCheck(resolver(),
				proxy(PromotionRepository.class, (m, x) -> "findById".equals(m)
						? Optional.ofNullable(f.promotions.get(x[0])) : UNHANDLED)));
		return f;
	}

	private ProcessSaleRequestDTO withCard(ProcessSaleRequestDTO request) {
		request.setConventionCardNumber(CARD);
		return request;
	}

	private SalesLine lineOf(SalesHeader ticket, Item item) {
		return f.linesOf(ticket).stream().filter(l -> l.getItem() == item).findFirst().get();
	}

	/** The ticket discount on the request as the till sends it: its amount, its percentage, its source and promotion. */
	private static ProcessSaleRequestDTO ticketDiscount(ProcessSaleRequestDTO r, String source, Long promotionId,
			Double percentage, double amount) {
		r.setDiscountSource(source);
		r.setPromotionId(promotionId);
		r.setDiscountPercentage(percentage);
		r.setDiscountAmount(amount);
		r.setTotalAmount(r.getTotalAmount() - amount);
		r.setPaidAmount(r.getTotalAmount());
		r.getPayments().get(0).setAmount(r.getTotalAmount());
		return r;
	}

	// ─── A sale ──────────────────────────────────────────────────────

	@Test
	@DisplayName("A sale with the card: the convention line counts its TTC, the public lines nothing; the ticket is a use")
	void conventionLine() throws Exception {
		SalesHeader sale = f.sales.processCompleteSale(withCard(f.request(promoted(a, "2", 40, 10), promoted(b, "1", 16, 5),
				line(c, "1"))), f.cashier);
		assertEquals(21.42, lineOf(sale, a).getConventionAmount(), 1e-9, "23.800 at 10 %");
		assertNull(lineOf(sale, b).getConventionAmount(), "a public promotion: not counted");
		assertNull(lineOf(sale, c).getConventionAmount());
		assertEquals(Boolean.TRUE, sale.getConventionUse());
		assertEquals(1L, lineOf(sale, a).getConventionId());
	}

	@Test
	@DisplayName("A public ticket discount of 5 %: the convention line counts what it pays after it (21.420 x 0.95)")
	void afterAPercentageTicketDiscount() throws Exception {
		ProcessSaleRequestDTO r = withCard(f.request(promoted(a, "2", 40, 10), line(b, "1")));
		ticketDiscount(r, "PROMOTION", 16L, 5.0, (21.42 + 23.8) * 0.05);
		SalesHeader sale = f.sales.processCompleteSale(r, f.cashier);
		assertEquals(20.349, lineOf(sale, a).getConventionAmount(), 1e-9);
		assertNull(lineOf(sale, b).getConventionAmount());
		assertEquals(Boolean.TRUE, sale.getConventionUse());
	}

	@Test
	@DisplayName("A manual ticket discount of 4.522 TND (no percentage): the factor is the amount over the goods")
	void afterAnAmountTicketDiscount() throws Exception {
		ProcessSaleRequestDTO r = withCard(f.request(promoted(a, "2", 40, 10), line(b, "1"))); // goods 45.220
		ticketDiscount(r, "MANUAL", null, null, 4.522); // 10 %
		SalesHeader sale = f.sales.processCompleteSale(r, f.cashier);
		assertEquals(19.278, lineOf(sale, a).getConventionAmount(), 1e-9, "21.420 x 0.9");
	}

	@Test
	@DisplayName("A reserved ticket discount (MS-TICKET8, 8 %) on public lines: a use, every goods line counts after it")
	void reservedTicketDiscount() throws Exception {
		ProcessSaleRequestDTO r = withCard(f.request(promoted(b, "1", 16, 5), line(c, "2"))); // 22.610 + 11.900
		ticketDiscount(r, "PROMOTION", 73L, 8.0, (22.61 + 11.9) * 0.08);
		SalesHeader sale = f.sales.processCompleteSale(r, f.cashier);
		assertEquals(Boolean.TRUE, sale.getConventionUse());
		assertEquals(20.801, lineOf(sale, b).getConventionAmount(), 1e-9, "22.610 x 0.92");
		assertEquals(10.948, lineOf(sale, c).getConventionAmount(), 1e-9, "11.900 x 0.92");
		assertNull(lineOf(sale, b).getConventionId(), "the line itself stays public");
	}

	@Test
	@DisplayName("The card on a ticket with no convention benefit (public lines, a public ticket discount): no use, nothing counted")
	void cardWithoutBenefit() throws Exception {
		ProcessSaleRequestDTO r = withCard(f.request(promoted(b, "1", 16, 5), line(c, "1")));
		ticketDiscount(r, "PROMOTION", 16L, 5.0, (22.61 + 5.95) * 0.05);
		SalesHeader sale = f.sales.processCompleteSale(r, f.cashier);
		assertEquals(CARD_ID, sale.getConventionCardId(), "the card is kept on the ticket");
		assertNull(sale.getConventionUse());
		f.linesOf(sale).forEach(l -> assertNull(l.getConventionAmount()));
	}

	@Test
	@DisplayName("No card: nothing written, and the save makes exactly the calls it makes without ConventionUsage")
	void noCardNoCallMore() throws Exception {
		Supplier<ProcessSaleRequestDTO> request = () -> {
			ProcessSaleRequestDTO r = f.request(promoted(b, "1", 16, 5), line(c, "1"));
			return ticketDiscount(r, "PROMOTION", 16L, 5.0, 1.428);
		};
		SalesHeader sale = f.sales.processCompleteSale(request.get(), f.cashier);
		assertNull(sale.getConventionUse());
		assertNull(sale.getConventionCardId());
		f.linesOf(sale).forEach(l -> assertNull(l.getConventionAmount()));
		List<String> withUsage = f.headerCalls;

		SaleFixture without = fixture();
		set(without.sales, SalesHeaderService.class, "conventionUsage", null);
		Item b2 = without.item("B", 23.8);
		Item c2 = without.item("C", 5.95);
		ProcessSaleRequestDTO r = without.request(promoted(b2, "1", 16, 5), line(c2, "1"));
		without.sales.processCompleteSale(ticketDiscount(r, "PROMOTION", 16L, 5.0, 1.428), without.cashier);
		assertEquals(without.headerCalls, withUsage, "the same calls, in the same order");
		assertEquals(without.promotionCalls, f.promotionCalls);
	}

	// ─── Held, then paid ─────────────────────────────────────────────

	@Test
	@DisplayName("A held ticket writes nothing; paid, its lines and its use are written")
	void heldThenPaid() throws Exception {
		SalesHeader held = f.sales.savePendingSale(withCard(f.request(promoted(a, "2", 40, 10), line(c, "1"))), f.cashier);
		assertNull(held.getConventionUse());
		f.linesOf(held).forEach(l -> assertNull(l.getConventionAmount()));
		SalesHeader paid = f.sales.completePendingSale(held.getId(),
				withCard(f.request(promoted(a, "2", 40, 10), line(c, "1"))), f.cashier);
		assertEquals(Boolean.TRUE, paid.getConventionUse());
		assertEquals(21.42, lineOf(paid, a).getConventionAmount(), 1e-9);
		assertNull(lineOf(paid, c).getConventionAmount());
		assertFalse(f.headerCalls.contains("existsByCashierSessionAndNotesAndConventionUse"), "not a table: no query");
	}

	// ─── A split table: one use ──────────────────────────────────────

	@Test
	@DisplayName("A table with the card, two parts paid apart and the rest: the first part is the use, the others false,"
			+ " every convention line counted")
	void splitTableOneUse() throws Exception {
		ProcessSaleRequestDTO table = withCard(f.request(promoted(a, "2", 40, 10), promoted(b, "1", 40, 10),
				promoted(c, "2", 40, 10)));
		table.setTableNumber(3);
		SalesHeader ticket = f.sales.savePendingSale(table, f.cashier);
		SalesHeader first = f.sales.splitAndPay(ticket.getId(), f.split(ticket, lineOf(ticket, a)), f.cashier);
		SalesHeader second = f.sales.splitAndPay(ticket.getId(), f.split(ticket, lineOf(ticket, b)), f.cashier);
		assertEquals(Boolean.TRUE, first.getConventionUse());
		assertEquals(Boolean.FALSE, second.getConventionUse(), "the table's use is the first part's");
		assertEquals(21.42, lineOf(first, a).getConventionAmount(), 1e-9);
		assertEquals(21.42, lineOf(second, b).getConventionAmount(), 1e-9);

		ProcessSaleRequestDTO rest = withCard(f.request(promoted(c, "2", 40, 10)));
		rest.setTableNumber(3);
		SalesHeader paid = f.sales.completePendingSale(ticket.getId(), rest, f.cashier);
		assertEquals(Boolean.FALSE, paid.getConventionUse(), "what is left of the table: not a second use");
		assertEquals(10.71, lineOf(paid, c).getConventionAmount(), 1e-9);
	}

	@Test
	@DisplayName("A table whose first part has only public lines: the use goes to the first part with a benefit")
	void splitFirstPartPublic() throws Exception {
		ProcessSaleRequestDTO table = withCard(f.request(line(a, "1"), promoted(b, "1", 40, 10)));
		table.setTableNumber(4);
		SalesHeader ticket = f.sales.savePendingSale(table, f.cashier);
		SalesHeader first = f.sales.splitAndPay(ticket.getId(), f.split(ticket, lineOf(ticket, a)), f.cashier);
		assertNull(first.getConventionUse());
		ProcessSaleRequestDTO rest = withCard(f.request(promoted(b, "1", 40, 10)));
		rest.setTableNumber(4);
		SalesHeader paid = f.sales.completePendingSale(ticket.getId(), rest, f.cashier);
		assertEquals(Boolean.TRUE, paid.getConventionUse());
	}

	@Test
	@DisplayName("The pure rules: the factor (percentage first, else amount over goods, else 1), a reserved ticket"
			+ " discount needs a reserved promotion and a discount")
	void rules() {
		SalesHeader t = new SalesHeader();
		assertEquals(1.0, ConventionUsage.ticketFactor(t, 100));
		t.setDiscountAmount(10.0);
		assertEquals(0.9, ConventionUsage.ticketFactor(t, 100), 1e-12);
		assertEquals(1.0, ConventionUsage.ticketFactor(t, 0), "no goods: 1");
		t.setDiscountPercentage(8.0);
		assertEquals(0.92, ConventionUsage.ticketFactor(t, 100), 1e-12, "the stored percentage wins (the returns' rule)");
		t.setDiscountSource("PROMOTION");
		assertFalse(ConventionUsage.reservedTicketDiscount(t), "no promotion");
		t.setPromotion(f.promotions.get(16L));
		assertFalse(ConventionUsage.reservedTicketDiscount(t), "a public one");
		t.setPromotion(f.promotions.get(73L));
		assertTrue(ConventionUsage.reservedTicketDiscount(t));
		t.setDiscountAmount(0.0);
		t.setDiscountPercentage(null);
		assertFalse(ConventionUsage.reservedTicketDiscount(t), "no discount given");
	}

	// ─── The card (MS-0001 of MIN-SANTE, in force) ───────────────────

	private static ConventionResolver resolver() {
		Convention ms = new Convention();
		ms.setId(1L);
		ms.setCode("MIN-SANTE");
		ms.setName("Convention MIN-SANTE");
		ms.setStatus(ConventionStatus.ACTIVE);
		ms.setStartDate(TODAY.minusDays(10));
		ConventionCard card = new ConventionCard();
		card.setId(CARD_ID);
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(ms);
		ConventionCardRepository cards = proxy(ConventionCardRepository.class, (m, x) -> {
			switch (m) {
				case "findWithConventionByCardNumber":
					return CARD.equals(x[0]) ? Optional.of(card) : Optional.empty();
				case "findById":
					return CARD_ID == (Long) x[0] ? Optional.of(card) : Optional.empty();
				default:
					return UNHANDLED;
			}
		});
		ConventionRepository conventions = proxy(ConventionRepository.class, (m, x) ->
				"findById".equals(m) ? (1L == (Long) x[0] ? Optional.of(ms) : Optional.empty()) : UNHANDLED);
		return new ConventionResolver(cards, conventions, () -> true, () -> TODAY);
	}

	// ─── 3.6.0, step 6, U2: the early push asked by the completing save ─────

	/**
	 * An early push whose convention has a limit and whose plan fails (the scheduler throws), on the fixture's save: the
	 * runSoon calls made are counted.
	 */
	private static java.util.concurrent.atomic.AtomicInteger failingEarlyPush(SaleFixture fixture) {
		Convention limited = new Convention();
		limited.setId(1L);
		limited.setMaxUsesPerDay(2);
		ConventionRepository conventions = proxy(ConventionRepository.class,
				(m, x) -> "findById".equals(m) ? Optional.of(limited) : UNHANDLED);
		java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
		com.digithink.zsretail.store.holink.scheduler.LinkJobScheduler scheduler = org.mockito.Mockito
				.mock(com.digithink.zsretail.store.holink.scheduler.LinkJobScheduler.class, call -> {
					if ("runSoon".equals(call.getMethod().getName())) {
						asked.incrementAndGet();
						throw new IllegalStateException("head office down, scheduler stopped");
					}
					return null;
				});
		com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus link =
				new com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus();
		link.record(com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult.online("2026-11-29T10:00:00+01:00"),
				java.time.LocalDateTime.now());
		org.springframework.beans.factory.support.StaticListableBeanFactory beans =
				new org.springframework.beans.factory.support.StaticListableBeanFactory();
		beans.addBean("scheduler", scheduler);
		beans.addBean("push", org.mockito.Mockito.mock(com.digithink.zsretail.store.holink.scheduler.SalesPushJob.class));
		beans.addBean("link", link);
		set(fixture.sales, SalesHeaderService.class, "conventionEarlyPush",
				new com.digithink.zsretail.store.holink.service.ConventionEarlyPush(conventions,
						beans.getBeanProvider(com.digithink.zsretail.store.holink.scheduler.LinkJobScheduler.class),
						beans.getBeanProvider(com.digithink.zsretail.store.holink.scheduler.SalesPushJob.class),
						beans.getBeanProvider(com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus.class)));
		return asked;
	}

	@Test
	@DisplayName("U2: a sale counting toward a limited convention asks one early push; its failure never reaches the"
			+ " sale (saved, counted, no exception); no card or a card without a benefit asks nothing")
	void earlyPushFailureNeverReachesTheSale() throws Exception {
		java.util.concurrent.atomic.AtomicInteger asked = failingEarlyPush(f);
		SalesHeader sale = f.sales.processCompleteSale(withCard(f.request(promoted(a, "2", 40, 10), line(c, "1"))),
				f.cashier);
		assertEquals(Boolean.TRUE, sale.getConventionUse(), "saved and counted");
		assertEquals(21.42, lineOf(sale, a).getConventionAmount(), 1e-9);
		assertEquals(1, asked.get(), "asked once, and it failed");

		f.sales.processCompleteSale(f.request(promoted(b, "1", 16, 5), line(c, "1")), f.cashier); // no card
		ProcessSaleRequestDTO noBenefit = withCard(f.request(promoted(b, "1", 16, 5), line(c, "1")));
		f.sales.processCompleteSale(noBenefit, f.cashier);
		assertEquals(1, asked.get(), "no card, no benefit: nothing asked");
	}
}
