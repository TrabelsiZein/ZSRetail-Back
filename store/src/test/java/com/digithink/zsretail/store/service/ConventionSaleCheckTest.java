package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.SaleFixture.line;
import static com.digithink.zsretail.store.service.SaleFixture.promoted;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;

/**
 * 3.6.0, conventions step 2, part B3: ConventionSaleCheck through the real sale save (SaleFixture), at its four entry
 * points (sale, held ticket saved, updated, paid) and the split payment. Every rule and code: a reserved line or ticket
 * discount without a card, with another convention's card, with a card of its convention; a card unknown, blocked, of
 * a convention suspended, not started or ended, also on a ticket with nothing reserved; a held ticket paid or saved
 * again after its convention ended; the module off (a card ignored, a reserved promotion refused); what the ticket and
 * its lines keep; nothing written on a refusal; the cost (no query without a card and a promotion, one card query).
 */
class ConventionSaleCheckTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

	private final Map<String, ConventionCard> cards = new HashMap<>();
	private final Map<Long, ConventionCard> cardsById = new HashMap<>();
	private final Map<Long, Convention> conventions = new HashMap<>();
	private final Map<String, Integer> checkCalls = new HashMap<>();
	private boolean enabled = true;
	private LocalDate today = TODAY;

	private SaleFixture f;
	private Item a;
	private Item b;
	private Convention ms;

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		a = f.item("A", 11.9);
		b = f.item("B", 23.8);
		f.promotion(70, "PUBLIC10");
		f.promotion(71, "MS10").setConventionId(1L);
		f.promotion(72, "BX20").setConventionId(5L);
		f.promotion(73, "MS-TICKET").setConventionId(1L);
		ms = convention(1, "MIN-SANTE", ConventionStatus.ACTIVE, TODAY.minusDays(10), TODAY.plusDays(30));
		convention(5, "BANQUE-X", ConventionStatus.ACTIVE, TODAY.minusDays(10), null);
		convention(4, "SUSPENDUE", ConventionStatus.SUSPENDED, TODAY.minusDays(10), null);
		convention(2, "A-VENIR", ConventionStatus.ACTIVE, TODAY.plusDays(3), null);
		convention(3, "FINIE", ConventionStatus.ACTIVE, TODAY.minusDays(60), TODAY.minusDays(1));
		card(901, "MS-0001", 1, ConventionCardStatus.ACTIVE);
		card(902, "MS-0002", 1, ConventionCardStatus.BLOCKED);
		card(903, "BX-0001", 5, ConventionCardStatus.ACTIVE);
		card(904, "SU-0001", 4, ConventionCardStatus.ACTIVE);
		card(905, "AV-0001", 2, ConventionCardStatus.ACTIVE);
		card(906, "FI-0001", 3, ConventionCardStatus.ACTIVE);
		set(f.sales, SalesHeaderService.class, "conventionSaleCheck", new ConventionSaleCheck(resolver(), checkPromotions()));
	}

	// ─── Nothing reserved, no card: as before, no query ─────────────

	@Test
	@DisplayName("No card, no promotion: no query of the check; a public promotion: its own read only, no card query")
	void noCardNoQuery() throws Exception {
		SalesHeader sale = f.sales.processCompleteSale(f.request(line(a, "1"), line(b, "2")), f.cashier);
		assertTrue(checkCalls.isEmpty(), "no call: " + checkCalls);
		assertNull(sale.getConventionId());
		assertNull(sale.getConventionCardId());
		assertTrue(f.linesOf(sale).stream().allMatch(l -> l.getConventionId() == null));
		f.sales.processCompleteSale(f.request(promoted(a, "1", 70, 10), promoted(b, "1", 70, 10)), f.cashier);
		assertEquals(1, checkCalls.get("promotion.findById").intValue(), "one distinct promotion, read once");
		assertNull(checkCalls.get("card"), "no card query");
	}

	// ─── A reserved line or ticket discount ─────────────────────────

	@Test
	@DisplayName("A reserved line without a card: CONVENTION_SALE_CARD_REQUIRED (409, its convention), nothing written")
	void reservedWithoutCard() {
		ConventionSaleRefusal refused = assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.processCompleteSale(f.request(promoted(a, "1", 71, 10)), f.cashier));
		assertEquals(ConventionSaleCheck.CARD_REQUIRED, refused.getCode());
		assertEquals("MIN-SANTE", refused.getParams().get("conventionCode"));
		assertEquals(409, ConventionSaleRefusal.STATUS);
		assertTrue(f.headers.isEmpty() && f.savedLines.isEmpty(), "nothing written");
		assertTrue(f.stock.movements.isEmpty());
	}

	@Test
	@DisplayName("A reserved ticket discount without a card: CONVENTION_SALE_CARD_REQUIRED")
	void reservedTicketDiscountWithoutCard() {
		ProcessSaleRequestDTO r = f.request(line(a, "1"));
		r.setDiscountSource("PROMOTION");
		r.setPromotionId(73L);
		r.setDiscountPercentage(8.0);
		assertEquals(ConventionSaleCheck.CARD_REQUIRED,
				assertThrows(ConventionSaleRefusal.class, () -> f.sales.processCompleteSale(r, f.cashier)).getCode());
		r.setConventionCardNumber("MS-0001");
		SalesHeader sale = assertSaved(r);
		assertEquals(1L, sale.getConventionId());
	}

	@Test
	@DisplayName("A card of its convention: saved; the ticket keeps the card and its convention, the reserved line its convention")
	void reservedWithItsCard() throws Exception {
		ProcessSaleRequestDTO r = f.request(promoted(a, "1", 71, 10), promoted(b, "1", 70, 10), line(a, "2"));
		r.setConventionCardNumber(" ms-0001 ");
		SalesHeader sale = assertSaved(r);
		assertEquals(1L, sale.getConventionId());
		assertEquals(901L, sale.getConventionCardId());
		List<SalesLine> lines = f.linesOf(sale);
		assertEquals(1L, lines.get(0).getConventionId());
		assertNull(lines.get(1).getConventionId(), "the public promotion's line");
		assertNull(lines.get(2).getConventionId());
		assertEquals(1, checkCalls.get("card").intValue(), "one card query");
	}

	@Test
	@DisplayName("Another convention's card: CONVENTION_SALE_WRONG_CONVENTION (the promotion's and the card's conventions)")
	void wrongConvention() {
		ProcessSaleRequestDTO r = f.request(promoted(a, "1", 71, 10));
		r.setConventionCardNumber("BX-0001");
		ConventionSaleRefusal refused = assertThrows(ConventionSaleRefusal.class, () -> f.sales.processCompleteSale(r, f.cashier));
		assertEquals(ConventionSaleCheck.WRONG_CONVENTION, refused.getCode());
		assertEquals("MIN-SANTE", refused.getParams().get("conventionCode"));
		assertEquals("BANQUE-X", refused.getParams().get("cardConventionCode"));
		ProcessSaleRequestDTO two = f.request(promoted(a, "1", 71, 10), promoted(b, "1", 72, 20));
		two.setConventionCardNumber("MS-0001");
		assertEquals(ConventionSaleCheck.WRONG_CONVENTION,
				assertThrows(ConventionSaleRefusal.class, () -> f.sales.processCompleteSale(two, f.cashier)).getCode(),
				"two conventions on one ticket: one card cannot serve both");
	}

	// ─── A card on the ticket ───────────────────────────────────────

	@Test
	@DisplayName("A card must be valid even with nothing reserved: unknown, blocked, suspended, not started, ended")
	void cardRefusals() {
		assertCard("NOPE-1", ConventionSaleCheck.CARD_UNKNOWN, null);
		ConventionSaleRefusal blocked = assertCard("MS-0002", ConventionSaleCheck.CARD_BLOCKED, null);
		assertEquals("MIN-SANTE", blocked.getParams().get("conventionCode"));
		assertCard("SU-0001", ConventionSaleCheck.NOT_IN_FORCE, "SUSPENDED");
		assertEquals(TODAY.plusDays(3).toString(),
				assertCard("AV-0001", ConventionSaleCheck.NOT_IN_FORCE, "UPCOMING").getParams().get("startDate"));
		assertEquals(TODAY.minusDays(1).toString(),
				assertCard("FI-0001", ConventionSaleCheck.NOT_IN_FORCE, "EXPIRED").getParams().get("endDate"));
		assertTrue(f.headers.isEmpty(), "nothing written");
	}

	@Test
	@DisplayName("A valid card with nothing reserved: saved, the card kept on the ticket")
	void validCardNothingReserved() {
		ProcessSaleRequestDTO r = f.request(line(a, "1"));
		r.setConventionCardNumber("MS-0001");
		SalesHeader sale = assertSaved(r);
		assertEquals(901L, sale.getConventionCardId());
		assertEquals(1L, sale.getConventionId());
	}

	// ─── The module off ─────────────────────────────────────────────

	@Test
	@DisplayName("Module off: a card is ignored (no query, not stored); a reserved promotion is refused for want of a card")
	void moduleOff() {
		enabled = false;
		ProcessSaleRequestDTO r = f.request(line(a, "1"));
		r.setConventionCardNumber("MS-0002"); // blocked: not even read
		SalesHeader sale = assertSaved(r);
		assertNull(sale.getConventionCardId());
		assertNull(checkCalls.get("card"), "no card query");
		ProcessSaleRequestDTO reserved = f.request(promoted(a, "1", 71, 10));
		reserved.setConventionCardNumber("MS-0001");
		assertEquals(ConventionSaleCheck.CARD_REQUIRED,
				assertThrows(ConventionSaleRefusal.class, () -> f.sales.processCompleteSale(reserved, f.cashier)).getCode());
	}

	// ─── The held ticket ────────────────────────────────────────────

	@Test
	@DisplayName("Held: saved, updated and paid with the card; each entry point refuses without it")
	void heldEntryPoints() throws Exception {
		ProcessSaleRequestDTO withCard = f.request(promoted(a, "1", 71, 10));
		withCard.setConventionCardNumber("MS-0001");
		ProcessSaleRequestDTO noCard = f.request(promoted(a, "1", 71, 10));
		assertEquals(ConventionSaleCheck.CARD_REQUIRED,
				assertThrows(ConventionSaleRefusal.class, () -> f.sales.savePendingSale(noCard, f.cashier)).getCode());
		SalesHeader held = f.sales.savePendingSale(withCard, f.cashier);
		assertEquals(901L, held.getConventionCardId());
		assertEquals(1L, f.linesOf(held).get(0).getConventionId());
		assertEquals(ConventionSaleCheck.CARD_REQUIRED, assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.updatePendingSale(held.getId(), noCard, f.cashier)).getCode());
		f.sales.updatePendingSale(held.getId(), withCard, f.cashier);
		assertEquals(ConventionSaleCheck.CARD_REQUIRED, assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.completePendingSale(held.getId(), noCard, f.cashier)).getCode());
		assertEquals(TransactionStatus.PENDING, held.getStatus(), "still held after the refusal");
		SalesHeader paid = f.sales.completePendingSale(held.getId(), withCard, f.cashier);
		assertEquals(TransactionStatus.COMPLETED, paid.getStatus());
		assertEquals(901L, paid.getConventionCardId());
	}

	@Test
	@DisplayName("Held while in force, paid (or saved again) after the convention ended or was suspended: refused")
	void heldThenEnded() throws Exception {
		ProcessSaleRequestDTO withCard = f.request(promoted(a, "1", 71, 10));
		withCard.setConventionCardNumber("MS-0001");
		SalesHeader held = f.sales.savePendingSale(withCard, f.cashier);
		today = TODAY.plusDays(31); // the convention ended on TODAY + 30
		assertEquals("EXPIRED", assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.completePendingSale(held.getId(), withCard, f.cashier)).getParams().get("state"));
		assertEquals(ConventionSaleCheck.NOT_IN_FORCE, assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.updatePendingSale(held.getId(), withCard, f.cashier)).getCode());
		today = TODAY;
		ms.setStatus(ConventionStatus.SUSPENDED);
		assertEquals("SUSPENDED", assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.completePendingSale(held.getId(), withCard, f.cashier)).getParams().get("state"));
		ms.setStatus(ConventionStatus.ACTIVE);
		assertEquals(TransactionStatus.COMPLETED, f.sales.completePendingSale(held.getId(), withCard, f.cashier).getStatus());
	}

	// ─── The split payment ──────────────────────────────────────────

	@Test
	@DisplayName("Split: the lines paid against the held card at the split; the card and the conventions copied; refusals")
	void split() throws Exception {
		ProcessSaleRequestDTO withCard = f.request(promoted(a, "1", 71, 10), line(b, "1"));
		withCard.setConventionCardNumber("MS-0001");
		SalesHeader held = f.sales.savePendingSale(withCard, f.cashier);
		List<SalesLine> lines = f.linesOf(held);
		SalesHeader publicPart = f.sales.splitAndPay(held.getId(), f.split(held, lines.get(1)), f.cashier);
		assertEquals(901L, publicPart.getConventionCardId(), "the card copied (valid at the split)");
		assertNull(f.linesOf(publicPart).get(0).getConventionId());

		ms.setStatus(ConventionStatus.SUSPENDED);
		assertEquals(ConventionSaleCheck.NOT_IN_FORCE, assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.splitAndPay(held.getId(), f.split(held, lines.get(0)), f.cashier)).getCode());
		ms.setStatus(ConventionStatus.ACTIVE);
		enabled = false;
		assertEquals(ConventionSaleCheck.CARD_REQUIRED, assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.splitAndPay(held.getId(), f.split(held, lines.get(0)), f.cashier)).getCode(),
				"module off: the card ignored, the reserved line refused");
		enabled = true;
		SalesHeader reservedPart = f.sales.splitAndPay(held.getId(), f.split(held, lines.get(0)), f.cashier);
		assertEquals(1L, reservedPart.getConventionId());
		assertEquals(1L, f.linesOf(reservedPart).get(0).getConventionId());
	}

	// ─── Speed ──────────────────────────────────────────────────────

	@Test
	@DisplayName("Speed: a 20-line sale saved, without a card against with a card and two reserved lines (in memory; store B's in the report)")
	void speed() throws Exception {
		Item[] items = new Item[20];
		for (int i = 0; i < 20; i++) {
			items[i] = f.item("S" + i, 10 + i);
		}
		java.util.function.Function<Boolean, ProcessSaleRequestDTO> sale = card -> {
			ProcessSaleRequestDTO.SaleLineDTO[] lines = new ProcessSaleRequestDTO.SaleLineDTO[20];
			for (int i = 0; i < 20; i++) {
				lines[i] = card && i < 2 ? promoted(items[i], "1", 71, 10) : line(items[i], String.valueOf(1 + i % 2));
			}
			ProcessSaleRequestDTO r = f.request(lines);
			if (card) {
				r.setConventionCardNumber("MS-0001");
			}
			return r;
		};
		for (int i = 0; i < 200; i++) { // warm up
			f.sales.processCompleteSale(sale.apply(false), f.cashier);
			f.sales.processCompleteSale(sale.apply(true), f.cashier);
		}
		long without = timeSales(sale, false);
		long with = timeSales(sale, true);
		System.out.printf("B3 speed (in memory, 500 sales of 20 lines): without a card %d ms, with a card %d ms%n", without, with);
		assertEquals(1L, f.sales.processCompleteSale(sale.apply(true), f.cashier).getConventionId());
	}

	private long timeSales(java.util.function.Function<Boolean, ProcessSaleRequestDTO> sale, boolean card) throws Exception {
		long start = System.nanoTime();
		for (int i = 0; i < 500; i++) {
			f.sales.processCompleteSale(sale.apply(card), f.cashier);
		}
		return (System.nanoTime() - start) / 1_000_000;
	}

	// ─── Helpers ────────────────────────────────────────────────────

	private SalesHeader assertSaved(ProcessSaleRequestDTO r) {
		try {
			return f.sales.processCompleteSale(r, f.cashier);
		} catch (Exception e) {
			throw new AssertionError(e);
		}
	}

	private ConventionSaleRefusal assertCard(String card, String code, String state) {
		ProcessSaleRequestDTO r = f.request(line(a, "1"));
		r.setConventionCardNumber(card);
		ConventionSaleRefusal refused = assertThrows(ConventionSaleRefusal.class, () -> f.sales.processCompleteSale(r, f.cashier));
		assertEquals(code, refused.getCode(), card);
		String masked = com.digithink.zsretail.core.convention.ConventionNumbers.masked(card);
		assertEquals(masked, refused.getParams().get("cardNumber"), "C6b: the card partly hidden");
		assertTrue(refused.getMessage().contains(masked), refused.getMessage());
		assertFalse(String.valueOf(refused.body()).contains(card), "C6b: never the whole number: " + refused.body());
		if (state != null) {
			assertEquals(state, refused.getParams().get("state"), card);
		}
		return refused;
	}

	private Convention convention(long id, String code, ConventionStatus status, LocalDate start, LocalDate end) {
		Convention c = new Convention();
		c.setId(id);
		c.setCode(code);
		c.setName("Convention " + code);
		c.setStatus(status);
		c.setStartDate(start);
		c.setEndDate(end);
		conventions.put(id, c);
		return c;
	}

	private void card(long id, String number, long conventionId, ConventionCardStatus status) {
		ConventionCard card = new ConventionCard();
		card.setId(id);
		card.setCardNumber(number);
		card.setStatus(status);
		card.setConvention(conventions.get(conventionId));
		cards.put(number, card);
		cardsById.put(id, card);
	}

	/** The check's own promotion reads, counted (in the application: the save's reads, already loaded). */
	private PromotionRepository checkPromotions() {
		return proxy(PromotionRepository.class, (m, a) -> {
			if (!"findById".equals(m)) {
				return UNHANDLED;
			}
			checkCalls.merge("promotion.findById", 1, Integer::sum);
			return Optional.ofNullable(f.promotions.get(a[0]));
		});
	}

	private ConventionResolver resolver() {
		ConventionCardRepository cardRepository = proxy(ConventionCardRepository.class, (m, a) -> {
			switch (m) {
				case "findWithConventionByCardNumber":
					checkCalls.merge("card", 1, Integer::sum);
					return Optional.ofNullable(cards.get(a[0]));
				case "findById":
					checkCalls.merge("card", 1, Integer::sum);
					return Optional.ofNullable(cardsById.get(a[0]));
				default:
					return UNHANDLED;
			}
		});
		ConventionRepository conventionRepository = proxy(ConventionRepository.class, (m, a) ->
				"findById".equals(m) ? Optional.ofNullable(conventions.get(a[0])) : UNHANDLED);
		return new ConventionResolver(cardRepository, conventionRepository, () -> enabled, () -> today);
	}
}
