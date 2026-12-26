package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.SaleFixture.line;
import static com.digithink.zsretail.store.service.SaleFixture.promoted;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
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
 * 3.6.0, conventions limits L3: the completing saves recount a card with a configured limit under its lock
 * (ConventionSaleLimit), through the real save (SaleFixture, the real sale check), the card's counts scripted. Refused
 * (409, nothing written) when a uses limit is now reached or the lines count more than is left now; a sent amount
 * outside 0..its TTC or on a public line refused 400; a return since the price (more left) never a refusal; the sent
 * amounts stored; none sent: the save's own (L1) checked and stored. No limit: no lock, no count; no card: no call;
 * a held ticket saved: no lock. A split table: the first part is the use, a later part checked on the amount only.
 * Item A 11.900 TTC: two at 10 % (40, reserved to MIN-SANTE) are 21.420.
 */
class ConventionSaleLimitSaveTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);
	private static final String CARD = "MS-0001";

	private SaleFixture f;
	private Convention ms;
	private ConventionLimitsPriceTest.ScriptedUsage usage;
	private final List<String> cardCalls = new ArrayList<>();
	private Item a;
	private Item c;

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		f.promotion(40, "MS-PEINT10").setConventionId(1L);
		f.promotion(16, "PUB5");
		ms = new Convention();
		ms.setId(1L);
		ms.setCode("MIN-SANTE");
		ms.setName("Convention MIN-SANTE");
		ms.setStatus(ConventionStatus.ACTIVE);
		ms.setStartDate(TODAY.minusDays(10));
		ConventionCard card = new ConventionCard();
		card.setId(901L);
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(ms);
		ConventionCardRepository cards = proxy(ConventionCardRepository.class, (m, x) -> {
			cardCalls.add(m);
			switch (m) {
				case "findWithConventionByCardNumber":
					return CARD.equals(x[0]) ? Optional.of(card) : Optional.empty();
				case "findById":
				case "lockById":
					return 901L == (Long) x[0] ? Optional.of(card) : Optional.empty();
				default:
					return UNHANDLED;
			}
		});
		ConventionResolver resolver = new ConventionResolver(cards, proxy(ConventionRepository.class, (m, x) ->
				"findById".equals(m) ? Optional.of(ms) : UNHANDLED), () -> true, () -> TODAY);
		set(f.sales, SalesHeaderService.class, "conventionSaleCheck", new ConventionSaleCheck(resolver,
				proxy(PromotionRepository.class, (m, x) -> "findById".equals(m) ? Optional.ofNullable(f.promotions.get(x[0]))
						: UNHANDLED)));
		usage = new ConventionLimitsPriceTest.ScriptedUsage();
		set(f.sales, SalesHeaderService.class, "conventionSaleLimit",
				new ConventionSaleLimit(cards, usage, () -> LocalDateTime.of(2026, 11, 29, 15, 0)));
		a = f.item("A", 11.9);
		c = f.item("C", 5.95);
	}

	private void limits(Integer perDay, Integer perMonth, Double amount) {
		ms.setMaxUsesPerDay(perDay);
		ms.setMaxUsesPerMonth(perMonth);
		ms.setMaxAmountPerMonth(amount);
	}

	/** A sale with the card: A x2 at the convention's 10 % (21.420, its sent amount), C public. */
	private ProcessSaleRequestDTO sale(Double sentA, Double remaining) {
		ProcessSaleRequestDTO.SaleLineDTO conv = promoted(a, "2", 40, 10);
		conv.setConventionAmount(sentA);
		ProcessSaleRequestDTO r = f.request(conv, line(c, "1"));
		r.setConventionCardNumber(CARD);
		r.setConventionRemaining(remaining);
		return r;
	}

	private SalesLine lineOf(SalesHeader ticket, Item item) {
		return f.linesOf(ticket).stream().filter(l -> l.getItem() == item).findFirst().get();
	}

	private ConventionSaleRefusal refused(ProcessSaleRequestDTO request) {
		int headers = f.headers.size();
		int lines = f.savedLines.size();
		ConventionSaleRefusal refusal = assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.processCompleteSale(request, f.cashier));
		assertEquals(headers, f.headers.size(), "nothing written: no header");
		assertEquals(lines, f.savedLines.size(), "nothing written: no line");
		return refusal;
	}

	private long locks() {
		return cardCalls.stream().filter("lockById"::equals).count();
	}

	// ─── As before: no limit, no card, a held ticket ─────────────────

	@Test
	@DisplayName("A card whose convention has no limit: no lock, no count; the save's own amounts (L1), the sent one ignored")
	void noLimitNoLock() throws Exception {
		SalesHeader sale = f.sales.processCompleteSale(sale(5.0, null), f.cashier);
		assertEquals(0, locks());
		assertEquals(0, usage.calls);
		assertEquals(21.42, lineOf(sale, a).getConventionAmount(), 1e-9, "L1's figure, not the till's 5.000");
		assertEquals(Boolean.TRUE, sale.getConventionUse());
	}

	@Test
	@DisplayName("No card (limits configured): no call to the card repository nor to the counts")
	void noCardNoCall() throws Exception {
		limits(1, 1, 1.0);
		ProcessSaleRequestDTO r = f.request(promoted(a, "2", 16, 5), line(c, "1"));
		f.sales.processCompleteSale(r, f.cashier);
		assertTrue(cardCalls.isEmpty(), cardCalls.toString());
		assertEquals(0, usage.calls);
	}

	@Test
	@DisplayName("A held ticket saved with the card and a limit: no lock, no count")
	void heldTicketNoLock() throws Exception {
		limits(1, null, 100.0);
		f.sales.savePendingSale(sale(21.42, 100.0), f.cashier);
		assertEquals(0, locks());
		assertEquals(0, usage.calls);
	}

	@Test
	@DisplayName("The card and public lines only (no benefit), limits configured: no lock, no count, not a use")
	void noBenefitNoLock() throws Exception {
		limits(1, null, 100.0);
		ProcessSaleRequestDTO r = f.request(promoted(a, "2", 16, 5), line(c, "1"));
		r.setConventionCardNumber(CARD);
		SalesHeader sale = f.sales.processCompleteSale(r, f.cashier);
		assertEquals(0, locks());
		assertNull(sale.getConventionUse());
	}

	// ─── The recount ─────────────────────────────────────────────────

	@Test
	@DisplayName("Within the limits: one lock, one count, the sent amount stored, the ticket a use")
	void sentAmountStored() throws Exception {
		limits(3, 20, 100.0);
		usage.usesToday = 1;
		usage.amountThisMonth = 40.0;
		SalesHeader sale = f.sales.processCompleteSale(sale(7.5, 60.0), f.cashier);
		assertEquals(1, locks());
		assertEquals(1, usage.calls);
		assertEquals(7.5, lineOf(sale, a).getConventionAmount(), 1e-9, "the till's amount (its cap), not L1's 21.420");
		assertNull(lineOf(sale, c).getConventionAmount());
		assertEquals(Boolean.TRUE, sale.getConventionUse());
	}

	@Test
	@DisplayName("3.12.0: a line under a linked offer (a gift at a percentage) whose other pieces have the convention's price: kept under the"
			+ " convention, its amount stored, the ticket a use; more than is left now: refused; without the convention's price: nothing")
	void giftLineAtTheConventionsPrice() throws Exception {
		limits(null, null, 100.0);
		com.digithink.zsretail.core.model.Promotion offer = f.promotion(50, "GIFT");
		offer.setPromotionType(com.digithink.zsretail.core.model.enumeration.PromotionType.LINKED_OFFER);
		Long[] convention = { 1L };
		PromotionCalculationService pricing = new PromotionCalculationService() {
			@Override
			public com.digithink.zsretail.store.dto.CartCalculateResponseDTO calculateCartPromotion(Double total,
					List<com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO> cart, List<String> codes, Long customerId,
					String card, Long memberId) {
				com.digithink.zsretail.store.dto.CartCalculateResponseDTO now = new com.digithink.zsretail.store.dto.CartCalculateResponseDTO();
				now.setLineResults(new ArrayList<>());
				cart.forEach(item -> {
					com.digithink.zsretail.store.dto.PriceCalculateResponseDTO answer = new com.digithink.zsretail.store.dto.PriceCalculateResponseDTO();
					answer.setItemId(item.getItemId());
					if (item.getItemId().equals(a.getId())) {
						answer.setDiscountPercentage(30.0);
						answer.setPromotionId(50L);
						answer.setConventionId(convention[0]);
					}
					now.getLineResults().add(answer);
				});
				return now;
			}
		};
		PromotionRepository promotions = proxy(PromotionRepository.class,
				(m, x) -> "findById".equals(m) ? Optional.ofNullable(f.promotions.get(x[0])) : UNHANDLED);
		set(f.sales, SalesHeaderService.class, "memberSaleCheck", new MemberSaleCheck(promotions, null, pricing, null));
		ProcessSaleRequestDTO.SaleLineDTO gift = promoted(a, "2", 50, 30);
		gift.setConventionAmount(16.66);
		ProcessSaleRequestDTO r = f.request(gift, line(c, "1"));
		r.setConventionCardNumber(CARD);
		r.setConventionRemaining(100.0);
		SalesHeader sale = f.sales.processCompleteSale(r, f.cashier);
		assertEquals(1L, lineOf(sale, a).getConventionId());
		assertEquals(16.66, lineOf(sale, a).getConventionAmount(), 1e-9);
		assertNull(lineOf(sale, c).getConventionId());
		assertEquals(Boolean.TRUE, sale.getConventionUse());
		usage.amountThisMonth = 90.0;
		assertEquals(409, refused(r).status());
		usage.amountThisMonth = 0.0;
		convention[0] = null;
		gift.setConventionAmount(null);
		SalesHeader without = f.sales.processCompleteSale(r, f.cashier);
		assertNull(lineOf(without, a).getConventionId());
		assertNull(without.getConventionUse());
	}

	@Test
	@DisplayName("3.12.0: a line under a \"buy A, get B\" with the amount the cart said for the convention's price of its other pieces: kept under the"
			+ " convention, with or without a limit; without that amount: a public line")
	void buyGetLineAtTheConventionsPrice() throws Exception {
		com.digithink.zsretail.core.model.Promotion offer = f.promotion(51, "A->B");
		offer.setGetItem(a);
		ProcessSaleRequestDTO.SaleLineDTO gift = promoted(a, "2", 51, 30);
		gift.setConventionAmount(16.66);
		ProcessSaleRequestDTO r = f.request(gift, line(c, "1"));
		r.setConventionCardNumber(CARD);
		SalesHeader sale = f.sales.processCompleteSale(r, f.cashier);
		assertEquals(1L, lineOf(sale, a).getConventionId());
		assertEquals(16.66, lineOf(sale, a).getConventionAmount(), 1e-9);
		assertNull(lineOf(sale, c).getConventionId());
		assertEquals(Boolean.TRUE, sale.getConventionUse());
		limits(null, null, 100.0);
		r.setConventionRemaining(100.0);
		assertEquals(16.66, lineOf(f.sales.processCompleteSale(r, f.cashier), a).getConventionAmount(), 1e-9);
		usage.amountThisMonth = 90.0;
		assertEquals(409, refused(r).status());
		gift.setConventionAmount(null);
		gift.setGiftLineConventionId(null);
		assertNull(lineOf(f.sales.processCompleteSale(r, f.cashier), a).getConventionId());
	}

	@Test
	@DisplayName("The uses of the day reached between the price and the save: 409 USES_PER_DAY, max and used, nothing written")
	void usesPerDayReachedAtSave() throws Exception {
		limits(2, null, 100.0);
		usage.usesToday = 2;
		usage.amountThisMonth = 10.0;
		ConventionSaleRefusal r = refused(sale(21.42, 90.0));
		assertEquals(ConventionSaleLimit.USES_PER_DAY, r.getCode());
		assertEquals(409, r.status());
		assertEquals(2, r.getParams().get("max"));
		assertEquals(2L, r.getParams().get("used"));
		assertEquals(90.0, r.getParams().get("remaining"));
		assertEquals(90.0, r.getParams().get("remainingWhenPriced"));
	}

	@Test
	@DisplayName("The uses of the month reached at the save: 409 USES_PER_MONTH")
	void usesPerMonthReachedAtSave() {
		limits(null, 5, null);
		usage.usesThisMonth = 5;
		assertEquals(ConventionSaleLimit.USES_PER_MONTH, refused(sale(21.42, null)).getCode());
	}

	@Test
	@DisplayName("Another till used the card meanwhile: 21.420 sent, 15.000 left now (21.420 when priced): 409 AMOUNT with"
			+ " max, used, remaining, remainingWhenPriced, amount")
	void amountAboveWhatIsLeft() {
		limits(null, null, 100.0);
		usage.amountThisMonth = 85.0;
		ConventionSaleRefusal r = refused(sale(21.42, 21.42));
		assertEquals(ConventionSaleLimit.AMOUNT, r.getCode());
		assertEquals(409, r.status());
		assertEquals(100.0, r.getParams().get("max"));
		assertEquals(85.0, r.getParams().get("used"));
		assertEquals(15.0, r.getParams().get("remaining"));
		assertEquals(21.42, r.getParams().get("remainingWhenPriced"));
		assertEquals(21.42, r.getParams().get("amount"));
	}

	@Test
	@DisplayName("One millime of tolerance: 15.001 sent with 15.000 left passes, 15.002 is refused")
	void toleranceOfOneMillime() throws Exception {
		limits(null, null, 100.0);
		usage.amountThisMonth = 85.0;
		f.sales.processCompleteSale(sale(15.001, 15.0), f.cashier);
		assertEquals(ConventionSaleLimit.AMOUNT, refused(sale(15.002, 15.0)).getCode());
	}

	@Test
	@DisplayName("A return since the price (more left now than when priced): never a refusal, the sent amount stored")
	void returnInBetween() throws Exception {
		limits(null, null, 100.0);
		usage.amountThisMonth = 50.0; // priced with 10.000 left, a return since: 50.000 left
		SalesHeader sale = f.sales.processCompleteSale(sale(10.0, 10.0), f.cashier);
		assertEquals(10.0, lineOf(sale, a).getConventionAmount(), 1e-9);
	}

	@Test
	@DisplayName("A sent amount outside 0..the line's TTC, or on a public line: 400 AMOUNT_INVALID, before the lock, nothing"
			+ " written")
	void amountOutOfRange() throws Exception {
		limits(null, null, 100.0);
		ConventionSaleRefusal below = refused(sale(-0.5, 100.0));
		assertEquals(ConventionSaleLimit.AMOUNT_INVALID, below.getCode());
		assertEquals(400, below.status());
		assertEquals("OUT_OF_RANGE", below.getParams().get("reason"));
		assertEquals("OUT_OF_RANGE", refused(sale(21.421, 100.0)).getParams().get("reason"), "above its 21.420");
		ProcessSaleRequestDTO publicLine = sale(5.0, 100.0);
		publicLine.getLines().get(1).setConventionAmount(1.0);
		assertEquals("NOT_COUNTED", refused(publicLine).getParams().get("reason"));
		assertEquals(0, locks(), "refused before the lock");
		SalesHeader whole = f.sales.processCompleteSale(sale(21.42, 100.0), f.cashier); // its whole TTC passes
		assertEquals(21.42, lineOf(whole, a).getConventionAmount(), 1e-9);
	}

	@Test
	@DisplayName("No amount sent (a till before L4): the save's own amount (L1, 21.420) checked and stored")
	void missingAmountsFallBack() throws Exception {
		limits(null, null, 100.0);
		usage.amountThisMonth = 70.0;
		SalesHeader sale = f.sales.processCompleteSale(sale(null, null), f.cashier);
		assertEquals(21.42, lineOf(sale, a).getConventionAmount(), 1e-9);
		usage.amountThisMonth = 80.0; // 20.000 left
		assertEquals(ConventionSaleLimit.AMOUNT, refused(sale(null, null)).getCode());
	}

	@Test
	@DisplayName("A held ticket paid (complete-pending): recounted; a uses limit reached refuses it, the held ticket unchanged")
	void heldTicketPaid() throws Exception {
		limits(1, null, null);
		SalesHeader held = f.sales.savePendingSale(sale(21.42, null), f.cashier);
		usage.usesToday = 1;
		int lines = f.linesOf(held).size();
		ConventionSaleRefusal r = assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.completePendingSale(held.getId(), sale(21.42, null), f.cashier));
		assertEquals(ConventionSaleLimit.USES_PER_DAY, r.getCode());
		assertEquals(TransactionStatus.PENDING, held.getStatus());
		assertEquals(lines, f.linesOf(held).size());
		usage.usesToday = 0;
		SalesHeader paid = f.sales.completePendingSale(held.getId(), sale(21.42, null), f.cashier);
		assertEquals(Boolean.TRUE, paid.getConventionUse());
	}

	@Test
	@DisplayName("A split table, one use a day: the first part is the use; a later part, the day's use taken, is checked on"
			+ " the amount only and passes; the rest too")
	void splitTableOneUse() throws Exception {
		limits(1, null, 1000.0);
		ProcessSaleRequestDTO table = f.request(promoted(a, "2", 40, 10), promoted(c, "2", 40, 10),
				promoted(f.item("D", 23.8), "1", 40, 10));
		table.setConventionCardNumber(CARD);
		table.setTableNumber(3);
		SalesHeader ticket = f.sales.savePendingSale(table, f.cashier);
		SalesHeader first = f.sales.splitAndPay(ticket.getId(), f.split(ticket, lineOf(ticket, a)), f.cashier);
		assertEquals(Boolean.TRUE, first.getConventionUse());
		usage.usesToday = 1; // the first part counted
		SalesHeader second = f.sales.splitAndPay(ticket.getId(), f.split(ticket, lineOf(ticket, c)), f.cashier);
		assertEquals(Boolean.FALSE, second.getConventionUse());
		assertEquals(2, locks());
	}
}
