package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.dto.PromotionOfItemDTO;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.service.ConventionLimitsPriceTest.ScriptedUsage;

/**
 * 3.11.0 (ZEN, point 5): the promotions of an item explained (PromotionCalculationService.explainItemPromotions). Its winner
 * is the price call's: on every case here, and on 600 drawn cases, the explanation's price is the answer of
 * calculateItemPrice with the same body, its APPLIED row that answer's promotion, and no reason is UNEXPLAINED. Then each
 * reason on its own case. Items priced excluding VAT, 19 %: item 1 100.000 (119.000 TTC), family F1; item 2 50.000, F1;
 * item 3 40.000, F2.
 */
class PromotionExplainTest {

	private static final LocalDate TODAY = LocalDate.now();
	private static final String CARD = "MS-0001";
	private static final long GOLD = 1;
	private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper()
			.registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());

	private PromotionEngineFixture f;
	private ItemFamily f1;
	private ItemFamily f2;
	private Convention ms;
	private ScriptedUsage usage;

	@BeforeEach
	void setUp() throws Exception {
		f = fixture();
	}

	private PromotionEngineFixture fixture() throws Exception {
		PromotionEngineFixture g = new PromotionEngineFixture();
		f1 = PromotionEngineFixture.family(1, "F1");
		f2 = PromotionEngineFixture.family(2, "F2");
		g.item(1, f1, 100.0);
		g.item(2, f1, 50.0);
		g.item(3, f2, 40.0);

		LoyaltyProgram program = new LoyaltyProgram();
		program.setLevelsEnabled(true);
		program.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Silver", 0, "K-SILVER"),
				new LoyaltyProgramLevel("Gold", 1000, "K-GOLD"))));
		LoyaltyMember gold = new LoyaltyMember();
		gold.setId(GOLD);
		gold.setLevelName("Gold");
		gold.setLoyaltyPoints(1500);
		gold.setActive(true);
		g.inject("memberPromotions", new MemberPromotions(id -> id == GOLD ? gold : null, () -> program, () -> true));

		ms = new Convention();
		ms.setId(1L);
		ms.setCode("MIN-SANTE");
		ms.setName("Convention MIN-SANTE");
		ms.setStatus(ConventionStatus.ACTIVE);
		ms.setStartDate(TODAY.minusDays(10));
		ConventionCard card = new ConventionCard();
		card.setId(1L);
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(ms);
		g.inject("conventionResolver", new ConventionResolver(
				PromotionEngineFixture.stub(ConventionCardRepository.class,
						(method, a) -> "findWithConventionByCardNumber".equals(method)
								? Optional.ofNullable(CARD.equals(a[0]) ? card : null) : PromotionEngineFixture.UNHANDLED),
				PromotionEngineFixture.stub(ConventionRepository.class,
						(method, a) -> "findById".equals(method) ? Optional.of(ms) : PromotionEngineFixture.UNHANDLED),
				() -> true, () -> TODAY));
		usage = new ScriptedUsage();
		g.inject("conventionUsage", usage);
		return g;
	}

	// ─── The check of every case: the price call's answer, its winner ───

	private ItemPromotionsExplanationDTO check(long itemId, int quantity, List<String> codes, List<CartItemDTO> cart,
			String card, Long member) throws Exception {
		return check(f, itemId, quantity, codes, cart, card, member);
	}

	private static ItemPromotionsExplanationDTO check(PromotionEngineFixture g, long itemId, int quantity,
			List<String> codes, List<CartItemDTO> cart, String card, Long member) throws Exception {
		BigDecimal q = BigDecimal.valueOf(quantity);
		PriceCalculateResponseDTO price = g.engine.calculateItemPrice(itemId, q, null, codes, cart, card, member);
		ItemPromotionsExplanationDTO ex = g.engine.explainItemPromotions(itemId, q, null, codes, cart, card, member);
		PriceCalculateResponseDTO inCart = cart == null ? null : inCart(g, itemId, q, codes, cart, card, member);
		String why = "item " + itemId + " x" + quantity + " codes " + codes + " cart " + cart + " card " + card
				+ " member " + member + ": " + ex.getPromotions();
		if (inCart != null) { // 3.12.0, step 5: without a member's run the price call does not read the "buy A, get B": the cart's answer without them
			PriceCalculateResponseDTO without = g.withoutCrossOffers(() -> inCart(g, itemId, q, codes, cart, card, member));
			for (PriceCalculateResponseDTO answer : List.of(inCart, without)) {
				answer.setConvention(price.getConvention());
				answer.setConventionRefusal(price.getConventionRefusal());
				answer.setConventionLimit(price.getConventionLimit());
			}
			boolean read = member != null && g.promotions.stream().anyMatch(Promotion::isForMembers);
			assertEquals(JSON.writeValueAsString(read ? inCart : without), JSON.writeValueAsString(price), "the price call and the cart pass, " + why);
			price = inCart;
		}
		assertEquals(JSON.writeValueAsString(price), JSON.writeValueAsString(ex.getPrice()),
				"the price call's own answer, " + why);
		List<PromotionOfItemDTO> applied = ex.getPromotions().stream()
				.filter(row -> PromotionCalculationService.APPLIED.equals(row.getStatus())).collect(Collectors.toList());
		if (price.getPromotionId() != null && "PROMOTION".equals(price.getSource())) {
			assertEquals(1, applied.size(), why);
			assertEquals(price.getPromotionId(), applied.get(0).getPromotionId(), why);
			assertEquals(price.getPromotionId(), ex.getAppliedPromotionId(), why);
		} else {
			assertEquals(0, applied.size(), why);
			assertNull(ex.getAppliedPromotionId(), why);
		}
		for (PromotionOfItemDTO row : ex.getPromotions()) {
			assertNotEquals(PromotionCalculationService.Reason.UNEXPLAINED.name(), row.getReason(), why);
			assertEquals(PromotionCalculationService.NOT_APPLIED.equals(row.getStatus()), row.getReason() != null, why);
		}
		return ex;
	}

	/** The line in the cart pass of that cart, the item asked once with its own quantity; null: a convention's limit, or one item. */
	private static PriceCalculateResponseDTO inCart(PromotionEngineFixture g, long itemId, BigDecimal q, List<String> codes,
			List<CartItemDTO> cart, String card, Long member) {
		List<CartItemDTO> lines = new ArrayList<>();
		int at = -1;
		for (CartItemDTO line : cart) {
			if (line.getItemId() != itemId) {
				lines.add(line);
			} else if (at < 0) {
				at = lines.size();
				lines.add(new CartItemDTO(itemId, q, line.getUnitPrice()));
			}
		}
		return at < 0 || lines.size() < 2 || card != null ? null
				: g.engine.calculateCartPromotion(null, lines, codes, null, null, member).getLineResults().get(at);
	}

	private ItemPromotionsExplanationDTO alone(long itemId, int quantity, String... codes) throws Exception {
		return check(itemId, quantity, PromotionEngineFixture.codes(codes), null, null, null);
	}

	private static PromotionOfItemDTO row(ItemPromotionsExplanationDTO ex, String code) {
		return ex.getPromotions().stream().filter(r -> code.equals(r.getCode())).findFirst()
				.orElseThrow(() -> new AssertionError(code + " not in " + ex.getPromotions()));
	}

	private static String reason(ItemPromotionsExplanationDTO ex, String code) {
		PromotionOfItemDTO r = row(ex, code);
		return r.getStatus() + (r.getReason() == null ? "" : " " + r.getReason())
				+ (r.getBeatenByCode() == null ? "" : " by " + r.getBeatenByCode());
	}

	private static Promotion forMembers(Promotion p, String... levelKeys) {
		p.setMemberOnly(true);
		p.setMemberLevelKeys(levelKeys.length == 0 ? null : String.join(",", levelKeys));
		return p;
	}

	// ─── Each reason ─────────────────────────────────────────────

	@Test
	@DisplayName("A more precise target wins; on its level a higher priority, else the bigger discount; the price after"
			+ " promotion, the applied row first")
	void levelsAndPriority() throws Exception {
		f.onItem(f.percent("ITEM-10", PromotionScope.ITEM, 10), 1);
		f.onFamily(f.percent("FAM-20", PromotionScope.ITEM_FAMILY, 20), f1).setPriority(1);
		f.onFamily(f.percent("FAM-30", PromotionScope.ITEM_FAMILY, 30), f1);
		f.onFamily(f.percent("FAM-25", PromotionScope.ITEM_FAMILY, 25), f1).setPriority(1);
		f.percent("ALL-50", PromotionScope.ALL_ITEMS, 50);
		ItemPromotionsExplanationDTO ex = alone(1, 2);
		assertEquals("ITEM-10", ex.getPromotions().get(0).getCode());
		assertEquals("APPLIED", reason(ex, "ITEM-10"));
		assertEquals("NOT_APPLIED MORE_PRECISE_TARGET by ITEM-10", reason(ex, "FAM-30"));
		assertEquals("NOT_APPLIED MORE_PRECISE_TARGET by ITEM-10", reason(ex, "ALL-50"));
		assertEquals(238.0, ex.getLineGross(), 1e-9);
		assertEquals(23.8, ex.getLineDiscount(), 1e-9);
		assertEquals(214.2, ex.getLineNet(), 1e-9);

		ex = alone(2, 1);
		assertEquals("APPLIED", reason(ex, "FAM-25"));
		assertEquals("NOT_APPLIED SMALLER_DISCOUNT by FAM-25", reason(ex, "FAM-20"), "same priority, smaller");
		assertEquals("NOT_APPLIED LOWER_PRIORITY by FAM-25", reason(ex, "FAM-30"), "bigger but lower priority");
		assertEquals("NOT_APPLIED MORE_PRECISE_TARGET by FAM-25", reason(ex, "ALL-50"));
		assertTrue(ex.getPromotions().stream().noneMatch(r -> "ITEM-10".equals(r.getCode())), "another item's");
	}

	@Test
	@DisplayName("Promo code, day, hours, soldé condition, the customer's ERP discount")
	void conditions() throws Exception {
		Promotion code = f.onItem(f.percent("CODE-50", PromotionScope.ITEM, 50), 1);
		code.setRequiresCode(true);
		f.onItem(f.percent("DAY-60", PromotionScope.ITEM, 60), 1).setDayOfWeek(TODAY.getDayOfWeek().plus(1).name());
		f.onItem(f.percent("HOURS-70", PromotionScope.ITEM, 70), 1).setTimeStart(LocalTime.MAX);
		Promotion solde = f.onItem(f.percent("SOLDE-80", PromotionScope.ITEM, 80), 1);
		solde.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY);
		f.onFamily(f.percent("FAM-10", PromotionScope.ITEM_FAMILY, 10), f1);
		ItemPromotionsExplanationDTO ex = alone(1, 1);
		assertEquals("APPLIED", reason(ex, "FAM-10"));
		assertEquals("NOT_APPLIED REQUIRES_CODE", reason(ex, "CODE-50"));
		assertEquals("NOT_APPLIED DAY_NOT_MET", reason(ex, "DAY-60"));
		assertEquals("NOT_APPLIED TIME_NOT_MET", reason(ex, "HOURS-70"));
		assertEquals("NOT_APPLIED CLEARANCE_NOT_MET", reason(ex, "SOLDE-80"));

		ex = alone(1, 1, "code-50");
		assertEquals("APPLIED", reason(ex, "CODE-50"));
		assertEquals("NOT_APPLIED MORE_PRECISE_TARGET by CODE-50", reason(ex, "FAM-10"));

		f.erpDiscount.put(1L, 25.0);
		assertEquals("APPLIED", reason(alone(1, 1), "SOLDE-80"), "3.12.0: an article with an ERP discount is soldé");
		solde.setActive(false);
		ex = alone(1, 1);
		assertEquals("SALES_DISCOUNT", ex.getPrice().getSource());
		assertEquals("NOT_APPLIED ERP_DISCOUNT_BETTER", reason(ex, "FAM-10"));
	}

	@Test
	@DisplayName("Quantities: a minimum not reached, counted across the cart's lines; a free piece not reached yet, then given")
	void quantities() throws Exception {
		Promotion three = f.onFamily(f.percent("FAM-3PCS", PromotionScope.ITEM_FAMILY, 20), f1);
		three.setMinimumQuantity(3);
		f.onItem(f.free("ITEM-2+1", PromotionScope.ITEM, 2, 1), 2);
		ItemPromotionsExplanationDTO ex = alone(1, 1);
		assertEquals("NOT_APPLIED MIN_QUANTITY_NOT_MET", reason(ex, "FAM-3PCS"));
		List<CartItemDTO> cart = Arrays.asList(PromotionEngineFixture.line(1, 1, 100.0),
				PromotionEngineFixture.line(2, 2, 50.0));
		ex = check(1, 1, new ArrayList<>(), cart, null, null);
		assertEquals("APPLIED", reason(ex, "FAM-3PCS"), "1 + 2 pieces of the family");

		ex = alone(2, 2);
		assertEquals("NOT_APPLIED FREE_PIECES_NOT_REACHED", reason(ex, "ITEM-2+1"));
		assertEquals(1, ex.getPrice().getFreeQuantityAvailable());
		assertEquals("NOT_APPLIED MORE_PRECISE_TARGET by ITEM-2+1", reason(alone(2, 3), "FAM-3PCS"));
		assertEquals("APPLIED", reason(alone(2, 3), "ITEM-2+1"));
	}

	@Test
	@DisplayName("3.12.0, topic 3, a progressive promotion: below its first step; applied, its steps on the row, the line's pieces in"
			+ " the price; a wider promotion and a member's smaller price on a line it takes; left for the member's bigger price")
	void progressive() throws Exception {
		f.onFamily(f.progressive("PROG", PromotionScope.ITEM_FAMILY, "2:10;3:30", PromotionAfterLast.NEW_CYCLE), f1);
		f.percent("ALL-5", PromotionScope.ALL_ITEMS, 5);
		ItemPromotionsExplanationDTO ex = alone(1, 1);
		assertEquals("NOT_APPLIED MIN_QUANTITY_NOT_MET", reason(ex, "PROG"));
		assertEquals("APPLIED", reason(ex, "ALL-5"));
		assertEquals("2:10;3:30", row(ex, "PROG").getProgressiveSteps());
		assertEquals("NEW_CYCLE", row(ex, "PROG").getProgressiveAfterLast());
		assertNull(row(ex, "ALL-5").getProgressiveSteps());

		ex = alone(1, 3);
		assertEquals("APPLIED", reason(ex, "PROG"));
		assertEquals("NOT_APPLIED MORE_PRECISE_TARGET by PROG", reason(ex, "ALL-5"));
		assertEquals("30.0x1 10.0x1 0.0x1", ex.getPrice().getPromotionSteps().stream().map(s -> s.getPercentage() + "x" + s.getPieces())
				.collect(java.util.stream.Collectors.joining(" ")));
		assertEquals(47.6, ex.getLineDiscount(), 1e-9, "119 x 40 %");

		// counted with the cart's other line of the family: item 1 is the dearest piece, at 0 %: the promotion is its line's still
		List<CartItemDTO> cart = Arrays.asList(PromotionEngineFixture.line(1, 1, 100.0), PromotionEngineFixture.line(2, 1, 50.0));
		ex = check(1, 1, new ArrayList<>(), cart, null, null);
		assertEquals("APPLIED", reason(ex, "PROG"));
		assertEquals(0.0, ex.getLineDiscount(), 1e-9);
		ex = check(2, 1, new ArrayList<>(), cart, null, null);
		assertEquals("APPLIED", reason(ex, "PROG"));
		assertEquals(5.95, ex.getLineDiscount(), 1e-9, "59.5 x 10 %");

		Promotion members = forMembers(f.percent("MEM-3", PromotionScope.ALL_ITEMS, 3));
		ex = check(1, 3, new ArrayList<>(), null, null, GOLD);
		assertEquals("APPLIED", reason(ex, "PROG"));
		assertEquals("NOT_APPLIED TAKEN_BY_PROGRESSIVE_PROMOTION", reason(ex, "MEM-3"));
		members.setDiscountPercentage(60.0);
		ex = check(1, 3, new ArrayList<>(), null, null, GOLD);
		assertEquals("APPLIED", reason(ex, "MEM-3"));
		assertEquals("NOT_APPLIED SMALLER_DISCOUNT by MEM-3", reason(ex, "PROG"));
	}

	@Test
	@DisplayName("Reserved to members (none on the ticket; another level), to a convention (no card; its limit reached);"
			+ " a member's price beaten by a bigger public one; a line a free promotion takes")
	void reserved() throws Exception {
		f.onFamily(f.percent("PUB-30", PromotionScope.ITEM_FAMILY, 30), f1);
		forMembers(f.onFamily(f.percent("MEM-40", PromotionScope.ITEM_FAMILY, 40), f1));
		forMembers(f.onItem(f.percent("SILVER-90", PromotionScope.ITEM, 90), 1), "K-SILVER");
		f.onFamily(f.percent("MS-50", PromotionScope.ITEM_FAMILY, 50), f1).setConventionId(1L);
		ItemPromotionsExplanationDTO ex = alone(1, 1);
		assertEquals("APPLIED", reason(ex, "PUB-30"));
		assertEquals("NOT_APPLIED RESERVED_TO_MEMBERS", reason(ex, "MEM-40"));
		assertEquals("NOT_APPLIED RESERVED_TO_CONVENTION", reason(ex, "MS-50"));

		ex = check(1, 1, new ArrayList<>(), null, null, GOLD);
		assertEquals("APPLIED", reason(ex, "MEM-40"));
		assertEquals(Boolean.TRUE, ex.getPrice().getMemberPrice());
		assertEquals("NOT_APPLIED SMALLER_DISCOUNT by MEM-40", reason(ex, "PUB-30"));
		assertEquals("NOT_APPLIED RESERVED_TO_MEMBER_LEVELS", reason(ex, "SILVER-90"));

		ex = check(1, 1, new ArrayList<>(), null, CARD, GOLD);
		assertEquals("APPLIED", reason(ex, "MS-50"));
		assertEquals("NOT_APPLIED SMALLER_DISCOUNT by MS-50", reason(ex, "MEM-40"));

		ms.setMaxUsesPerDay(1);
		usage.usesToday = 1;
		ex = check(1, 1, new ArrayList<>(), null, CARD, null);
		assertEquals("NOT_APPLIED CONVENTION_LIMIT_REACHED", reason(ex, "MS-50"));
		ms.setMaxUsesPerDay(null);

		f.onItem(f.percent("PUB-ITEM-60", PromotionScope.ITEM, 60), 1);
		ex = check(1, 1, new ArrayList<>(), null, null, GOLD);
		assertEquals("APPLIED", reason(ex, "PUB-ITEM-60"));
		assertEquals("NOT_APPLIED SMALLER_DISCOUNT by PUB-ITEM-60", reason(ex, "MEM-40"), "runs compare money, not levels");

		f.onItem(f.free("FREE-1+1", PromotionScope.ITEM, 1, 1), 2);
		ex = check(2, 2, new ArrayList<>(), null, CARD, GOLD);
		assertEquals("APPLIED", reason(ex, "FREE-1+1"));
		assertEquals("NOT_APPLIED TAKEN_BY_FREE_PROMOTION", reason(ex, "MEM-40"));
		assertEquals("NOT_APPLIED TAKEN_BY_FREE_PROMOTION", reason(ex, "MS-50"));
	}

	@Test
	@DisplayName("To come: listed, never applied; \"buy A, get B\": on A its benefit is elsewhere, on B the cart gives it")
	void laterAndCrossProduct() throws Exception {
		Promotion tomorrow = f.onFamily(f.percent("TOMORROW-90", PromotionScope.ITEM_FAMILY, 90), f1);
		tomorrow.setStartDate(TODAY.plusDays(1));
		Promotion give = f.onItem(f.percent("BUY3-GET1-50", PromotionScope.ITEM, 50), 3);
		give.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		give.setMinimumQuantity(2);
		give.setGetItem(f.items.get(1L));
		f.later.addAll(Arrays.asList(tomorrow, give)); // what PromotionsOfItem finds for item 1
		ItemPromotionsExplanationDTO ex = alone(1, 1);
		assertEquals("NOT_APPLIED NOT_STARTED", reason(ex, "TOMORROW-90"));
		assertEquals(PromotionOfItemDTO.State.UPCOMING, row(ex, "TOMORROW-90").getState());
		assertEquals("NOT_APPLIED CROSS_PRODUCT_BENEFIT", reason(ex, "BUY3-GET1-50"), "alone: nothing bought");
		assertEquals("TOMORROW-90", ex.getPromotions().get(ex.getPromotions().size() - 1).getCode(), "to come: last");

		List<CartItemDTO> cart = Arrays.asList(PromotionEngineFixture.line(3, 2, 40.0), PromotionEngineFixture.line(1, 1, 100.0));
		ex = check(1, 1, new ArrayList<>(), cart, null, null);
		assertEquals("APPLIED", reason(ex, "BUY3-GET1-50"));
		assertEquals(59.5, ex.getLineNet(), 1e-9);
		forMembers(f.onFamily(f.percent("MEM-40", PromotionScope.ITEM_FAMILY, 40), f1));
		ex = check(1, 1, new ArrayList<>(), cart, null, GOLD);
		assertEquals("NOT_APPLIED SMALLER_DISCOUNT by BUY3-GET1-50", reason(ex, "MEM-40"), "the member's 60 against 50");
		assertEquals(59.5, ex.getLineNet(), 1e-9, "item 1 at 119: 71.4 at the member's 40 %, 59.5 at the offer's 50 %: the least");
		forMembers(f.onFamily(f.percent("MEM-60", PromotionScope.ITEM_FAMILY, 60), f1));
		ex = check(1, 1, new ArrayList<>(), cart, null, GOLD);
		assertEquals("APPLIED", reason(ex, "MEM-60"));
		assertEquals(47.6, ex.getLineNet(), 1e-9, "the member's 60 % pays less than the offer's 59.5");

		f.later.clear();
		ex = alone(3, 2);
		assertEquals("NOT_APPLIED CROSS_PRODUCT_BUY", reason(ex, "BUY3-GET1-50"));
	}

	@Test
	@DisplayName("Nothing reaches the item: the price alone, no row; the reads are the price call's and the levels left")
	void nothing() throws Exception {
		ItemPromotionsExplanationDTO ex = alone(3, 1);
		assertTrue(ex.getPromotions().isEmpty());
		assertEquals(47.6, ex.getLineNet(), 1e-9);
		assertEquals(Integer.valueOf(1), f.calls.get("findAll"), "one query for the ones to come");
	}

	// ─── 600 drawn cases ─────────────────────────────────────────

	@Test
	@DisplayName("600 drawn cases (levels, priorities, codes, days, quantities, free pieces, members, convention, ERP"
			+ " discount, carts): the explanation's winner is always the price call's, every other promotion explained")
	void drawn() throws Exception {
		Random random = new Random(20261221L);
		Map<String, Integer> reasons = new HashMap<>();
		for (int n = 0; n < 600; n++) {
			PromotionEngineFixture g = fixture();
			int count = 1 + random.nextInt(7);
			for (int i = 0; i < count; i++) {
				drawPromotion(g, random, "P" + i);
			}
			if (random.nextInt(4) == 0) {
				g.erpDiscount.put(1L + random.nextInt(3), (double) (5 * (1 + random.nextInt(8))));
			}
			long itemId = 1 + random.nextInt(3);
			int quantity = 1 + random.nextInt(4);
			List<String> codes = random.nextBoolean() ? PromotionEngineFixture.codes("P0", "P1") : new ArrayList<>();
			List<CartItemDTO> cart = null;
			if (random.nextBoolean()) {
				cart = new ArrayList<>();
				cart.add(PromotionEngineFixture.line(itemId, quantity, g.items.get(itemId).getUnitPrice()));
				long other = 1 + random.nextInt(3);
				cart.add(PromotionEngineFixture.line(other, 1 + random.nextInt(3), g.items.get(other).getUnitPrice()));
			}
			String card = random.nextBoolean() ? CARD : null;
			Long member = random.nextBoolean() ? GOLD : null;
			ItemPromotionsExplanationDTO ex = check(g, itemId, quantity, codes, cart, card, member);
			ex.getPromotions().forEach(r -> reasons.merge(String.valueOf(r.getReason()), 1, Integer::sum));
		}
		for (String expected : Arrays.asList("null", "MORE_PRECISE_TARGET", "LOWER_PRIORITY", "SMALLER_DISCOUNT",
				"REQUIRES_CODE", "DAY_NOT_MET", "MIN_QUANTITY_NOT_MET", "FREE_PIECES_NOT_REACHED", "RESERVED_TO_MEMBERS",
				"RESERVED_TO_CONVENTION", "ERP_DISCOUNT_BETTER", "TAKEN_BY_FREE_PROMOTION")) {
			assertTrue(reasons.containsKey(expected), expected + " never drawn: " + reasons);
		}
	}

	@Test
	@DisplayName("3.11.0: 600 drawn cases again, half of the promotions with an extra percentage (before, in force, after)")
	void drawnWithExtras() throws Exception {
		Random random = new Random(20261222L);
		int withExtra = 0;
		for (int n = 0; n < 600; n++) {
			PromotionEngineFixture g = fixture();
			int count = 1 + random.nextInt(5);
			for (int i = 0; i < count; i++) {
				drawPromotion(g, random, "P" + i);
				Promotion p = g.promotions.get(i);
				if (p.getBenefitType() != PromotionBenefitType.FREE_QUANTITY && random.nextBoolean()) {
					p.setExtraDiscountPercentage(10.0 * (1 + random.nextInt(5)));
					p.setExtraStartDate(TODAY.plusDays(random.nextInt(4) - 2));
					p.setExtraEndDate(random.nextBoolean() ? null : p.getExtraStartDate().plusDays(1));
				}
			}
			if (random.nextInt(4) == 0) {
				g.erpDiscount.put(1L + random.nextInt(3), (double) (5 * (1 + random.nextInt(12))));
			}
			long itemId = 1 + random.nextInt(3);
			int quantity = 1 + random.nextInt(4);
			List<CartItemDTO> cart = null;
			if (random.nextBoolean()) {
				long other = 1 + itemId % 3;
				cart = Arrays.asList(PromotionEngineFixture.line(itemId, quantity, g.items.get(itemId).getUnitPrice()),
						PromotionEngineFixture.line(other, 1 + random.nextInt(3), g.items.get(other).getUnitPrice()));
			}
			ItemPromotionsExplanationDTO ex = check(g, itemId, quantity, PromotionEngineFixture.codes("P0"), cart,
					random.nextBoolean() ? CARD : null, random.nextBoolean() ? GOLD : null);
			assertTrue(ex.getLineNet() >= 0 && ex.getLineDiscount() <= ex.getLineGross(), "never above the line");
			if (ex.getPrice().getPromotionExtraPercentage() != null) {
				withExtra++;
			}
		}
		assertTrue(withExtra > 100, "extras drawn: " + withExtra);
	}

	private void drawPromotion(PromotionEngineFixture g, Random random, String code) {
		PromotionScope[] scopes = { PromotionScope.ITEM, PromotionScope.ITEM_FAMILY, PromotionScope.ITEM_GROUP,
				PromotionScope.ALL_ITEMS };
		PromotionScope scope = scopes[random.nextInt(scopes.length)];
		int kind = random.nextInt(5);
		Promotion p = kind == 0 ? g.free(code, scope, 1 + random.nextInt(3), 1)
				: kind == 1 ? g.fixed(code, scope, 5.0 * (1 + random.nextInt(6)))
						: g.percent(code, scope, 5.0 * (1 + random.nextInt(10)));
		switch (scope) {
			case ITEM:
				g.onItem(p, 1 + random.nextInt(3));
				break;
			case ITEM_FAMILY:
				g.onFamily(p, random.nextBoolean() ? f1 : f2);
				break;
			case ITEM_GROUP:
				g.onGroup(p, 1 + random.nextInt(3), 1 + random.nextInt(3));
				break;
			default:
				break;
		}
		p.setPriority(random.nextInt(3));
		if (random.nextInt(5) == 0) {
			p.setRequiresCode(true);
		}
		if (random.nextInt(8) == 0) {
			p.setDayOfWeek((random.nextBoolean() ? TODAY.getDayOfWeek() : DayOfWeek.of(1 + random.nextInt(7))).name());
		}
		if (kind != 0 && random.nextInt(4) == 0) {
			p.setMinimumQuantity(1 + random.nextInt(4));
		}
		if (kind != 0 && random.nextInt(5) == 0) {
			forMembers(p, random.nextBoolean() ? new String[0] : new String[] { "K-SILVER" });
		} else if (kind != 0 && random.nextInt(5) == 0) {
			p.setConventionId(1L);
		}
		if (p.getBenefitType() == null) {
			p.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		}
	}
}
