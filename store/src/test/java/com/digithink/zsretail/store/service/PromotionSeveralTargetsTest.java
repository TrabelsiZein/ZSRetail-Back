package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionTarget;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.service.PromotionTargetRule;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.10.0 (docs/modules/promotion.md, "Several targets of the same level"): the engine on a promotion with several
 * families, sub-families, sections or catégories: the cascade's order, one promotion a line, the pieces of every target
 * counted together, the free pieces, a cross-product benefit, the members' and the conventions' runs. The families are
 * ZEN's: "Homme" is one family in each catégorie.
 */
class PromotionSeveralTargetsTest {

	private static final String CARD = "MS-0001";

	private PromotionEngineFixture f;
	private ItemFamily vetements;
	private ItemFamily chaussures;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		vetements = PromotionEngineFixture.family(1, "VET-M");
		chaussures = PromotionEngineFixture.family(2, "CHA-M");
		f.item(1, vetements, 100.0);
		f.item(2, chaussures, 60.0);
		f.item(3, PromotionEngineFixture.family(3, "ACC-M"), 40.0);
		f.item(4, PromotionEngineFixture.family(4, "FRA-M"), 80.0);
		f.item(5, PromotionEngineFixture.family(5, "VET-F"), 50.0);
		f.item(6, null, 30.0);
	}

	@Test
	@DisplayName("Four families on one promotion: an item of each has it, an item of another family or of none has not")
	void fourFamilies() {
		Promotion homme = on(f.percent("HOMME", PromotionScope.ITEM_FAMILY, 20), "VET-M", "CHA-M", "ACC-M", "FRA-M");
		for (long id = 1; id <= 4; id++) {
			assertEquals(homme.getId(), price(id, 1).getPromotionId(), "item " + id);
			assertEquals(20.0, price(id, 1).getDiscountPercentage());
		}
		assertNull(price(5, 1).getPromotionId());
		assertNull(price(6, 1).getPromotionId());
		CartCalculateResponseDTO cart = cart(line(1, 1, 100), line(4, 2, 80), line(5, 1, 50));
		assertEquals(Arrays.asList(homme.getId(), homme.getId(), null), promotionIds(cart));
	}

	@Test
	@DisplayName("The cascade: item > group > section > sub-family > family > catégorie > all items, each level on several targets")
	void cascade() {
		Item item = f.items.get(1L);
		item.setItemSubFamily(subFamily(11, "VET-M-1"));
		item.setSectionCode("S1");
		item.setCategoryCode("VET");
		Map<String, Promotion> byLevel = new LinkedHashMap<>();
		byLevel.put("item", f.onItem(f.percent("ITEM", PromotionScope.ITEM, 1), 1));
		byLevel.put("group", f.onGroup(f.percent("GROUP", PromotionScope.ITEM_GROUP, 2), 1, 2));
		byLevel.put("section", on(f.percent("SECTION", PromotionScope.SECTION, 3), "S1", "S2"));
		byLevel.put("sub-family", on(f.percent("SUB", PromotionScope.ITEM_SUBFAMILY, 4), "VET-M-1", "CHA-M-1"));
		byLevel.put("family", on(f.percent("FAMILY", PromotionScope.ITEM_FAMILY, 5), "VET-M", "CHA-M"));
		byLevel.put("catégorie", on(f.percent("CAT", PromotionScope.CATEGORY, 6), "VET", "CHA"));
		byLevel.put("all", f.percent("ALL", PromotionScope.ALL_ITEMS, 7));
		byLevel.forEach((level, promotion) -> {
			assertEquals(promotion.getId(), price(1, 1).getPromotionId(), level);
			promotion.setActive(false);
		});
		assertNull(price(1, 1).getPromotionId());
	}

	@Test
	@DisplayName("One target and several at the same level: the priority, then the value, as between two of one target")
	void sameLevel() {
		Promotion one = f.onFamily(f.percent("ONE", PromotionScope.ITEM_FAMILY, 10), vetements);
		Promotion several = on(f.percent("SEVERAL", PromotionScope.ITEM_FAMILY, 20), "VET-M", "CHA-M");
		assertEquals(several.getId(), price(1, 1).getPromotionId());
		one.setPriority(1);
		assertEquals(one.getId(), price(1, 1).getPromotionId(), "the priority is absolute");
		assertEquals(several.getId(), price(2, 1).getPromotionId());
	}

	@Test
	@DisplayName("\"Buy 3\" over two families: two of one and one of the other are three; the third family never counts")
	void buyThreeOverTwoFamilies() {
		Promotion three = on(f.percent("3", PromotionScope.ITEM_FAMILY, 30), "VET-M", "CHA-M");
		three.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		three.setMinimumQuantity(3);
		assertEquals(Arrays.asList(three.getId(), three.getId()), promotionIds(cart(line(1, 2, 100), line(2, 1, 60))));
		assertEquals(Arrays.asList(null, null), promotionIds(cart(line(1, 1, 100), line(2, 1, 60))));
		assertEquals(Arrays.asList(null, null, null), promotionIds(cart(line(1, 1, 100), line(2, 1, 60), line(5, 5, 50))));
		PriceCalculateResponseDTO scanned = f.engine.calculateItemPrice(2L, BigDecimal.ONE, null, codes(),
				Arrays.asList(line(1, 2, 100), line(2, 1, 60)));
		assertEquals(three.getId(), scanned.getPromotionId(), "the line scanned, with the cart around it");
		assertNull(price(2, 1).getPromotionId(), "alone");
	}

	@Test
	@DisplayName("Buy 2 get 1 over two families: the cheapest of the three is free, one promotion on each line")
	void freeOverTwoFamilies() {
		Promotion free = on(f.free("2+1", PromotionScope.ITEM_FAMILY, 2, 1), "VET-M", "CHA-M");
		CartCalculateResponseDTO cart = cart(line(1, 2, 100), line(2, 1, 60));
		assertEquals(Arrays.asList(free.getId(), free.getId()), promotionIds(cart));
		assertEquals(0, cart.getLineResults().get(0).getFreeQuantity());
		assertEquals(1, cart.getLineResults().get(1).getFreeQuantity());
	}

	@Test
	@DisplayName("Buy 2 of either family, get another item cheaper: the pieces of both count")
	void crossProduct() {
		Promotion cross = on(f.percent("CROSS", PromotionScope.ITEM_FAMILY, 50), "VET-M", "CHA-M");
		cross.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		cross.setMinimumQuantity(2);
		cross.setGetItem(f.items.get(5L));
		CartCalculateResponseDTO cart = cart(line(1, 1, 100), line(2, 1, 60), line(5, 1, 50));
		assertEquals(1, cart.getCrossProductAdjustments().size());
		assertEquals(1, cart.getCrossProductAdjustments().get(0).getEntitledUnits());
		assertEquals(0, cart(line(1, 1, 100), line(3, 1, 40), line(5, 1, 50)).getCrossProductAdjustments().size());
	}

	@Test
	@DisplayName("For loyalty members or for a convention, on several families: to its member or its card only")
	void memberAndConvention() throws Exception {
		Promotion member = on(f.percent("MEMBER", PromotionScope.ITEM_FAMILY, 20), "VET-M", "CHA-M");
		member.setMemberOnly(true);
		Promotion reserved = on(f.percent("RESERVED", PromotionScope.ITEM_FAMILY, 30), "VET-M", "CHA-M");
		reserved.setConventionId(1L);
		LoyaltyMember active = new LoyaltyMember();
		active.setId(1L);
		active.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> active, LoyaltyProgram::new, () -> true));
		f.inject("conventionResolver", resolver());

		assertNull(price(2, 1).getPromotionId());
		assertEquals(member.getId(), price(2, 1L, null).getPromotionId());
		assertEquals(reserved.getId(), price(2, 1L, CARD).getPromotionId());
		assertNull(price(5, 1L, CARD).getPromotionId());
	}

	@Test
	@DisplayName("With a promo code, on several families: to every line of them, the other lines unchanged")
	void promoCode() {
		Promotion coded = on(f.percent("HOMME10", PromotionScope.ITEM_FAMILY, 10), "VET-M", "CHA-M");
		coded.setRequiresCode(true);
		assertNull(price(1, 1).getPromotionId());
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(210.0,
				Arrays.asList(line(1, 1, 100), line(2, 1, 60), line(5, 1, 50)), codes("HOMME10"), null, null, null);
		assertEquals(Arrays.asList(coded.getId(), coded.getId(), null), promotionIds(cart));
	}

	@Test
	@DisplayName("A cart of a promotion on one target never reads the list of targets (no query for today's promotions)")
	void oneTargetReadsNoList() {
		Promotion one = new Promotion() {
			@Override
			public Set<PromotionTarget> getTargets() {
				throw new AssertionError("the list of targets is read");
			}
		};
		one.setId(900L);
		one.setCode("ONE");
		one.setName("ONE");
		one.setPriority(0);
		one.setRequiresCode(false);
		one.setActive(true);
		one.setScope(PromotionScope.ITEM_FAMILY);
		one.setItemFamily(chaussures);
		one.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		one.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		one.setDiscountPercentage(10.0);
		one.setMinimumQuantity(2);
		f.promotions.add(one);
		assertEquals(Arrays.asList(null, one.getId()), promotionIds(cart(line(1, 1, 100), line(2, 2, 60))));
	}

	// ─── The divisions ──────────────────────────────────────────

	@Test
	@DisplayName("A division: above all items, below the catégorie; an item of another division or of none has it not")
	void divisionInTheCascade() {
		f.items.get(1L).setDivisionCode("HOMME");
		f.items.get(2L).setDivisionCode("HOMME");
		f.items.get(5L).setDivisionCode("FEMME");
		vetements.setCategoryCode("VET"); // the catégorie of item 1, through its famille
		Promotion division = on(f.percent("DIV", PromotionScope.DIVISION, 30), "HOMME");
		Promotion category = on(f.percent("CAT", PromotionScope.CATEGORY, 10), "VET", "CHA");
		Promotion all = f.percent("ALL", PromotionScope.ALL_ITEMS, 40);
		assertEquals(category.getId(), price(1, 1).getPromotionId(), "the catégorie wins, though it gives less");
		assertEquals(division.getId(), price(2, 1).getPromotionId(), "the division before all items");
		assertEquals(all.getId(), price(5, 1).getPromotionId(), "another division");
		assertEquals(all.getId(), price(6, 1).getPromotionId(), "no division");
		assertEquals(Arrays.asList(category.getId(), division.getId(), all.getId()),
				promotionIds(cart(line(1, 1, 100), line(2, 1, 60), line(5, 1, 50))));
		category.setActive(false);
		assertEquals(division.getId(), price(1, 1).getPromotionId());
	}

	@Test
	@DisplayName("Several divisions: \"buy 3\" counts their pieces together, as the buy side of \"buy A, get B\"")
	void severalDivisions() {
		f.items.get(1L).setDivisionCode("HOMME");
		f.items.get(5L).setDivisionCode("FEMME");
		f.items.get(3L).setDivisionCode("ENFANT");
		Promotion three = on(f.percent("3", PromotionScope.DIVISION, 30), "HOMME", "FEMME");
		three.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		three.setMinimumQuantity(3);
		assertEquals(Arrays.asList(three.getId(), three.getId()), promotionIds(cart(line(1, 1, 100), line(5, 2, 50))));
		assertEquals(Arrays.asList(null, null), promotionIds(cart(line(1, 1, 100), line(3, 2, 40))));
		three.setGetItem(f.items.get(6L));
		assertEquals(1, cart(line(1, 1, 100), line(5, 2, 50), line(6, 1, 30)).getCrossProductAdjustments().size());
	}

	@Test
	@DisplayName("Items without a division (EMTOP, Happyness): the divisions are never read")
	void noDivisionNoRead() {
		f.percent("ALL", PromotionScope.ALL_ITEMS, 10);
		price(1, 1);
		cart(line(1, 1, 100), line(6, 1, 30));
		assertNull(f.calls.get("findActiveByDivisionCode"));
	}

	// ─── Helpers ─────────────────────────────────────────────────

	static Promotion on(Promotion p, String... codes) {
		p.setTargets(PromotionTargetRule.targets(p.getScope(), Arrays.asList(codes)));
		return p;
	}

	private static ItemSubFamily subFamily(long id, String code) {
		ItemSubFamily s = new ItemSubFamily();
		s.setId(id);
		s.setCode(code);
		return s;
	}

	private static ConventionResolver resolver() {
		Convention convention = new Convention();
		convention.setId(1L);
		convention.setCode("MS");
		convention.setName("Ministère");
		convention.setStatus(ConventionStatus.ACTIVE);
		convention.setStartDate(LocalDate.now().minusDays(10));
		ConventionCard card = new ConventionCard();
		card.setId(1L);
		card.setCardNumber(CARD);
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(convention);
		return new ConventionResolver(
				PromotionEngineFixture.stub(ConventionCardRepository.class,
						(method, a) -> "findWithConventionByCardNumber".equals(method) ? Optional.of(card)
								: PromotionEngineFixture.UNHANDLED),
				PromotionEngineFixture.stub(ConventionRepository.class,
						(method, a) -> "findById".equals(method) ? Optional.of(convention) : PromotionEngineFixture.UNHANDLED),
				() -> true, LocalDate::now);
	}

	private PriceCalculateResponseDTO price(long itemId, int quantity) {
		return f.engine.calculateItemPrice(itemId, BigDecimal.valueOf(quantity), null, codes());
	}

	private PriceCalculateResponseDTO price(long itemId, Long member, String card) {
		return f.engine.calculateItemPrice(itemId, BigDecimal.ONE, null, codes(), null, card, member);
	}

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		return f.engine.calculateCartPromotion(1000.0, Arrays.asList(lines), codes(), null, null, null);
	}

	private static List<Long> promotionIds(CartCalculateResponseDTO cart) {
		return cart.getLineResults().stream().map(PriceCalculateResponseDTO::getPromotionId).collect(Collectors.toList());
	}
}
