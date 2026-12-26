package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.controller.ConventionTillAPI;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ConventionLimitDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.6.0, conventions limits L2: the price calls against a card's configured limits (PromotionCalculationService over
 * PromotionEngineFixture, the real ConventionResolver and ConventionUsage.limitOf over scripted counts). A limit reached:
 * public prices, the card kept, the code said; within the limits: each counted line's conventionAmount; less left than
 * the convention gives: the proportional cap (D1 + g (D2 - D1) on the lines, T1 + g (T2 - T1) on a reserved ticket
 * discount, the amounts adding up to R). No limit configured: the answers of before and no count; no card: no count.
 * Items priced excluding VAT, 19 %: item 1 is 119.000 TTC, item 2 59.500, item 3 47.600.
 */
class ConventionLimitsPriceTest {

	private static final LocalDate TODAY = LocalDate.now();
	private static final String CARD = "MS-0001";

	private PromotionEngineFixture f;
	private ItemFamily f1;
	private Convention ms;
	private ScriptedUsage usage;

	/** ConventionUsage with the card's counts set by the test (of() called: counted). */
	static final class ScriptedUsage extends ConventionUsage {

		long usesToday;
		long usesThisMonth;
		double amountThisMonth;
		int calls;

		ScriptedUsage() {
			super(null, null, null, null);
		}

		@Override
		public Usage of(Long cardId, LocalDateTime now) {
			calls++;
			return new Usage(usesToday, usesThisMonth, amountThisMonth);
		}
	}

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		f1 = PromotionEngineFixture.family(1, "F1");
		ItemFamily f2 = PromotionEngineFixture.family(2, "F2");
		f.item(1, f1, 100.0);
		f.item(2, f1, 50.0);
		f.item(3, f2, 40.0);
		ms = new Convention();
		ms.setId(1L);
		ms.setCode("MIN-SANTE");
		ms.setName("Convention MIN-SANTE");
		ms.setStatus(ConventionStatus.ACTIVE);
		ms.setStartDate(TODAY.minusDays(10));
		f.inject("conventionResolver", resolver());
		usage = new ScriptedUsage();
		f.inject("conventionUsage", usage);
	}

	private Promotion reserved(Promotion p) {
		p.setConventionId(1L);
		return p;
	}

	private void limits(Integer perDay, Integer perMonth, Double amount) {
		ms.setMaxUsesPerDay(perDay);
		ms.setMaxUsesPerMonth(perMonth);
		ms.setMaxAmountPerMonth(amount);
	}

	/** The cart as the till sends it: the lines and their TTC total at their current prices. */
	private CartCalculateResponseDTO cart(double cartTotal, CartCalculateRequestDTO.CartItemDTO... lines) {
		return f.engine.calculateCartPromotion(cartTotal, Arrays.asList(lines), codes(), null, CARD);
	}

	private static PriceCalculateResponseDTO lineOf(CartCalculateResponseDTO cart, long itemId) {
		return cart.getLineResults().stream().filter(l -> l.getItemId() == itemId).findFirst().get();
	}

	private PriceCalculateResponseDTO price(long itemId, String card) {
		return f.engine.calculateItemPrice(itemId, BigDecimal.ONE, null, codes(), null, card);
	}

	// ─── No limit, no card: as before ────────────────────────────────

	@Test
	@DisplayName("A card whose convention has no limit: every answer the same JSON as without ConventionUsage, nothing counted")
	void noLimitSameAnswers() throws Exception {
		reserved(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1));
		reserved(f.fixed("R-CART10", PromotionScope.CART, 10));
		f.percent("CART5", PromotionScope.CART, 5);
		Map<String, Object> with = answers(CARD);
		f.inject("conventionUsage", null);
		Map<String, Object> without = answers(CARD);
		assertEquals(PromotionEngineGoldenTest.json(without), PromotionEngineGoldenTest.json(with));
		assertEquals(0, usage.calls);
		assertFalse(PromotionEngineGoldenTest.json(with).contains("conventionLimit"));
		assertFalse(PromotionEngineGoldenTest.json(with).contains("conventionAmount"));
	}

	@Test
	@DisplayName("Limits configured, no card on the ticket: nothing counted, the public answers")
	void noCardNoCount() throws Exception {
		limits(1, 5, 100.0);
		reserved(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1));
		Map<String, Object> answers = answers(null);
		assertEquals(0, usage.calls);
		assertFalse(PromotionEngineGoldenTest.json(answers).contains("convention"));
	}

	private Map<String, Object> answers(String card) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("item", price(1, card));
		out.put("cart", f.engine.calculateCartPromotion(285.6, Arrays.asList(line(1, 2, 100), line(3, 1, 40)), codes(),
				null, card));
		out.put("cart-one", f.engine.calculateCartPromotion(119.0, Arrays.asList(line(1, 1, 100)), codes(), null, card));
		return out;
	}

	@Test
	@DisplayName("3.12.0: a free gift of a linked offer on a convention's line: 160 for 3 pieces at 100 -20 %, one free; with 80 left of the"
			+ " month's amount, half of the convention's discount on the 2 paid pieces: 180, never on the free one")
	void giftOnAConventionLine() throws Exception {
		f.item(1, f1, 100.0 / 1.19);
		f.item(3, PromotionEngineFixture.family(2, "F2"), 40.0 / 1.19);
		reserved(f.onItem(f.percent("R-20", PromotionScope.ITEM, 20), 1));
		com.digithink.zsretail.core.model.Promotion offer = f.linked("GIFT", 1, null);
		f.part(offer, com.digithink.zsretail.core.model.enumeration.PromotionPartRole.BUY,
				com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM, "I3");
		f.part(offer, com.digithink.zsretail.core.model.enumeration.PromotionPartRole.GIFT,
				com.digithink.zsretail.core.model.enumeration.PromotionPartLevel.ITEM, "I1");
		CartCalculateRequestDTO.CartItemDTO[] lines = { line(3, 1, 40.0 / 1.19), line(1, 3, 100.0 / 1.19) };
		CartCalculateResponseDTO cart = cart(340.0, lines);
		assertEquals(40.0 + 160, f.paid(cart, lines), 1e-9);
		assertEquals("MIN-SANTE", cart.getLineResults().get(1).getConventionCode());
		limits(null, null, 80.0);
		CartCalculateResponseDTO capped = cart(340.0, lines);
		assertEquals(40.0 + 180, f.paid(capped, lines), 1e-9);
		assertEquals(20.0, capped.getLineResults().get(1).getDiscountAmount(), 1e-9);
		assertEquals(80.0, capped.getLineResults().get(1).getConventionAmount(), 1e-9);
		assertEquals(1, capped.getLineResults().get(1).getFreeQuantity());

		// the gift at -50 %: 80 + 80 + 50 with the convention's, 100 + 100 + 50 without
		offer.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PERCENTAGE_DISCOUNT);
		offer.setDiscountPercentage(50.0);
		limits(null, null, null);
		CartCalculateResponseDTO percentage = cart(340.0, lines);
		assertEquals(40.0 + 210, f.paid(percentage, lines), 1e-9);
		assertEquals("MIN-SANTE " + offer.getId(), percentage.getLineResults().get(1).getConventionCode() + " "
				+ percentage.getLineResults().get(1).getPromotionId());
		limits(null, null, 1000.0);
		assertEquals(210.0, cart(340.0, lines).getLineResults().get(1).getConventionAmount(), 1e-9);
		limits(null, null, 105.0);
		capped = cart(340.0, lines);
		assertEquals(40.0 + 230, f.paid(capped, lines), 1e-9, "half of the convention's 40 on the two others, the gift's 50 whole");
		assertEquals(105.0, capped.getLineResults().get(1).getConventionAmount(), 1e-9);
	}

	@Test
	@DisplayName("3.12.0: a \"buy A, get B\" on a convention's line, the same amounts: one free of 3: 160, one at -50 %: 210; the amount that counts"
			+ " is said without a limit too, for the save; 105 left of the month's amount: 230")
	void buyGetOnAConventionLine() throws Exception {
		f.item(1, f1, 100.0 / 1.19);
		f.item(3, PromotionEngineFixture.family(2, "F2"), 40.0 / 1.19);
		Promotion twenty = reserved(f.onItem(f.percent("R-20", PromotionScope.ITEM, 20), 1));
		Promotion offer = f.onItem(f.free("A->B", PromotionScope.ITEM, 1, 1), 3);
		offer.setGetItem(f.items.get(1L));
		CartCalculateRequestDTO.CartItemDTO[] lines = { line(3, 1, 40.0 / 1.19), line(1, 3, 100.0 / 1.19) };
		CartCalculateResponseDTO free = cart(340.0, lines);
		assertEquals(40.0 + 160, f.paid(free, lines), 1e-9);
		assertEquals(twenty.getId() + " 1 " + offer.getId() + " 1", free.getLineResults().get(1).getPromotionId() + " "
				+ free.getLineResults().get(1).getConventionId() + " " + free.getLineResults().get(1).getFreePromotionId() + " "
				+ free.getLineResults().get(1).getFreeQuantity());
		assertNull(free.getLineResults().get(1).getConventionAmount(), "its promotion is the convention's: the save knows it");
		offer.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PERCENTAGE_DISCOUNT);
		offer.setDiscountPercentage(50.0);
		offer.setFreeQuantity(null);
		CartCalculateResponseDTO half = cart(340.0, lines);
		assertEquals(40.0 + 210, f.paid(half, lines), 1e-9);
		assertEquals(offer.getId() + " 1 210.0", half.getLineResults().get(1).getPromotionId() + " "
				+ half.getLineResults().get(1).getConventionId() + " " + half.getLineResults().get(1).getConventionAmount());
		assertNull(half.getLineResults().get(0).getConventionAmount());
		assertNull(f.engine.calculateCartPromotion(340.0, Arrays.asList(lines), codes(), null, null).getLineResults().get(1)
				.getConventionAmount());
		limits(null, null, 105.0);
		CartCalculateResponseDTO capped = cart(340.0, lines);
		assertEquals(40.0 + 230, f.paid(capped, lines), 1e-9);
		assertEquals(105.0, capped.getLineResults().get(1).getConventionAmount(), 1e-9);
	}

	// ─── A limit reached: public prices, the card kept ───────────────

	@Test
	@DisplayName("The uses of the day reached: the line and the cart public, the card kept (no refusal), the code said")
	void usesPerDayReached() {
		limits(2, null, null);
		reserved(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1));
		usage.usesToday = 2;
		usage.usesThisMonth = 4;
		PriceCalculateResponseDTO item = price(1, CARD);
		assertNull(item.getConventionId(), "public price");
		assertNull(item.getDiscountPercentage());
		assertNotNull(item.getConvention(), "the card is kept");
		assertNull(item.getConventionRefusal());
		assertEquals(ConventionLimitDTO.USES_PER_DAY_REACHED, item.getConventionLimit().getCode());
		assertEquals(2, item.getConventionLimit().getMaxUsesPerDay());
		assertEquals(2L, item.getConventionLimit().getUsesToday());

		CartCalculateResponseDTO cart = cart(238.0, line(1, 2, 100));
		assertEquals(ConventionLimitDTO.USES_PER_DAY_REACHED, cart.getConventionLimit().getCode());
		assertNull(lineOf(cart, 1).getConventionId());
		assertNull(lineOf(cart, 1).getConventionAmount(), "nothing counted: not a use");
	}

	@Test
	@DisplayName("The uses of the month reached (the day's under its max): public, USES_PER_MONTH_REACHED")
	void usesPerMonthReached() {
		limits(3, 10, null);
		reserved(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1));
		usage.usesToday = 1;
		usage.usesThisMonth = 10;
		PriceCalculateResponseDTO item = price(1, CARD);
		assertNull(item.getConventionId());
		assertEquals(ConventionLimitDTO.USES_PER_MONTH_REACHED, item.getConventionLimit().getCode());
	}

	@Test
	@DisplayName("Nothing left of the amount of the month: public, AMOUNT_PER_MONTH_REACHED, remaining 0")
	void amountReached() {
		limits(null, null, 300.0);
		reserved(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1));
		usage.amountThisMonth = 300.0;
		CartCalculateResponseDTO cart = cart(119.0, line(1, 1, 100));
		assertEquals(ConventionLimitDTO.AMOUNT_PER_MONTH_REACHED, cart.getConventionLimit().getCode());
		assertEquals(0.0, cart.getConventionLimit().getRemaining());
		assertNull(lineOf(cart, 1).getConventionId());
		assertEquals(1, usage.calls, "one count for the whole cart pass");
	}

	// ─── Within the limits: what each line counts ────────────────────

	@Test
	@DisplayName("Within the limits: the convention prices, each convention line's amount (its TTC), the public line none")
	void withinLimits() {
		limits(3, 20, 1000.0);
		reserved(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1));
		usage.usesToday = 1;
		usage.amountThisMonth = 200.0;
		CartCalculateResponseDTO cart = cart(226.1, line(1, 1, 100), line(2, 1, 50), line(3, 1, 40));
		assertNull(cart.getConventionLimit().getCode());
		assertEquals(800.0, cart.getConventionLimit().getRemaining());
		assertEquals(30.0, lineOf(cart, 1).getDiscountPercentage());
		assertEquals(83.3, lineOf(cart, 1).getConventionAmount(), 1e-9);
		assertEquals(41.65, lineOf(cart, 2).getConventionAmount(), 1e-9);
		assertNull(lineOf(cart, 3).getConventionAmount(), "a public line");
	}

	@Test
	@DisplayName("A public ticket discount of 5 %: each convention line counts its TTC after it")
	void afterAPublicTicketDiscount() {
		limits(null, null, 1000.0);
		reserved(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1));
		f.percent("CART5", PromotionScope.CART, 5);
		CartCalculateResponseDTO cart = cart(130.9, line(1, 1, 100), line(3, 1, 40)); // 83.3 + 47.6
		assertNull(cart.getConventionId(), "the public ticket discount");
		assertEquals(Quantities.roundAmount(83.3 * 0.95), lineOf(cart, 1).getConventionAmount(), 1e-9);
	}

	// ─── Less left than the convention gives: the cap ────────────────

	@Test
	@DisplayName("50 left, the convention lines worth 166.6 at 30 % (public 10 %): g = 50/166.6, each line D1 + g (D2 - D1),"
			+ " the amounts add up to 50, the public line untouched")
	void capOnPercentageLines() {
		limits(null, null, 500.0);
		reserved(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1)).setPriority(5);
		f.onFamily(f.percent("F1-10", PromotionScope.ITEM_FAMILY, 10), f1);
		usage.amountThisMonth = 450.0;
		CartCalculateResponseDTO cart = cart(273.7, line(1, 1, 100), line(2, 2, 50), line(3, 1, 40));
		ConventionLimitDTO limit = cart.getConventionLimit();
		assertEquals(ConventionLimitDTO.AMOUNT_CAPPED, limit.getCode());
		double g = 50.0 / (83.3 + 83.3);
		assertEquals(g, limit.getShare(), 1e-6);
		for (long id : new long[] { 1, 2 }) {
			PriceCalculateResponseDTO l = lineOf(cart, id);
			assertNull(l.getDiscountPercentage(), "an amount, no percentage");
			assertEquals(Quantities.roundAmount(11.9 + g * (35.7 - 11.9)), l.getDiscountAmount(), 1e-9);
			assertEquals(1L, l.getConventionId(), "still the convention's promotion: the ticket is a use");
			assertTrue(l.getAcrossLines());
			assertTrue(l.getConventionAmount() <= 119.0 - l.getDiscountAmount(), "at most what the line pays");
		}
		assertEquals(50.0, Quantities.roundAmount(lineOf(cart, 1).getConventionAmount() + lineOf(cart, 2).getConventionAmount()),
				1e-9, "the amounts add up to R");
		assertNull(lineOf(cart, 3).getConventionAmount());
		assertNull(lineOf(cart, 3).getConventionId());
	}

	@Test
	@DisplayName("10 left of three lines worth 83.300 each: 3.333, 3.333 and the last 3.334, adding up to exactly 10")
	void capAddsUpExactly() {
		f.item(4, f1, 100.0);
		limits(null, null, 10.0);
		reserved(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1));
		CartCalculateResponseDTO cart = cart(357.0, line(1, 1, 100), line(4, 1, 100), line(2, 2, 50));
		assertEquals(3.333, lineOf(cart, 1).getConventionAmount(), 1e-9);
		assertEquals(3.333, lineOf(cart, 4).getConventionAmount(), 1e-9);
		assertEquals(3.334, lineOf(cart, 2).getConventionAmount(), 1e-9, "the last line takes what is left");
	}

	@Test
	@DisplayName("A fixed 20 TND convention discount on item 1, no public one, 33 left of a line worth 99: g = 1/3, 6.667 off")
	void capOnFixedLine() {
		limits(null, null, 100.0);
		reserved(f.onItem(f.fixed("R-I1-20", PromotionScope.ITEM, 20), 1));
		usage.amountThisMonth = 67.0;
		CartCalculateResponseDTO cart = cart(119.0, line(1, 1, 100));
		PriceCalculateResponseDTO l = lineOf(cart, 1);
		assertEquals(ConventionLimitDTO.AMOUNT_CAPPED, cart.getConventionLimit().getCode());
		assertEquals(6.667, l.getDiscountAmount(), 1e-9);
		assertEquals(33.0, l.getConventionAmount(), 1e-9);
	}

	@Test
	@DisplayName("A reserved ticket discount (10 %, the public one 5 %) on public lines, 74.97 left of 149.94: g = 0.5, the"
			+ " ticket discount 8.330 + 0.5 x 8.330, every line counted, the amounts add up to R")
	void capOnReservedTicketDiscount() {
		limits(null, null, 200.0);
		reserved(f.percent("R-CART10", PromotionScope.CART, 10));
		f.percent("CART5", PromotionScope.CART, 5);
		usage.amountThisMonth = 125.03;
		CartCalculateResponseDTO cart = cart(166.6, line(1, 1, 100), line(3, 1, 40)); // 119 + 47.6
		assertEquals(1L, cart.getConventionId(), "the reserved ticket discount kept: the ticket is a use");
		assertEquals(ConventionLimitDTO.AMOUNT_CAPPED, cart.getConventionLimit().getCode());
		assertEquals(0.5, cart.getConventionLimit().getShare(), 1e-6);
		assertEquals(12.495, cart.getCartDiscountAmount(), 1e-9);
		assertNull(cart.getDiscountPercentage());
		assertEquals(166.6 - 12.495, cart.getFinalTotal(), 1e-9);
		assertEquals(74.97, Quantities.roundAmount(lineOf(cart, 1).getConventionAmount() + lineOf(cart, 3).getConventionAmount()),
				1e-9);
		assertEquals(53.55, lineOf(cart, 1).getConventionAmount(), 1e-9, "0.5 x 119 x 0.9");
		assertNull(lineOf(cart, 1).getDiscountAmount(), "a public line keeps its price");
	}

	@Test
	@DisplayName("Exactly what is left (R = C): no cap, the full convention prices")
	void exactlyWhatIsLeft() {
		limits(null, null, 183.3);
		reserved(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1));
		usage.amountThisMonth = 100.0;
		CartCalculateResponseDTO cart = cart(119.0, line(1, 1, 100));
		assertNull(cart.getConventionLimit().getCode());
		assertEquals(30.0, lineOf(cart, 1).getDiscountPercentage());
		assertEquals(83.3, lineOf(cart, 1).getConventionAmount(), 1e-9);
	}

	// ─── The promo code, the card window ─────────────────────────────

	@Test
	@DisplayName("A reserved promo code while a limit is reached: refused with the limit's code; no limit: valid, no count")
	void promoCode() throws Exception {
		Promotion code = reserved(f.onItem(f.percent("R-CODE", PromotionScope.ITEM, 25), 1));
		code.setRequiresCode(true);
		assertEquals(true, f.engine.validatePromoCode("R-CODE", CARD).get("valid"));
		assertEquals(0, usage.calls);
		limits(1, null, null);
		usage.usesToday = 1;
		Map<String, Object> refused = f.engine.validatePromoCode("R-CODE", CARD);
		assertEquals(false, refused.get("valid"));
		assertEquals(ConventionLimitDTO.USES_PER_DAY_REACHED, refused.get("reason"));
	}

	@Test
	@DisplayName("The card window: the limit and the counts with a configured limit (reached said, the card accepted); none"
			+ " and no count without")
	@SuppressWarnings("unchecked")
	void tillCard() throws Exception {
		ConventionTillAPI api = new ConventionTillAPI(resolver());
		Field field = ConventionTillAPI.class.getDeclaredField("usage");
		field.setAccessible(true);
		field.set(api, usage);
		ResponseEntity<?> plain = api.tillCard(CARD);
		assertFalse(((Map<String, Object>) plain.getBody()).containsKey("limit"));
		assertEquals(0, usage.calls);

		limits(2, null, 300.0);
		usage.usesToday = 2;
		usage.amountThisMonth = 120.0;
		Map<String, Object> body = (Map<String, Object>) api.tillCard(CARD).getBody();
		assertEquals(true, body.get("accepted"));
		ConventionLimitDTO limit = (ConventionLimitDTO) body.get("limit");
		assertEquals(ConventionLimitDTO.USES_PER_DAY_REACHED, limit.getCode());
		assertEquals(180.0, limit.getRemaining());
	}

	// ─── The card (MS-0001 of MIN-SANTE, in force) ───────────────────

	private ConventionResolver resolver() {
		ConventionCard card = new ConventionCard();
		card.setId(901L);
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(ms);
		ConventionCardRepository cards = PromotionEngineFixture.stub(ConventionCardRepository.class, (m, a) ->
				"findWithConventionByCardNumber".equals(m) ? (CARD.equals(a[0]) ? Optional.of(card) : Optional.empty())
						: PromotionEngineFixture.UNHANDLED);
		ConventionRepository conventions = PromotionEngineFixture.stub(ConventionRepository.class, (m, a) ->
				"findById".equals(m) ? Optional.of(ms) : PromotionEngineFixture.UNHANDLED);
		return new ConventionResolver(cards, conventions, () -> true, () -> TODAY);
	}
}
