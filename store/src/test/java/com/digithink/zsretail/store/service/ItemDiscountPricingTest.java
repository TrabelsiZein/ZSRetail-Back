package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.PromotionOfItemDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/**
 * 3.12.0 (ZEN), a discount per item in the price calculation (docs/modules/pricing.md, "A discount per item"). Every amount is
 * VAT included; item 1 costs 100. Each cart is priced twice, by the cart pass and line by line with the cart around it (POST
 * /price-calculate), and must give the same answers.
 */
class ItemDiscountPricingTest {

	private static final LocalDate TODAY = LocalDate.now();

	private PromotionEngineFixture f;
	private ItemFamily family;
	private Long member;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		family = PromotionEngineFixture.family(1, "F1");
		item(1, 100);
	}

	// ─── Against a promotion ───────────────────────────────────────

	@Test
	@DisplayName("20 % alone: 80. A promotion of 10: 80; of 20: 80, the item's; of 40: 60, the promotion's")
	void againstAPercentage() {
		f.itemDiscount("I1", 20);
		assertPaid(80, line(1, 1));
		assertEquals("SALES_DISCOUNT", answer(1).getSource());
		assertEquals(20.0, answer(1).getDiscountPercentage());
		assertEquals(Math.round(100 / 1.19 * 1e6), Math.round(answer(1).getUnitPrice() * 1e6), "the unit price is not touched");
		Promotion p = percentOnItem(10);
		assertPaid(80, line(1, 1));
		p.setDiscountPercentage(20.0);
		assertPaid(80, line(1, 1));
		assertEquals("SALES_DISCOUNT", answer(1).getSource());
		assertNull(answer(1).getPromotionId());
		p.setDiscountPercentage(40.0);
		assertPaid(60, line(1, 1));
		assertEquals("PROMOTION", answer(1).getSource());
	}

	@Test
	@DisplayName("A ticket promotion of 10 % comes after, on the total: 72")
	void ticketPromotion() {
		f.itemDiscount("I1", 20);
		f.percent("CART", PromotionScope.CART, 10);
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(paid(cart(line(1, 1)), line(1, 1)),
				Arrays.asList(line(1, 1)), codes(), null);
		assertEquals(72.0, cart.getFinalTotal());
	}

	@Test
	@DisplayName("Remise supplémentaire: 50 then 20 is 60: beats 55 (40, PROMOTION), ties 60 (40, SALES_DISCOUNT)")
	void extraPercentage() {
		Promotion p = percentOnItem(50);
		p.setExtraDiscountPercentage(20.0);
		p.setExtraStartDate(TODAY);
		f.itemDiscount("I1", 55);
		assertPaid(40, line(1, 1));
		assertEquals("PROMOTION", answer(1).getSource());
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("60"));
		assertPaid(40, line(1, 1));
		assertEquals("SALES_DISCOUNT", answer(1).getSource());
	}

	@Test
	@DisplayName("A fixed amount of 30 on the line against 20 %: 2 pieces: 160, the item's; 1 piece: 70, the promotion's")
	void fixedAmount() {
		f.itemDiscount("I1", 20);
		f.onItem(f.fixed("FIX", PromotionScope.ITEM, 30), 1);
		assertPaid(160, line(1, 2));
		assertEquals("SALES_DISCOUNT", answer(2).getSource());
		assertPaid(70, line(1, 1));
		assertEquals("PROMOTION", answer(1).getSource());
	}

	@Test
	@DisplayName("59.900 with 33.38898164 %: 39.900 for one piece, 119.700 for three")
	void eightDecimals() {
		item(2, 59.9);
		f.itemDiscount("I2", 33.38898164);
		assertPaid(39.9, line(2, 1));
		assertPaid(119.7, line(2, 3));
	}

	@Test
	@DisplayName("The ERP number at 20, one variant at 30: that variant 70, the others 80")
	void erpNumber() {
		f.items.get(1L).setNavItemNo("N1");
		item(2, 100).setNavItemNo("N1");
		f.itemDiscount("N1", 20);
		f.itemDiscount("I2", 30);
		assertPaid(80, line(1, 1));
		assertPaid(70, line(2, 1));
		assertPaid(150, line(1, 1), line(2, 1));
	}

	@Test
	@DisplayName("Dates: 30 % from tomorrow waits: 80; from today: 70; 20 % permanent then 30 % ended yesterday: 100")
	void dates() {
		f.itemDiscount("I1", 20, TODAY.minusDays(9), null);
		f.itemDiscount("I1", 30, TODAY.plusDays(1), null);
		assertPaid(80, line(1, 1));
		f.itemDiscounts.get(1).setStartDate(TODAY);
		assertPaid(70, line(1, 1));
		f.itemDiscounts.get(1).setStartDate(TODAY.minusDays(5));
		f.itemDiscounts.get(1).setEndDate(TODAY.minusDays(1));
		assertPaid(100, line(1, 1));
	}

	@Test
	@DisplayName("With the ERP's discount: the higher of the two")
	void withTheErpDiscount() {
		f.itemDiscount("I1", 20);
		f.erpDiscount.put(1L, 15.0);
		assertPaid(80, line(1, 1));
		f.erpDiscount.put(1L, 25.0);
		assertPaid(75, line(1, 1));
	}

	@Test
	@DisplayName("Loyalty members and conventions: their price against the item's, the better one, a tie the item's")
	void members() throws Exception {
		Promotion p = percentOnItem(30);
		p.setMemberOnly(true);
		withMember();
		f.itemDiscount("I1", 20);
		assertPaid(70, line(1, 1));
		assertEquals("PROMOTION", answer(1).getSource());
		p.setDiscountPercentage(20.0);
		assertPaid(80, line(1, 1));
		assertEquals("SALES_DISCOUNT", answer(1).getSource());
		member = null;
		p.setDiscountPercentage(30.0);
		assertPaid(80, line(1, 1));
	}

	// ─── "Buy N, get M free" ───────────────────────────────────────

	@Test
	@DisplayName("3 pieces, 2 + 1 free: 40 % is 180, no free piece; 20 % is 200 with one free piece")
	void freeOnOneLine() {
		Promotion offer = f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), 1);
		f.itemDiscount("I1", 40);
		assertPaid(180, line(1, 3));
		assertEquals("SALES_DISCOUNT", answer(3).getSource());
		assertNull(answer(3).getFreeQuantity());
		assertNull(answer(3).getFreePromotionId());
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("20"));
		assertPaid(200, line(1, 3));
		assertEquals("PROMOTION", answer(3).getSource());
		assertEquals(1, answer(3).getFreeQuantity());
		assertEquals(offer.getId(), answer(3).getPromotionId());
	}

	@Test
	@DisplayName("4 pieces, 2 + 2 free, 50 %: 200 both ways, the tie to the item's: SALES_DISCOUNT, no free piece")
	void freeTie() {
		f.onItem(f.free("2+2", PromotionScope.ITEM, 2, 2), 1);
		f.itemDiscount("I1", 50);
		assertPaid(200, line(1, 4));
		assertEquals("SALES_DISCOUNT", answer(4).getSource());
		assertNull(answer(4).getFreeQuantity());
	}

	@Test
	@DisplayName("2 + 1 on a group: X at 60 % x 2 leaves it (80), Y x 3 without a discount keeps it (40): 120")
	void freeOnAGroupApart() {
		item(2, 20);
		Promotion offer = f.onGroup(f.free("G", PromotionScope.ITEM_GROUP, 2, 1), 1, 2);
		f.itemDiscount("I1", 60);
		CartCalculateResponseDTO cart = assertPaid(120, line(1, 2), line(2, 3));
		PriceCalculateResponseDTO x = cart.getLineResults().get(0), y = cart.getLineResults().get(1);
		assertEquals("SALES_DISCOUNT", x.getSource());
		assertNull(x.getPromotionId());
		assertEquals(offer.getId(), y.getPromotionId());
		assertEquals(1, y.getFreeQuantity());
		assertPaid(120, line(2, 3), line(1, 2));
	}

	@Test
	@DisplayName("The same group, X at 5 % x 2, Y x 1: the offer wins, 200: Y free, X at full price")
	void freeOnAGroupTogether() {
		item(2, 20);
		f.onGroup(f.free("G", PromotionScope.ITEM_GROUP, 2, 1), 1, 2);
		f.itemDiscount("I1", 5);
		CartCalculateResponseDTO cart = assertPaid(200, line(1, 2), line(2, 1));
		assertEquals(1, cart.getLineResults().get(1).getFreeQuantity());
		assertEquals("PROMOTION", cart.getLineResults().get(0).getSource());
		assertNull(cart.getLineResults().get(0).getDiscountPercentage());
	}

	@Test
	@DisplayName("The lines left go on to the next levels, and that counts: X 30 % x 1, Y x 2 at 40: 10 % for Y, 142 (not 180)")
	void whatTheOthersGetCounts() {
		item(2, 40);
		f.onGroup(f.free("G", PromotionScope.ITEM_GROUP, 2, 1), 1, 2);
		f.percent("ALL", PromotionScope.ALL_ITEMS, 10);
		f.itemDiscount("I1", 32);
		// (a) one Y free: 140 of 180; (b) X 68 + Y 80 less 10 %: 72 = 140: a tie, the item's
		CartCalculateResponseDTO cart = assertPaid(140, line(1, 1), line(2, 2));
		assertEquals("SALES_DISCOUNT", cart.getLineResults().get(0).getSource());
		assertEquals(10.0, cart.getLineResults().get(1).getDiscountPercentage());
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("31.9"));
		cart = assertPaid(140, line(1, 1), line(2, 2));
		assertEquals("PROMOTION", cart.getLineResults().get(0).getSource(), "one millime more: the offer");
	}

	@Test
	@DisplayName("5 pieces, 4 + 1 on the item, its own 5 %, 30 % on the famille: 400; the offer is left for the item's discount, never for the famille")
	void neverForAWiderPromotion() {
		f.onItem(f.free("4+1", PromotionScope.ITEM, 4, 1), 1);
		Promotion family = f.percent("FAM", PromotionScope.ALL_ITEMS, 30);
		f.itemDiscount("I1", 5);
		assertPaid(400, line(1, 5)); // 350 until step 4 (decision of 23/12, withdrawn)
		assertEquals("4+1", answer(5).getPromotionCode());
		assertPaid(70, line(1, 1)); // no free piece yet: the famille's
		assertEquals(family.getId(), answer(1).getPromotionId());
		family.setDiscountPercentage(3.0);
		assertPaid(400, line(1, 5));
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("25"));
		assertPaid(375, line(1, 5));
		assertEquals("SALES_DISCOUNT", answer(5).getSource());
	}

	@Test
	@DisplayName("A wider free promotion does not take the line that leaves: 4 pieces, 3 + 1 on the item, 1 + 1 for all, at 40 % and 60 %")
	void aWiderOfferBehind() {
		Promotion narrow = f.onItem(f.free("3+1", PromotionScope.ITEM, 3, 1), 1);
		Promotion wide = f.free("1+1", PromotionScope.ALL_ITEMS, 1, 1);
		f.itemDiscount("I1", 40);
		assertPaid(240, line(1, 4)); // 3 + 1: 300; 40 %: 240; never 1 + 1 (200)
		assertEquals("SALES_DISCOUNT", answer(4).getSource());
		assertPaid(100, line(1, 2)); // 3 + 1 gives nothing yet: 1 + 1
		assertEquals(wide.getId(), answer(2).getPromotionId());
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("60"));
		assertPaid(160, line(1, 4));
		assertEquals("SALES_DISCOUNT", answer(4).getSource());
		f.itemDiscounts.clear();
		assertPaid(300, line(1, 4));
		assertEquals(narrow.getId(), answer(4).getPromotionId());
	}

	@Test
	@DisplayName("Another promotion of the same target: never at a lower priority (400), taken at the same one (350)")
	void sameTarget() {
		Promotion offer = f.onItem(f.free("4+1", PromotionScope.ITEM, 4, 1), 1);
		offer.setPriority(5);
		percentOnItem(30);
		f.itemDiscount("I1", 5);
		assertPaid(400, line(1, 5));
		offer.setPriority(0);
		assertPaid(350, line(1, 5));
	}

	@Test
	@DisplayName("Two offers in one cart, each compared for itself")
	void twoOffers() {
		item(2, 100);
		f.onItem(f.free("A", PromotionScope.ITEM, 2, 1), 1);
		f.onItem(f.free("B", PromotionScope.ITEM, 2, 1), 2);
		f.itemDiscount("I1", 40);
		f.itemDiscount("I2", 20);
		CartCalculateResponseDTO cart = assertPaid(380, line(1, 3), line(2, 3));
		assertEquals("SALES_DISCOUNT", cart.getLineResults().get(0).getSource());
		assertEquals(1, cart.getLineResults().get(1).getFreeQuantity());
	}

	@Test
	@DisplayName("An ERP discount never leaves a free offer, a table used for other items or not")
	void erpDiscountAsBefore() {
		item(2, 100);
		f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), 1);
		f.erpDiscount.put(1L, 60.0);
		assertPaid(200, line(1, 3));
		f.itemDiscount("I2", 10);
		assertPaid(200, line(1, 3));
		assertPaid(290, line(1, 3), line(2, 1));
		f.itemDiscount("I1", 50);
		assertPaid(200, line(1, 3)); // the ERP's 60 % is the higher: it is the line's discount, and it never leaves
	}

	@Test
	@DisplayName("\"One more piece free\": not sent when the item's percentage would still win with it; sent when the piece would be free")
	void hint() {
		Promotion offer = f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), 1);
		f.itemDiscount("I1", 40);
		assertPaid(120, line(1, 2));
		assertNull(answer(2).getFreePromotionId());
		assertNull(answer(2).getFreeQuantityAvailable());
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("20"));
		assertPaid(160, line(1, 2));
		assertEquals(offer.getId(), answer(2).getFreePromotionId());
		assertEquals(1, answer(2).getFreeQuantityAvailable());

		// 2 + 2 at 40 %: at 3 pieces 120 off against one free (100); the 4th makes two free (200 against 160): said
		offer.setFreeQuantity(2);
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("40"));
		assertPaid(180, line(1, 3));
		assertEquals("SALES_DISCOUNT", answer(3).getSource());
		assertEquals(offer.getId(), answer(3).getFreePromotionId());
		assertEquals(1, answer(3).getFreeQuantityAvailable());
		assertEquals(0, answer(3).getFreeQuantity());
		assertPaid(200, line(1, 4));
	}

	@Test
	@DisplayName("On a group: the hint stays for the lines still in the offer, and goes when its piece would not be free")
	void hintOnAGroup() {
		item(2, 20);
		f.onGroup(f.free("G", PromotionScope.ITEM_GROUP, 2, 1), 1, 2);
		f.itemDiscount("I1", 60);
		CartCalculateResponseDTO cart = assertPaid(120, line(1, 2), line(2, 2)); // Y's third is free, X apart
		assertNull(cart.getLineResults().get(0).getFreePromotionId());
		assertEquals(1, cart.getLineResults().get(1).getFreeQuantityAvailable());
		cart = assertPaid(60, line(1, 1), line(2, 1)); // one more Y: 20 off with the offer, 60 with X's percentage
		assertNull(cart.getLineResults().get(0).getFreePromotionId());
		assertNull(cart.getLineResults().get(1).getFreePromotionId());
	}

	@Test
	@DisplayName("A member's price reaches a line that left the free offer; topic 3, A2: and a line the offer kept, when the cart then pays less")
	void memberAfterTheOffer() throws Exception {
		f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), 1);
		Promotion p = percentOnItem(50);
		p.setMemberOnly(true);
		withMember();
		f.itemDiscount("I1", 40);
		assertPaid(150, line(1, 3));
		// the item's 20 % alone would not take the line out of the "2+1" (240 against 200); before A2 the member paid 200 there.
		// The members' 50 % does: 150
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("20"));
		assertPaid(150, line(1, 3));
		// members' 30 %: 210, the "2+1" keeps the line
		p.setDiscountPercentage(30.0);
		assertPaid(200, line(1, 3));
	}

	// ─── Soldé ─────────────────────────────────────────────────────

	@Test
	@DisplayName("A promotion of 40 %: not soldé: 80 (100 without a percentage: 60); soldé only: 60 (without: 100)")
	void solde() {
		item(2, 100);
		f.itemDiscount("I1", 20);
		Promotion p = f.percent("P", PromotionScope.ALL_ITEMS, 40);
		p.setClearanceCondition(PromotionClearance.NOT_CLEARANCE);
		assertPaid(80, line(1, 1));
		assertPaid(60, line(2, 1));
		assertPaid(140, line(1, 1), line(2, 1));
		p.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY);
		assertPaid(60, line(1, 1));
		assertPaid(100, line(2, 1));
		assertPaid(160, line(1, 1), line(2, 1));
	}

	@Test
	@DisplayName("Soldé too: an ERP discount; never another promotion; only a percentage in force")
	void soldeWhat() {
		Promotion p = f.percent("P", PromotionScope.ALL_ITEMS, 40);
		p.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY);
		f.erpDiscount.put(1L, 10.0);
		assertPaid(60, line(1, 1));
		f.erpDiscount.clear();
		percentOnItem(5).setPriority(9);
		assertPaid(95, line(1, 1));
		f.promotions.remove(1);
		f.itemDiscount("I1", 20, TODAY.plusDays(1), null);
		assertPaid(100, line(1, 1));
		f.itemDiscounts.get(0).setStartDate(TODAY);
		assertPaid(60, line(1, 1));
	}

	@Test
	@DisplayName("\"Buy A, get B\" on the soldé articles: the articles bought are looked at, by their percentage too")
	void soldeBought() {
		item(2, 100);
		Promotion cross = f.percent("X", PromotionScope.ALL_ITEMS, 50);
		cross.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		cross.setMinimumQuantity(1);
		cross.setGetItem(f.items.get(2L));
		cross.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY);
		assertEquals(0, cart(line(1, 1), line(2, 1)).getCrossProductAdjustments().size());
		f.itemDiscount("I1", 20);
		assertEquals(1, cart(line(1, 1), line(2, 1)).getCrossProductAdjustments().size());
	}

	// ─── An item in clearance ──────────────────────────────────────

	@Test
	@DisplayName("Clearance, public 19.500, sold 7.000: the better of the two prices, never both")
	void clearance() {
		clearanceItem();
		assertPaid(7, line(2, 1));
		f.itemDiscount("I2", 28.71794872); // 13.900
		assertPaid(7, line(2, 1));
		assertNull(priced(line(2, 1)).getDiscountPercentage());
		assertEquals("BASE_PRICE", priced(line(2, 1)).getSource());
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("20"));
		assertPaid(7, line(2, 1));
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("70"));
		assertPaid(5.85, line(2, 1));
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("74.35897436")); // 5.000
		assertPaid(5, line(2, 1));
		assertEquals(28.57142857, priced(line(2, 1)).getDiscountPercentage());
		assertEquals("SALES_DISCOUNT", priced(line(2, 1)).getSource());
		assertPaid(10, line(2, 2));
	}

	@Test
	@DisplayName("Clearance, 5.000 asked: a promotion of 40 % is off the clearance price, 4.200; of 10 %: 5.000, the item's")
	void clearanceAgainstAPromotion() {
		clearanceItem();
		f.itemDiscount("I2", 74.35897436);
		Promotion p = f.onItem(f.percent("P", PromotionScope.ITEM, 40), 2);
		assertPaid(4.2, line(2, 1));
		assertEquals("PROMOTION", priced(line(2, 1)).getSource());
		p.setDiscountPercentage(10.0);
		assertPaid(5, line(2, 1));
		assertEquals("SALES_DISCOUNT", priced(line(2, 1)).getSource());
	}

	@Test
	@DisplayName("Clearance: soldé whatever its percentage gives; one that gives nothing leaves no free offer; explained with the file's")
	void clearanceStaysSolde() {
		clearanceItem();
		f.itemDiscount("I2", 20);
		Promotion p = f.percent("P", PromotionScope.ALL_ITEMS, 40);
		p.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY);
		assertPaid(4.2, line(2, 1));
		p.setClearanceCondition(PromotionClearance.NOT_CLEARANCE);
		assertPaid(7, line(2, 1));
		ItemPromotionsExplanationDTO e = f.engine.explainItemPromotions(2L, BigDecimal.ONE, null, codes(), new ArrayList<>(),
				null, null);
		assertEquals(BigDecimal.valueOf(20.0), e.getItemDiscount().getPercentage());
		assertFalse(e.getItemDiscount().isApplied());
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("70"));
		e = f.engine.explainItemPromotions(2L, BigDecimal.ONE, null, codes(), new ArrayList<>(), null, null);
		assertEquals(new BigDecimal("70"), e.getItemDiscount().getPercentage());
		assertTrue(e.getItemDiscount().isApplied());
		f.itemDiscounts.get(0).setPercentage(new BigDecimal("20"));
		f.promotions.clear();
		f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), 2);
		assertPaid(14, line(2, 3));
	}

	/** Item 2: 19.500, in clearance at 7.000, before VAT as ZEN's head office sends them. */
	private void clearanceItem() {
		Item item = f.item(2, family, 5.88235);
		item.setClearance(true);
		item.setPublicPrice(16.38655);
	}

	// ─── The queries ───────────────────────────────────────────────

	@Test
	@DisplayName("One query for a line, one for all the lines of a cart, whatever the offers, the conditions and the member")
	void queries() throws Exception {
		item(2, 20);
		item(3, 50);
		f.itemDiscount("I1", 40);
		f.onGroup(f.free("G", PromotionScope.ITEM_GROUP, 2, 1), 1, 2);
		f.percent("P", PromotionScope.ALL_ITEMS, 10).setClearanceCondition(PromotionClearance.CLEARANCE_ONLY);
		Promotion cross = f.percent("X", PromotionScope.ALL_ITEMS, 50);
		cross.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		cross.setMinimumQuantity(1);
		cross.setGetItem(f.items.get(3L));
		cross.setClearanceCondition(PromotionClearance.CLEARANCE_ONLY);
		percentOnItem(30).setMemberOnly(true);
		withMember();
		f.itemDiscountQueries = 0;
		cart(line(1, 3), line(2, 3), line(3, 1));
		assertEquals(1, f.itemDiscountQueries, "the cart pass");
		f.itemDiscountQueries = 0;
		priced(line(1, 3), line(1, 3), line(2, 3), line(3, 1));
		assertEquals(1, f.itemDiscountQueries, "a line with the cart around it");
		f.itemDiscountQueries = 0;
		priced(line(1, 3));
		assertEquals(1, f.itemDiscountQueries, "a line alone");
	}

	@Test
	@DisplayName("A percentage reads no promotion more than an empty table; in a free offer: no wider level")
	void promotionReads() {
		item(2, 20);
		percentOnItem(10);
		cart(line(1, 3), line(2, 3));
		java.util.Map<String, Integer> empty = new java.util.HashMap<>(f.calls);
		f.calls.clear();
		f.itemDiscount("I1", 5);
		cart(line(1, 3), line(2, 3));
		assertEquals(empty, f.calls);
		f.promotions.clear();
		f.itemDiscounts.clear();
		f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), 1);
		f.calls.clear();
		cart(line(1, 3));
		java.util.Map<String, Integer> offerOnly = new java.util.HashMap<>(f.calls);
		f.itemDiscount("I1", 50);
		f.calls.clear();
		cart(line(1, 3));
		f.calls.remove("findActiveCrossProductPromotions"); // an item at its own discount: the "buy A, get B", once
		offerOnly.remove("findActiveCrossProductPromotions");
		assertEquals(offerOnly, f.calls);
		assertFalse(f.calls.containsKey("findActiveByItemFamilyId"));
	}

	// ─── The explanation ───────────────────────────────────────────

	@Test
	@DisplayName("The explanation: the percentage in force, its dates, whether it is the line's discount; nothing without one")
	void explained() {
		assertNull(explain(1).getItemDiscount());
		f.itemDiscount("I1", 20, TODAY.minusDays(1), TODAY.plusDays(5));
		Promotion p = percentOnItem(10);
		ItemPromotionsExplanationDTO e = explain(1);
		assertEquals(BigDecimal.valueOf(20.0), e.getItemDiscount().getPercentage());
		assertEquals(TODAY.minusDays(1), e.getItemDiscount().getStartDate());
		assertEquals(TODAY.plusDays(5), e.getItemDiscount().getEndDate());
		assertTrue(e.getItemDiscount().isApplied());
		assertEquals("ERP_DISCOUNT_BETTER", e.getPromotions().get(0).getReason());
		p.setDiscountPercentage(40.0);
		assertFalse(explain(1).getItemDiscount().isApplied());
		assertEquals(p.getId(), explain(1).getAppliedPromotionId());
		p.setDiscountPercentage(10.0);
		f.erpDiscount.put(1L, 30.0);
		assertFalse(explain(1).getItemDiscount().isApplied(), "the ERP's is the higher");
	}

	@Test
	@DisplayName("The explanation of a free offer left: the discount is better; a wider promotion is kept away by the offer, its discount higher or not")
	void explainedFreeOffer() {
		Promotion offer = f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), 1);
		Promotion all = f.percent("ALL", PromotionScope.ALL_ITEMS, 10);
		f.itemDiscount("I1", 40);
		ItemPromotionsExplanationDTO e = explain(3);
		assertTrue(e.getItemDiscount().isApplied());
		e.getPromotions().forEach(row -> assertEquals("ERP_DISCOUNT_BETTER", row.getReason(), row.getCode()));
		assertEquals(2, e.getPromotions().size());
		all.setDiscountPercentage(50.0);
		e = explain(3);
		assertNull(e.getAppliedPromotionId());
		assertTrue(e.getItemDiscount().isApplied());
		for (PromotionOfItemDTO row : e.getPromotions()) {
			boolean wide = row.getPromotionId().equals(all.getId());
			assertEquals(wide ? "MORE_PRECISE_TARGET" : "ERP_DISCOUNT_BETTER", row.getReason());
			assertEquals(wide ? offer.getId() : null, row.getBeatenById());
		}
		all.setClearanceCondition(PromotionClearance.NOT_CLEARANCE);
		assertTrue(explain(3).getPromotions().stream().anyMatch(row -> "CLEARANCE_NOT_MET".equals(row.getReason())));
	}

	@Test
	@DisplayName("1,000 drawn carts: a line priced by itself is the cart pass's line, no reason unexplained, a hint is always true")
	void drawnCarts() throws Exception {
		java.util.Random random = new java.util.Random(312);
		int apart = 0, hints = 0;
		for (int n = 0; n < 1000; n++) {
			setUp();
			item(2, 60);
			item(3, 20);
			for (long id = 1; id <= 3; id++) {
				if (random.nextInt(3) > 0) {
					f.itemDiscount("I" + id, 5 * (1 + random.nextInt(14)));
				}
				if (random.nextInt(6) == 0) {
					f.erpDiscount.put(id, 5.0 * (1 + random.nextInt(14)));
				}
			}
			Promotion offer = f.free("FREE", PromotionScope.ITEM_GROUP, 1 + random.nextInt(3), 1 + random.nextInt(2));
			f.onGroup(offer, random.nextBoolean() ? new long[] { 1, 2, 3 } : new long[] { 1, 3 });
			boolean two = random.nextBoolean(); // a second offer may take the hinted piece, as before 3.12.0
			if (two) {
				f.onItem(f.free("ONE", PromotionScope.ITEM, 2, 1), 1 + random.nextInt(3));
			}
			if (random.nextBoolean()) {
				Promotion all = f.percent("ALL", PromotionScope.ALL_ITEMS, 5 * (1 + random.nextInt(10)));
				all.setClearanceCondition(PromotionClearance.values()[random.nextInt(3)]);
				all.setMinimumQuantity(random.nextBoolean() ? null : 3);
			}
			if (random.nextInt(4) == 0) {
				f.fixed("FIX", PromotionScope.ALL_ITEMS, 5 * (1 + random.nextInt(8))).setPriority(1);
			}
			List<CartItemDTO> drawn = new ArrayList<>();
			for (long id = 1; id <= 3; id++) {
				if (random.nextInt(4) > 0) {
					drawn.add(line(id, 1 + random.nextInt(6)));
				}
			}
			java.util.Collections.shuffle(drawn, random);
			CartItemDTO[] lines = drawn.toArray(new CartItemDTO[0]);
			CartCalculateResponseDTO cart = cart(lines);
			assertPaid(paid(cart, lines), lines);
			for (int i = 0; i < lines.length; i++) {
				PriceCalculateResponseDTO result = cart.getLineResults().get(i);
				apart += "SALES_DISCOUNT".equals(result.getSource()) && lines[i].getQuantity().intValue() > 2 ? 1 : 0;
				f.engine.explainItemPromotions(lines[i].getItemId(), lines[i].getQuantity(), null, codes(), drawn, null, null)
						.getPromotions().forEach(row -> assertFalse("UNEXPLAINED".equals(row.getReason()), row.getCode()));
				int missing = result.getFreeQuantityAvailable() == null ? 0 : result.getFreeQuantityAvailable();
				if (missing > 0 && !two) {
					hints++;
					CartItemDTO[] scanned = lines.clone();
					scanned[i] = line(lines[i].getItemId(), lines[i].getQuantity().intValue() + missing);
					Long of = result.getFreePromotionId();
					assertTrue(freePieces(cart(scanned), of) > freePieces(cart, of), 
							"the hinted piece is free, cart " + n);
				}
			}
		}
		assertTrue(apart > 100 && hints > 100, apart + " lines at their percentage, " + hints + " hints");
	}

	/** The free pieces this promotion gives in the cart. */
	private static int freePieces(CartCalculateResponseDTO cart, Long promotionId) {
		return cart.getLineResults().stream().filter(r -> promotionId.equals(r.getPromotionId()) && r.getFreeQuantity() != null)
				.mapToInt(PriceCalculateResponseDTO::getFreeQuantity).sum();
	}

	// ─── Helpers ───────────────────────────────────────────────────

	private Item item(long id, double priceWithVat) {
		return f.item(id, family, priceWithVat / 1.19);
	}

	private Promotion percentOnItem(double percentage) {
		return f.onItem(f.percent("P" + f.promotions.size(), PromotionScope.ITEM, percentage), 1);
	}

	private void withMember() throws Exception {
		LoyaltyMember m = new LoyaltyMember();
		m.setId(1L);
		m.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> m, LoyaltyProgram::new, () -> true));
		member = 1L;
	}

	private CartItemDTO line(long id, int quantity) {
		return new CartItemDTO(id, BigDecimal.valueOf(quantity), f.items.get(id).getUnitPrice());
	}

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		return f.engine.calculateCartPromotion(1.0, Arrays.asList(lines), codes(), null, null, member);
	}

	private PriceCalculateResponseDTO priced(CartItemDTO line, CartItemDTO... cart) {
		return f.engine.calculateItemPrice(line.getItemId(), line.getQuantity(), null, codes(), Arrays.asList(cart), null, member);
	}

	/** Item 1 alone. */
	private PriceCalculateResponseDTO answer(int quantity) {
		return priced(line(1, quantity));
	}

	private ItemPromotionsExplanationDTO explain(int quantity) {
		return f.engine.explainItemPromotions(1L, BigDecimal.valueOf(quantity), null, codes(), new ArrayList<>(), null, member);
	}

	private double paid(CartCalculateResponseDTO cart, CartItemDTO... lines) {
		double total = 0;
		for (int i = 0; i < lines.length; i++) {
			total += Quantities.roundAmount(PromotionCalculationService.paidTtc(cart.getLineResults().get(i),
					f.items.get(lines[i].getItemId()), lines[i].getQuantity()));
		}
		return Quantities.roundAmount(total);
	}

	/** What the cart pays, by the cart pass; and each line priced with the cart around it gives the same answer. */
	private CartCalculateResponseDTO assertPaid(double expected, CartItemDTO... lines) {
		CartCalculateResponseDTO cart = cart(lines);
		assertEquals(expected, paid(cart, lines));
		List<PriceCalculateResponseDTO> results = cart.getLineResults();
		for (int i = 0; i < lines.length; i++) {
			PriceCalculateResponseDTO one = priced(lines[i], lines);
			one.setAcrossLines(Boolean.TRUE.equals(one.getAcrossLines())); // a line alone does not say it
			assertEquals(results.get(i), one, "line " + i + " priced by itself and in the cart pass");
		}
		return cart;
	}
}
