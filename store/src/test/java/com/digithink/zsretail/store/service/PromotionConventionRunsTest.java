package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.enumeration.ConventionStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 3.6.0, conventions step 2, part B2: the engine's two runs (PromotionCalculationService, ConventionResolver; the rules in
 * docs/modules/promotion.md, "Réservée à"). A ticket without a card: the answers of before (the golden set), also with
 * reserved promotions in the data, the module off with a card, a refused card. Each refusal; run 1 alone, run 2 alone;
 * public bigger, convention bigger, a tie; a percentage against a fixed amount; the ticket discount both ways; the
 * lines of a public free group (the 0-free line too) and of a public cross-product benefit kept and not counted in a
 * reserved "from N pieces"; two families of one convention; two conventions; a reserved code; days and hours; the card
 * number's case and spaces; a reserved promo code; the speed of a 20-line cart.
 */
class PromotionConventionRunsTest {

	static final LocalDate TODAY = LocalDate.now();

	private final Map<String, ConventionCard> cards = new HashMap<>();
	private final Map<Long, Convention> conventions = new HashMap<>();
	private int cardQueries;
	private boolean enabled = true;

	private PromotionEngineFixture f;
	private ItemFamily f1;
	private ItemFamily f2;
	private Convention ms;
	private Convention c2;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		f1 = PromotionEngineFixture.family(1, "F1");
		f2 = PromotionEngineFixture.family(2, "F2");
		f.item(1, f1, 100.0);
		f.item(2, f1, 50.0);
		f.item(3, f2, 40.0);
		f.item(4, f2, 30.0);
		f.item(5, null, 20.0);
		ms = convention(1, "MIN-SANTE", ConventionStatus.ACTIVE, TODAY.minusDays(10), null);
		c2 = convention(5, "BANQUE-X", ConventionStatus.ACTIVE, TODAY.minusDays(10), null);
		convention(2, "BANQUE-BT", ConventionStatus.ACTIVE, TODAY.plusDays(3), null);
		convention(3, "POSTE", ConventionStatus.ACTIVE, TODAY.minusDays(60), TODAY.minusDays(1));
		convention(4, "SUSPENDUE", ConventionStatus.SUSPENDED, TODAY.minusDays(10), null);
		card("MS-0001", 1, ConventionCardStatus.ACTIVE);
		card("MS-0002", 1, ConventionCardStatus.BLOCKED);
		card("BX-0001", 5, ConventionCardStatus.ACTIVE);
		card("BT-0001", 2, ConventionCardStatus.ACTIVE);
		card("PT-0001", 3, ConventionCardStatus.ACTIVE);
		card("SU-0001", 4, ConventionCardStatus.ACTIVE);
		f.inject("conventionResolver", resolver());
	}

	// ─── A ticket without a card: exactly the answers of before ─────

	@Test
	@DisplayName("Golden: no card (module on), a card with the module off, reserved promotions in the data: the answers of before")
	void goldenUnchanged() throws Exception {
		String recorded = new String(Files.readAllBytes(PromotionEngineGoldenTest.GOLDEN), StandardCharsets.UTF_8)
				.replace("\r\n", "\n");
		PromotionEngineFixture golden = PromotionEngineGoldenTest.fixture();
		golden.inject("conventionResolver", resolver());
		assertEquals(recorded, PromotionEngineGoldenTest.json(PromotionEngineGoldenTest.answers(golden)), "module on, no card");

		// reserved promotions of every kind in the data: never on a ticket without a card
		ItemFamily gf1 = golden.items.get(1L).getItemFamily();
		reserve(golden.onItem(golden.percent("R-A90", PromotionScope.ITEM, 90), 1), 1L);
		reserve(golden.onFamily(golden.percent("R-F1-80", PromotionScope.ITEM_FAMILY, 80), gf1), 1L).setPriority(9);
		reserve(golden.percent("R-ALL70", PromotionScope.ALL_ITEMS, 70), 1L);
		reserve(golden.fixed("R-CART99", PromotionScope.CART, 99), 1L);
		reserve(golden.onItem(golden.percent("H20R", PromotionScope.ITEM, 60), 8), 1L).setRequiresCode(true);
		assertEquals(recorded, PromotionEngineGoldenTest.json(PromotionEngineGoldenTest.answers(golden)),
				"reserved promotions in the data, no card");

		enabled = false;
		cardQueries = 0;
		assertEquals(recorded, PromotionEngineGoldenTest.json(withCard(golden, "MS-0001")), "module off, a card sent");
		assertEquals(0, cardQueries, "module off: no query");

		enabled = true;
		String refused = PromotionEngineGoldenTest.json(withoutTopField(withCard(golden, "MS-0002"), "conventionRefusal"));
		assertEquals(recorded, refused, "a blocked card: run 1 only (the refusal apart)");
	}

	/** The golden calls with a card (the same order and names as PromotionEngineGoldenTest.answers). */
	private static Map<String, Object> withCard(PromotionEngineFixture g, String card) {
		PromotionCalculationService engine = g.engine;
		Map<String, Object> out = new LinkedHashMap<>();
		for (long id = 1; id <= 10; id++) {
			for (int qty : new int[] { 1, 3 }) {
				out.put("alone/" + id + "x" + qty,
						engine.calculateItemPrice(id, BigDecimal.valueOf(qty), null, codes(), null, card));
				out.put("alone-codes/" + id + "x" + qty,
						engine.calculateItemPrice(id, BigDecimal.valueOf(qty), null, codes("H20", "CART8"), null, card));
			}
			out.put("in-cart/" + id, engine.calculateItemPrice(id, BigDecimal.valueOf(2), null, codes(),
					PromotionEngineGoldenTest.CART, card));
			out.put("in-free-cart/" + id, engine.calculateItemPrice(id, BigDecimal.ONE, null, codes(),
					PromotionEngineGoldenTest.CART_FREE, card));
		}
		out.put("cart", engine.calculateCartPromotion(495.0, PromotionEngineGoldenTest.CART, codes(), null, card));
		out.put("cart-codes", engine.calculateCartPromotion(495.0, PromotionEngineGoldenTest.CART, codes("CART8", "H20"),
				null, card));
		out.put("cart-free", engine.calculateCartPromotion(450.0, PromotionEngineGoldenTest.CART_FREE, codes(), null, card));
		out.put("cart-small", engine.calculateCartPromotion(60.0, Arrays.asList(line(2, 1, 50), line(7, 1, 10)), codes(),
				null, card));
		out.put("cart-one-item", engine.calculateCartPromotion(300.0, Arrays.asList(line(3, 3, 30)), codes(), null, card));
		out.put("cart-only-pass", engine.calculateCartPromotion(495.0, PromotionEngineGoldenTest.CART, codes()));
		for (String code : new String[] { "H20", "CART8", "P-A10", "NOPE", " " }) {
			out.put("promo-code/" + code, engine.validatePromoCode(code, card));
		}
		return out;
	}

	/** The answers as JSON trees without a top field (each answer's, not the lines'). */
	private static Map<String, Object> withoutTopField(Map<String, Object> answers, String field) {
		Map<String, Object> out = new LinkedHashMap<>();
		answers.forEach((name, answer) -> {
			JsonNode tree = PromotionEngineGoldenTest.JSON.valueToTree(answer);
			if (tree instanceof ObjectNode) {
				((ObjectNode) tree).remove(field);
			}
			out.put(name, tree);
		});
		return out;
	}

	// ─── The refusals ───────────────────────────────────────────────

	@Test
	@DisplayName("Refusals: unknown, blocked, suspended, not started (its start), expired (its end); priced as without a card")
	void refusals() {
		reserve(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1), 1L);
		PriceCalculateResponseDTO plain = price(1, 1, null);
		Map<String, String> expected = new LinkedHashMap<>();
		expected.put("NOPE-1", "CARD_UNKNOWN");
		expected.put("MS-0002", "CARD_BLOCKED");
		expected.put("SU-0001", "CONVENTION_SUSPENDED");
		expected.put("BT-0001", "CONVENTION_NOT_STARTED");
		expected.put("PT-0001", "CONVENTION_EXPIRED");
		expected.forEach((card, code) -> {
			PriceCalculateResponseDTO a = price(1, 1, card);
			assertNotNull(a.getConventionRefusal(), card);
			assertEquals(code, a.getConventionRefusal().getCode(), card);
			assertEquals(card.toUpperCase(), a.getConventionRefusal().getCardNumber());
			assertNull(a.getConvention());
			assertNull(a.getConventionId(), "run 1 only");
			assertEquals(plain.getDiscountPercentage(), a.getDiscountPercentage());
		});
		assertEquals(TODAY.plusDays(3), price(1, 1, "BT-0001").getConventionRefusal().getStartDate());
		assertEquals(TODAY.minusDays(1), price(1, 1, "PT-0001").getConventionRefusal().getEndDate());
		assertEquals("POSTE", price(1, 1, "PT-0001").getConventionRefusal().getConventionCode());
		assertNull(price(1, 1, "NOPE-1").getConventionRefusal().getConventionCode(), "unknown: no convention to name");
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(200.0, Arrays.asList(line(1, 1, 100), line(2, 1, 50)),
				codes(), null, "MS-0002");
		assertEquals("CARD_BLOCKED", cart.getConventionRefusal().getCode());
		assertTrue(cart.getLineResults().stream().allMatch(l -> l.getConventionId() == null));
	}

	@Test
	@DisplayName("The card number trimmed and upper-cased (\" ms-0001 \"); the module off: the card ignored, no query")
	void cardNumber() {
		reserve(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1), 1L);
		PriceCalculateResponseDTO a = price(1, 1, " ms-0001 ");
		assertEquals("MS-0001", a.getConvention().getCardNumber());
		assertEquals(1L, a.getConvention().getId());
		assertEquals("MIN-SANTE", a.getConvention().getCode());
		assertEquals(30.0, a.getDiscountPercentage());
		enabled = false;
		cardQueries = 0;
		PriceCalculateResponseDTO off = price(1, 1, "MS-0001");
		assertNull(off.getConvention());
		assertNull(off.getConventionRefusal());
		assertNull(off.getDiscountPercentage());
		assertEquals(0, cardQueries);
	}

	@Test
	@DisplayName("Step 6, D4: promotions received from the head office, reserved, at a store whose module is off: nobody gets"
			+ " them, line or cart, with a card or not; the module on, only the card's holder")
	void receivedReservedModuleOff() {
		Promotion line = reserve(f.onFamily(f.percent("HO-R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1), 1L);
		Promotion cartWide = reserve(f.percent("HO-R-ALL25", PromotionScope.ALL_ITEMS, 25), 1L);
		Promotion ticket = reserve(f.fixed("HO-R-CART20", PromotionScope.CART, 20), 1L);
		for (Promotion p : Arrays.asList(line, cartWide, ticket)) {
			p.setOrigin(com.digithink.zsretail.core.model.enumeration.RecordOrigin.HEAD_OFFICE);
		}
		enabled = false;
		for (String card : new String[] { "MS-0001", "MS-0002", null }) {
			PriceCalculateResponseDTO one = price(1, 1, card);
			assertNull(one.getDiscountPercentage(), "line, card " + card);
			assertNull(one.getConventionId());
			CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(150.0, Arrays.asList(line(1, 1, 100),
					line(2, 1, 50)), codes(), null, card);
			assertTrue(cart.getLineResults().stream().allMatch(l -> l.getConventionId() == null
					&& l.getDiscountPercentage() == null), "cart lines, card " + card);
			assertEquals(0.0, cart.getCartDiscountAmount(), "no ticket discount, card " + card);
			assertNull(cart.getConventionId());
		}
		enabled = true;
		assertEquals(30.0, price(1, 1, "MS-0001").getDiscountPercentage(), "the module on: the card's holder");
		assertNull(price(1, 1, null).getDiscountPercentage(), "the module on, no card: nothing");
	}

	// ─── The merge, per line ────────────────────────────────────────

	@Test
	@DisplayName("Run 1 alone (no reserved promotion on the line), run 2 alone (no public one), each with the card")
	void eachRunAlone() {
		f.onItem(f.percent("P-I1-10", PromotionScope.ITEM, 10), 1);
		reserve(f.onFamily(f.percent("R-F2-20", PromotionScope.ITEM_FAMILY, 20), f2), 1L);
		PriceCalculateResponseDTO one = price(1, 1, "MS-0001");
		assertEquals(10.0, one.getDiscountPercentage());
		assertNull(one.getConventionId());
		assertEquals("MIN-SANTE", one.getConvention().getCode(), "the convention said even when no line takes it");
		PriceCalculateResponseDTO two = price(3, 1, "MS-0001");
		assertEquals(20.0, two.getDiscountPercentage());
		assertEquals(1L, two.getConventionId());
		assertEquals("MIN-SANTE", two.getConventionCode());
		assertEquals("PROMOTION", two.getSource());
		assertNull(price(3, 1, null).getDiscountPercentage(), "without the card: nothing");
	}

	@Test
	@DisplayName("Public bigger: kept; convention bigger: run 2; a tie (11.900 = 11.900): the public one")
	void publicConventionTie() {
		Promotion pub = f.onItem(f.percent("P-I1-10", PromotionScope.ITEM, 10), 1); // 100 HT, 19 %: 119 TTC, 11.900
		reserve(f.onFamily(f.percent("R-F1-8", PromotionScope.ITEM_FAMILY, 8), f1), 1L);
		assertEquals(pub.getId(), price(1, 1, "MS-0001").getPromotionId(), "public 10 % > reserved 8 %");
		f.promotions.removeIf(p -> "R-F1-8".equals(p.getCode()));
		Promotion big = reserve(f.onFamily(f.percent("R-F1-25", PromotionScope.ITEM_FAMILY, 25), f1), 1L);
		assertEquals(big.getId(), price(1, 1, "MS-0001").getPromotionId(), "reserved 25 % > public 10 %");
		f.promotions.removeIf(p -> "R-F1-25".equals(p.getCode()));
		reserve(f.onFamily(f.fixed("R-F1-TIE", PromotionScope.ITEM_FAMILY, 11.9), f1), 1L);
		PriceCalculateResponseDTO tie = price(1, 1, "MS-0001");
		assertEquals(pub.getId(), tie.getPromotionId(), "a tie keeps the public one");
		assertNull(tie.getConventionId());
	}

	@Test
	@DisplayName("A percentage against a fixed amount, in money on the line: 1 piece, fixed 15 > 11.900; 3 pieces, 35.700 > 15")
	void percentAgainstFixed() {
		Promotion pub = f.onItem(f.percent("P-I1-10", PromotionScope.ITEM, 10), 1);
		Promotion fixed = reserve(f.onFamily(f.fixed("R-F1-15", PromotionScope.ITEM_FAMILY, 15), f1), 1L);
		PriceCalculateResponseDTO one = price(1, 1, "MS-0001");
		assertEquals(fixed.getId(), one.getPromotionId());
		assertEquals(15.0, one.getDiscountAmount());
		assertEquals(pub.getId(), price(1, 3, "MS-0001").getPromotionId(), "3 x 119 = 357: 10 % = 35.700 > 15");
	}

	@Test
	@DisplayName("An ERP discount inside each run as before: the reserved one compared with the line's final public price")
	void erpDiscount() {
		f.erpDiscount.put(3L, 15.0);
		reserve(f.onFamily(f.percent("R-F2-12", PromotionScope.ITEM_FAMILY, 12), f2), 1L);
		PriceCalculateResponseDTO a = price(3, 1, "MS-0001");
		assertEquals("SALES_DISCOUNT", a.getSource(), "ERP 15 % beats the reserved 12 % (inside run 2, and in money)");
		assertNull(a.getConventionId());
		f.promotions.removeIf(p -> "R-F2-12".equals(p.getCode()));
		reserve(f.onFamily(f.percent("R-F2-20", PromotionScope.ITEM_FAMILY, 20), f2), 1L);
		assertEquals(20.0, price(3, 1, "MS-0001").getDiscountPercentage());
		f.clearance.put(4L, 20.0);
		PriceCalculateResponseDTO clearance = price(4, 1, "MS-0001");
		assertEquals(20.0, clearance.getUnitPrice(), "the clearance price is both runs' starting price");
		assertEquals(20.0, clearance.getDiscountPercentage());
	}

	@Test
	@DisplayName("Ticket discount: reserved 20 TND > public 5 % of 300 (15); public 5 % of 500 (25) > 20; a tie: public")
	void ticketDiscount() {
		Promotion pub = f.percent("C-5", PromotionScope.CART, 5);
		Promotion res = reserve(f.fixed("R-CART20", PromotionScope.CART, 20), 1L);
		List<CartCalculateRequestDTO.CartItemDTO> cart = Arrays.asList(line(1, 1, 100), line(2, 2, 50));
		CartCalculateResponseDTO small = f.engine.calculateCartPromotion(300.0, cart, codes(), null, "MS-0001");
		assertEquals(res.getId(), small.getPromotionId());
		assertEquals(20.0, small.getCartDiscountAmount());
		assertEquals(1L, small.getConventionId());
		assertEquals("MIN-SANTE", small.getConventionCode());
		CartCalculateResponseDTO big = f.engine.calculateCartPromotion(500.0, cart, codes(), null, "MS-0001");
		assertEquals(pub.getId(), big.getPromotionId());
		assertNull(big.getConventionId());
		CartCalculateResponseDTO tie = f.engine.calculateCartPromotion(400.0, cart, codes(), null, "MS-0001");
		assertEquals(pub.getId(), tie.getPromotionId(), "5 % of 400 = 20 = 20: public");
		assertEquals(pub.getId(), f.engine.calculateCartPromotion(300.0, cart, codes(), null, null).getPromotionId(),
				"no card: the public one");
	}

	@Test
	@DisplayName("3.7.0: a ticket discount of half a millime is rounded half up once, the total from it (5 % of 113.050)")
	void ticketDiscountToTheMillime() {
		f.percent("C-5", PromotionScope.CART, 5);
		List<CartCalculateRequestDTO.CartItemDTO> cart = Arrays.asList(line(1, 1, 100));
		CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(113.05, cart, codes(), null, null);
		assertEquals(5.653, answer.getCartDiscountAmount(), "5.6525 half up, as the sale saves it (the till showed 5.652)");
		assertEquals(107.397, answer.getFinalTotal(), "113.050 - 5.653: the lines less the discount shown");
	}

	// ─── The lines kept on run 1 ────────────────────────────────────

	@Test
	@DisplayName("A public free group keeps its lines, the 0-free one too, when the reserved promotion makes the cart pay more; 3.12.0 (A2): they leave it when the cart then pays less")
	void freeGroupKept() {
		Promotion group = f.onGroup(f.free("P-GRP21", PromotionScope.ITEM_GROUP, 2, 1), 3, 4);
		Promotion reserved = reserve(f.onFamily(f.percent("R-F2", PromotionScope.ITEM_FAMILY, 20), f2), 1L);
		List<CartCalculateRequestDTO.CartItemDTO> cart = Arrays.asList(line(3, 2, 40), line(4, 1, 30));
		// 2 x 40 + 30: the group gives the 30 (80 to pay), 20 % on all would leave 88
		Map<Long, PriceCalculateResponseDTO> lines = lines(f.engine.calculateCartPromotion(200.0, cart, codes(), null,
				"MS-0001"));
		assertEquals(group.getId(), lines.get(3L).getPromotionId());
		assertEquals(0, lines.get(3L).getFreeQuantity().intValue(), "the group line given 0: kept");
		assertNull(lines.get(3L).getConventionId());
		assertEquals(group.getId(), lines.get(4L).getPromotionId());
		assertEquals(1, lines.get(4L).getFreeQuantity().intValue());
		PriceCalculateResponseDTO asked = f.engine.calculateItemPrice(3L, BigDecimal.valueOf(2), null, codes(), cart, "MS-0001");
		assertEquals(group.getId(), asked.getPromotionId(), "asked alone with the cart: kept too");
		assertNull(asked.getConventionId());

		reserved.setDiscountPercentage(50.0); // 50 % on all leaves 55: less than 80, the two lines leave the group
		lines = lines(f.engine.calculateCartPromotion(200.0, cart, codes(), null, "MS-0001"));
		for (long id : new long[] { 3, 4 }) {
			assertEquals(reserved.getId(), lines.get(id).getPromotionId(), "line of item " + id);
			assertEquals(1L, lines.get(id).getConventionId().longValue());
			assertEquals(50.0, lines.get(id).getDiscountPercentage());
			assertTrue(lines.get(id).getFreeQuantity() == null || lines.get(id).getFreeQuantity() == 0, "no free piece any more");
		}
		asked = f.engine.calculateItemPrice(3L, BigDecimal.valueOf(2), null, codes(), cart, "MS-0001");
		assertEquals(reserved.getId(), asked.getPromotionId(), "asked alone with the cart: the same");
		lines = lines(f.engine.calculateCartPromotion(200.0, cart, codes(), null, null));
		assertEquals(group.getId(), lines.get(4L).getPromotionId(), "without the card: the group, as before");
		assertEquals(1, lines.get(4L).getFreeQuantity().intValue());
	}

	@Test
	@DisplayName("A line a public cross-product benefit reaches keeps run 1; the others of the cart take run 2")
	void crossProductKept() {
		Promotion cross = f.onItem(f.promotion("X-5x2-2", PromotionScope.ITEM), 5);
		cross.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		cross.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		cross.setMinimumQuantity(2);
		cross.setDiscountPercentage(50.0);
		cross.setGetItem(f.items.get(2L));
		reserve(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1), 1L);
		List<CartCalculateRequestDTO.CartItemDTO> cart = Arrays.asList(line(5, 2, 20), line(2, 1, 50), line(1, 1, 100));
		CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(250.0, cart, codes(), null, "MS-0001");
		assertEquals(cross.getId(), answer.getCrossProductAdjustments().get(0).getPromotionId());
		Map<Long, PriceCalculateResponseDTO> lines = lines(answer);
		assertNull(lines.get(2L).getConventionId(), "reached by the public cross-product: kept");
		assertNull(lines.get(2L).getDiscountPercentage(), "its own price stays public (the till applies the cross 50 %)");
		assertEquals(1L, lines.get(1L).getConventionId(), "the other F1 line: the reserved 30 %");
		assertNull(f.engine.calculateItemPrice(2L, BigDecimal.ONE, null, codes(), cart, "MS-0001").getConventionId());
		assertEquals(30.0, f.engine.calculateItemPrice(2L, BigDecimal.ONE, null, codes(), null, "MS-0001")
				.getDiscountPercentage(), "alone (no cross-product): reserved");
	}

	@Test
	@DisplayName("Kept lines are not counted in a reserved \"from 3 pieces\": 3 x C (free group) + 2 x D: D has 2 pieces, not 5")
	void keptNotCounted() {
		f.onGroup(f.free("P-GRP21", PromotionScope.ITEM_GROUP, 2, 1), 3);
		Promotion from3 = reserve(f.onFamily(f.percent("R-F2-3P", PromotionScope.ITEM_FAMILY, 20), f2), 1L);
		from3.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		from3.setMinimumQuantity(3);
		Map<Long, PriceCalculateResponseDTO> lines = lines(f.engine.calculateCartPromotion(200.0,
				Arrays.asList(line(3, 3, 40), line(4, 2, 30)), codes(), null, "MS-0001"));
		assertNull(lines.get(4L).getConventionId(), "2 pieces of D only: below 3");
		lines = lines(f.engine.calculateCartPromotion(200.0, Arrays.asList(line(3, 3, 40), line(4, 3, 30)), codes(), null,
				"MS-0001"));
		assertEquals(from3.getId(), lines.get(4L).getPromotionId(), "3 pieces of D: from 3 pieces");
	}

	// ─── Conventions, codes, days and hours ─────────────────────────

	@Test
	@DisplayName("Two families at 30 % on one convention; two conventions, a card of each")
	void familiesAndConventions() {
		reserve(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1), 1L);
		reserve(f.onFamily(f.percent("R-F2-30", PromotionScope.ITEM_FAMILY, 30), f2), 1L);
		reserve(f.onFamily(f.percent("X-F1-40", PromotionScope.ITEM_FAMILY, 40), f1), 5L);
		Map<Long, PriceCalculateResponseDTO> lines = lines(f.engine.calculateCartPromotion(300.0,
				Arrays.asList(line(1, 1, 100), line(3, 1, 40), line(5, 1, 20)), codes(), null, "MS-0001"));
		assertEquals(30.0, lines.get(1L).getDiscountPercentage());
		assertEquals(30.0, lines.get(3L).getDiscountPercentage());
		assertEquals("MIN-SANTE", lines.get(3L).getConventionCode());
		assertNull(lines.get(5L).getConventionId(), "no family: nothing reserved");
		PriceCalculateResponseDTO other = price(1, 1, "BX-0001");
		assertEquals(40.0, other.getDiscountPercentage());
		assertEquals("BANQUE-X", other.getConventionCode());
		assertNull(price(3, 1, "BX-0001").getConventionId(), "BANQUE-X has nothing on F2");
	}

	@Test
	@DisplayName("A reserved promotion requiring a code: the card AND the code; the code alone or the card alone: nothing")
	void reservedCode() {
		Promotion coded = reserve(f.onFamily(f.percent("MS25", PromotionScope.ITEM_FAMILY, 25), f1), 1L);
		coded.setRequiresCode(true);
		assertEquals(25.0, f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, codes("MS25"), null, "MS-0001")
				.getDiscountPercentage());
		assertNull(f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, codes(), null, "MS-0001").getDiscountPercentage());
		assertNull(f.engine.calculateItemPrice(1L, BigDecimal.ONE, null, codes("MS25"), null, null).getDiscountPercentage());
		Map<String, Object> without = f.engine.validatePromoCode("MS25", null);
		assertEquals(false, without.get("valid"));
		assertEquals("RESERVED_TO_CONVENTION", without.get("reason"));
		assertEquals("MIN-SANTE", without.get("conventionCode"));
		assertEquals("RESERVED_TO_CONVENTION", f.engine.validatePromoCode("MS25", "BX-0001").get("reason"));
		Map<String, Object> with = f.engine.validatePromoCode("MS25", "MS-0001");
		assertEquals(true, with.get("valid"));
		assertEquals(1L, with.get("conventionId"));
		enabled = false;
		assertEquals("RESERVED_TO_CONVENTION", f.engine.validatePromoCode("MS25", "MS-0001").get("reason"));
	}

	@Test
	@DisplayName("A reserved promotion keeps its days and hours: another day, or a window already over, gives nothing")
	void daysAndHours() {
		Promotion other = reserve(f.onFamily(f.percent("R-DAY", PromotionScope.ITEM_FAMILY, 30), f1), 1L);
		other.setDayOfWeek(TODAY.plusDays(1).getDayOfWeek().name());
		assertNull(price(1, 1, "MS-0001").getConventionId(), "not today");
		other.setDayOfWeek(TODAY.getDayOfWeek().name());
		assertEquals(30.0, price(1, 1, "MS-0001").getDiscountPercentage(), "today");
		other.setTimeStart(LocalTime.MIN);
		other.setTimeEnd(LocalTime.MIN);
		assertNull(price(1, 1, "MS-0001").getConventionId(), "the window 00:00-00:00 is over");
	}

	@Test
	@DisplayName("No active reserved promotion: one count, no run 2, the convention said; a reserved one inactive or ended")
	void noReservedPromotion() {
		Promotion off = reserve(f.onFamily(f.percent("R-OFF", PromotionScope.ITEM_FAMILY, 30), f1), 1L);
		off.setActive(false);
		Promotion ended = reserve(f.onFamily(f.percent("R-ENDED", PromotionScope.ITEM_FAMILY, 30), f1), 1L);
		ended.setEndDate(TODAY.minusDays(1));
		f.calls.clear();
		PriceCalculateResponseDTO a = price(1, 1, "MS-0001");
		assertEquals("MIN-SANTE", a.getConvention().getCode());
		assertNull(a.getConventionId());
		assertEquals(1, f.calls.get("findActiveReservedTo").intValue());
	}

	// ─── Speed ──────────────────────────────────────────────────────

	@Test
	@DisplayName("Speed: a 20-line cart, with a card against without (in memory; the real times on store B)")
	void speed() {
		reserve(f.onFamily(f.percent("R-F1-30", PromotionScope.ITEM_FAMILY, 30), f1), 1L);
		reserve(f.onFamily(f.percent("R-F2-30", PromotionScope.ITEM_FAMILY, 30), f2), 1L);
		f.onItem(f.percent("P-I1-10", PromotionScope.ITEM, 10), 1);
		List<CartCalculateRequestDTO.CartItemDTO> cart = new ArrayList<>();
		for (int i = 0; i < 20; i++) {
			long id = 100 + i;
			f.item(id, i % 2 == 0 ? f1 : f2, 10 + i);
			cart.add(line(id, 1 + i % 3, 10 + i));
		}
		for (int i = 0; i < 50; i++) { // warm up
			f.engine.calculateCartPromotion(500.0, cart, codes(), null, null);
			f.engine.calculateCartPromotion(500.0, cart, codes(), null, "MS-0001");
		}
		long without = time(() -> f.engine.calculateCartPromotion(500.0, cart, codes(), null, null));
		long with = time(() -> f.engine.calculateCartPromotion(500.0, cart, codes(), null, "MS-0001"));
		System.out.printf("B2 speed (in memory, 200 cart passes of 20 lines): without a card %d ms, with %d ms%n", without, with);
		CartCalculateResponseDTO answer = f.engine.calculateCartPromotion(500.0, cart, codes(), null, "MS-0001");
		assertEquals(20, answer.getLineResults().size());
		assertTrue(answer.getLineResults().stream().allMatch(l -> l.getConventionId() != null));
	}

	private static long time(Runnable run) {
		long start = System.nanoTime();
		for (int i = 0; i < 200; i++) {
			run.run();
		}
		return (System.nanoTime() - start) / 1_000_000;
	}

	// ─── Helpers ────────────────────────────────────────────────────

	private PriceCalculateResponseDTO price(long itemId, int quantity, String card) {
		return f.engine.calculateItemPrice(itemId, BigDecimal.valueOf(quantity), null, codes(), null, card);
	}

	private static Map<Long, PriceCalculateResponseDTO> lines(CartCalculateResponseDTO answer) {
		return answer.getLineResults().stream().collect(Collectors.toMap(PriceCalculateResponseDTO::getItemId, l -> l,
				(a, b) -> a, LinkedHashMap::new));
	}

	private static Promotion reserve(Promotion p, Long conventionId) {
		p.setConventionId(conventionId);
		return p;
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

	private void card(String number, long conventionId, ConventionCardStatus status) {
		ConventionCard card = new ConventionCard();
		card.setCardNumber(number);
		card.setStatus(status);
		card.setConvention(conventions.get(conventionId));
		cards.put(number, card);
	}

	private ConventionResolver resolver() {
		ConventionCardRepository cardRepository = PromotionEngineFixture.stub(ConventionCardRepository.class, (method, a) -> {
			if ("findWithConventionByCardNumber".equals(method)) {
				cardQueries++;
				return Optional.ofNullable(cards.get(a[0]));
			}
			return PromotionEngineFixture.UNHANDLED;
		});
		ConventionRepository conventionRepository = PromotionEngineFixture.stub(ConventionRepository.class, (method, a) ->
				"findById".equals(method) ? Optional.ofNullable(conventions.get(a[0])) : PromotionEngineFixture.UNHANDLED);
		return new ConventionResolver(cardRepository, conventionRepository, () -> enabled, () -> TODAY);
	}
}
