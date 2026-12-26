package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.LinkedOfferDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"), offer 4b: "for N pieces of A, one piece of B free or
 * at a percentage". Prices VAT included (19 %). Famille A: item 1 is 60, 2 is 40, 3 is 30. Famille B: item 4 is 80, 5 is 50.
 * No famille: item 6 is 100, 7 is 20.
 */
class PromotionLinkedEngineTest {

	private static final double[] PRICES = { 60, 40, 30, 80, 50, 100, 20 };
	private static final long MEMBER = 1L;
	private static final ObjectMapper JSON = new ObjectMapper();

	private PromotionEngineFixture f;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
		ItemFamily a = PromotionEngineFixture.family(1, "FA"), b = PromotionEngineFixture.family(2, "FB");
		for (int i = 0; i < PRICES.length; i++) {
			f.item(i + 1, i < 3 ? a : i < 5 ? b : null, PRICES[i] / 1.19);
		}
	}

	/** For n pieces of famille A, one piece of famille B: free, or at a percentage. */
	private Promotion aGivesB(int n, Double percentage) {
		Promotion p = f.linked("A-B", n, percentage);
		f.part(p, PromotionPartRole.BUY, PromotionPartLevel.ITEM_FAMILY, "FA");
		return f.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM_FAMILY, "FB");
	}

	/** For n pieces of famille A, one more piece of famille A. */
	private Promotion aGivesA(int n, Double percentage) {
		Promotion p = f.linked("A-A", n, percentage);
		f.part(p, PromotionPartRole.BUY, PromotionPartLevel.ITEM_FAMILY, "fa "); // as the database compares it
		return f.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM_FAMILY, "FA");
	}

	@Test
	@DisplayName("60 + 40 of A, 80 + 50 of B at -50 %, N = 2: 205: the cheapest piece of B; one amount for the line, under the offer")
	void forNOfAOneOfB() throws Exception {
		Promotion p = aGivesB(2, 50.0);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(4, 1), line(5, 1) };
		assertEquals(205.0, paid(lines), 1e-9);
		CartCalculateResponseDTO cart = cart(lines);
		PriceCalculateResponseDTO gift = cart.getLineResults().get(3);
		assertEquals(25.0, gift.getDiscountAmount());
		assertNull(gift.getDiscountPercentage());
		assertEquals(p.getId(), gift.getPromotionId());
		assertEquals("PROMOTION", gift.getSource());
		assertEquals(PromotionType.LINKED_OFFER.name(), gift.getPromotionType());
		assertEquals(1, gift.getGiftQuantity());
		assertEquals(50.0, gift.getGiftPercentage());
		assertNull(gift.getFreeQuantity());
		assertTrue(gift.getAcrossLines());
		for (int i = 0; i < 3; i++) {
			assertNull(cart.getLineResults().get(i).getGiftQuantity(), "line " + i);
			assertNull(cart.getLineResults().get(i).getPromotionId(), "the pieces that buy, and the other piece of B, are untouched");
		}
		LinkedOfferDTO said = cart.getLinkedOffers().get(0);
		assertEquals(1, cart.getLinkedOffers().size());
		assertEquals(p.getId(), said.getPromotionId());
		assertEquals("PERCENTAGE_DISCOUNT", said.getBenefitType());
		assertEquals(50.0, said.getDiscountPercentage());
		assertEquals("A-B", said.getGiftLabel(), "no label: the promotion's name");
		assertEquals(1, said.getGiven());
		assertEquals(0, said.getAvailable());
		assertEquals(0, said.getTypedDiscount());
		assertEquals(0, said.getKeptOwnPrice());
	}

	@Test
	@DisplayName("Free: the piece is a free piece of its line, under freePromotionId; repeated: one piece of B for each N of A")
	void freeAndRepeated() {
		Promotion p = aGivesB(2, null);
		p.setGiftLabel("un article B");
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(4, 1), line(5, 1) };
		assertEquals(180.0, paid(lines), 1e-9);
		CartCalculateResponseDTO cart = cart(lines);
		PriceCalculateResponseDTO gift = cart.getLineResults().get(3);
		assertEquals(1, gift.getFreeQuantity());
		assertEquals(p.getId(), gift.getFreePromotionId());
		assertEquals(1, gift.getGiftQuantity());
		assertNull(gift.getGiftPercentage());
		assertNull(gift.getDiscountAmount());
		assertEquals("un article B", cart.getLinkedOffers().get(0).getGiftLabel());
		assertEquals("FREE_QUANTITY", cart.getLinkedOffers().get(0).getBenefitType());
		// 4 pieces of A: two gifts, the two pieces of B
		assertEquals(60 + 60 + 40 + 40.0, paid(line(1, 2), line(2, 2), line(4, 1), line(5, 1)), 1e-9);
		// 5 pieces of A: still two; 6: three, the third still to add
		assertEquals(60 * 3 + 40 * 2.0, paid(line(1, 3), line(2, 2), line(4, 1), line(5, 1)), 1e-9);
		CartItemDTO[] six = { line(1, 3), line(2, 3), line(4, 1), line(5, 1) };
		assertEquals(60 * 3 + 40 * 3.0, paid(six), 1e-9);
		assertEquals(2, cart(six).getLinkedOffers().get(0).getGiven());
		assertEquals(1, cart(six).getLinkedOffers().get(0).getAvailable(), "one more piece of B would be free");
		// two gifts on one line of 3 pieces at 50: 50 paid
		CartItemDTO[] oneLine = { line(1, 2), line(2, 2), line(5, 3) };
		assertEquals(200 + 50.0, paid(oneLine), 1e-9);
		assertEquals(2, cart(oneLine).getLineResults().get(2).getFreeQuantity());
		assertEquals(2, cart(oneLine).getLineResults().get(2).getGiftQuantity());
	}

	@Test
	@DisplayName("Nothing bought, nothing said; N of A without a piece of B: nothing given, one piece to add")
	void notBoughtOrNothingToGive() throws Exception {
		aGivesB(2, 50.0);
		CartItemDTO[] one = { line(1, 1), line(5, 1) };
		assertEquals(110.0, paid(one), 1e-9);
		assertNull(cart(one).getLinkedOffers());
		assertFalse(JSON.writeValueAsString(cart(one)).contains("linkedOffers"), "the answer of before");
		assertFalse(JSON.writeValueAsString(cart(one)).contains("gift"));
		CartItemDTO[] noB = { line(1, 1), line(2, 1), line(6, 1) };
		assertEquals(200.0, paid(noB), 1e-9);
		LinkedOfferDTO said = cart(noB).getLinkedOffers().get(0);
		assertEquals(0, said.getGiven());
		assertEquals(1, said.getAvailable());
		// a cart of one line that buys: the same message
		assertEquals(1, cart(line(1, 2)).getLinkedOffers().get(0).getAvailable());
		assertEquals(120.0, paid(line(1, 2)), 1e-9);
		assertNull(cart(line(1, 1)).getLinkedOffers());
		// a quantity not whole never buys nor is given
		assertNull(cart(line(1, "1.5"), line(2, "0.5"), line(5, 1)).getLinkedOffers());
	}

	@Test
	@DisplayName("A and B the same group, N = 2, -50 %: 60 + 40 + 30 = 115; 6 pieces at 60 = 300; a piece is never both bought and given")
	void sameGroup() {
		aGivesA(2, 50.0);
		CartItemDTO[] three = { line(1, 1), line(2, 1), line(3, 1) };
		assertEquals(115.0, paid(three), 1e-9);
		assertEquals(15.0, cart(three).getLineResults().get(2).getDiscountAmount());
		assertEquals(300.0, paid(line(1, 6)), 1e-9, "one line of 6 pieces");
		assertEquals(300.0, paid(line(1, 3), line(1, 3)), 1e-9, "two lines of 3 pieces");
		assertEquals(300.0, paid(line(1, 4), line(1, 2)), 1e-9);
		// 2 pieces: none is given, one more would be; 5 pieces: one, and one more would be
		CartItemDTO[] two = { line(1, 1), line(2, 1) };
		assertEquals(100.0, paid(two), 1e-9);
		assertEquals(1, cart(two).getLinkedOffers().get(0).getAvailable());
		assertEquals(270.0, paid(line(1, 5)), 1e-9);
		assertEquals(1, cart(line(1, 5)).getLinkedOffers().get(0).getGiven());
		assertEquals(1, cart(line(1, 5)).getLinkedOffers().get(0).getAvailable());
		// 4 pieces: one gift, the cheapest piece: 60 + 60 + 40 + 15
		assertEquals(175.0, paid(line(1, 2), line(2, 1), line(3, 1)), 1e-9);
		// with a piece that is of B only: it is given too, when it is the cheapest that leaves A complete
		f.promotions.clear();
		Promotion p = f.linked("A-AB", 2, null);
		f.part(p, PromotionPartRole.BUY, PromotionPartLevel.ITEM_FAMILY, "FA");
		f.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM_FAMILY, "FA");
		f.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I7");
		assertEquals(100.0, paid(line(1, 1), line(2, 1), line(7, 1)), 1e-9, "60 + 40 buy the piece at 20");
		assertEquals(60 + 40 + 30.0, paid(line(1, 1), line(2, 1), line(3, 1), line(7, 1)), 1e-9, "one gift: the piece at 20");
	}

	@Test
	@DisplayName("A discount typed by hand on the cheapest piece of B: no gift, and it is said; the dearer piece is not given instead")
	void typedDiscount() {
		aGivesB(2, 50.0);
		CartItemDTO cheap = line(5, 1);
		cheap.setManualDiscount(true);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(4, 1), cheap };
		CartCalculateResponseDTO cart = cart(lines);
		assertEquals(230.0, f.paid(cart, lines), 1e-9, "every line at its price: the till takes the typed discount off");
		for (PriceCalculateResponseDTO line : cart.getLineResults()) {
			assertNull(line.getGiftQuantity());
			assertNull(line.getPromotionId());
		}
		LinkedOfferDTO said = cart.getLinkedOffers().get(0);
		assertEquals(0, said.getGiven());
		assertEquals(1, said.getTypedDiscount());
		assertEquals(5L, said.getTypedDiscountItemId());
		assertEquals("Item 5", said.getTypedDiscountItemName());
		assertEquals(0, said.getAvailable(), "the offer is used");
		// the typed discount on the dearer piece changes nothing
		CartItemDTO dear = line(4, 1);
		dear.setManualDiscount(true);
		CartItemDTO[] other = { line(1, 1), line(2, 1), dear, line(5, 1) };
		assertEquals(205.0, f.paid(cart(other), other), 1e-9);
		// a typed discount on a piece of A: it still buys
		CartItemDTO typedA = line(1, 1);
		typedA.setManualDiscount(true);
		CartItemDTO[] third = { typedA, line(2, 1), line(4, 1), line(5, 1) };
		assertEquals(205.0, f.paid(cart(third), third), 1e-9);
	}

	@Test
	@DisplayName("Never on a line an N+M, a progressive promotion or a \"buy A, get B\" has: the gift goes to the cheapest piece of the other lines")
	void lineTaken() {
		aGivesB(2, null);
		Promotion free = f.onItem(f.free("2+1", PromotionScope.ITEM, 2, 1), 5);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(4, 1), line(5, 3) };
		CartCalculateResponseDTO cart = cart(lines);
		assertEquals(100.0 + 0 + 100, f.paid(cart, lines), 1e-9, "item 5: 2 paid, 1 free by its own promotion; item 4: the gift");
		assertEquals(free.getId(), cart.getLineResults().get(3).getFreePromotionId());
		assertEquals(1, cart.getLineResults().get(2).getGiftQuantity());
		assertEquals(paid(lines), f.paid(cart, lines), 1e-9);
		// the line of the N+M below its free piece is not taken: the gift is its cheapest piece
		CartItemDTO[] below = { line(1, 1), line(2, 1), line(4, 1), line(5, 2) };
		assertEquals(100.0 + 80 + 50, paid(below), 1e-9);
		f.promotions.remove(free);
		Promotion steps = f.onItem(f.progressive("STEPS", PromotionScope.ITEM, "2:50", PromotionAfterLast.KEEP_LAST), 5);
		CartItemDTO[] two = { line(1, 1), line(2, 1), line(4, 1), line(5, 2) };
		assertEquals(100.0 + 0 + 75, paid(two), 1e-9, "item 5: 50 + 25; item 4: the gift");
		f.promotions.remove(steps);
		// item 7 gives item 5 at -10 %: the line of item 5 has it, the gift goes to item 4
		Promotion cross = f.onItem(f.percent("7-5", PromotionScope.ITEM, 10), 7);
		cross.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		cross.setMinimumQuantity(1);
		cross.setGetItem(f.items.get(5L));
		CartItemDTO[] three = { line(1, 1), line(2, 1), line(4, 1), line(5, 1), line(7, 1) };
		assertEquals(100.0 + 0 + 45 + 20, paid(three), 1e-9);
	}

	private static String keptOn(CartCalculateResponseDTO cart) {
		return cart.getLinkedOffers().get(0).getKeptOwnPriceItemId() + " " + cart.getLinkedOffers().get(0).getKeptOwnPriceItemName();
	}

	@Test
	@DisplayName("A gift piece whose own promotion is better keeps it, and the offer is used; at a percentage, one discount per piece:"
			+ " the other pieces keep their own")
	void ownPromotion() {
		aGivesB(2, 50.0);
		Promotion own = f.onItem(f.percent("OWN", PromotionScope.ITEM, 60), 5);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(4, 1), line(5, 1) };
		CartCalculateResponseDTO cart = cart(lines);
		assertEquals(100.0 + 80 + 20, paid(lines), 1e-9, "the piece at 50 pays 20 by its own promotion; the piece at 80 is not given");
		assertEquals(own.getId(), cart.getLineResults().get(3).getPromotionId());
		assertNull(cart.getLineResults().get(3).getGiftQuantity());
		assertEquals(1, cart.getLinkedOffers().get(0).getKeptOwnPrice());
		assertEquals("5 Item 5", keptOn(cart));
		assertEquals(0, cart.getLinkedOffers().get(0).getGiven());
		assertEquals(0, cart.getLinkedOffers().get(0).getAvailable());
		// 30 % of its own on 3 pieces at 50, one at -50 %: 35 + 35 + 25; at 10 %: 45 + 45 + 25; at 60 %, the line keeps its own
		CartItemDTO[] three = { line(1, 1), line(2, 1), line(5, 3) };
		assertEquals(100.0 + 60, paid(three), 1e-9);
		assertEquals(1, cart(three).getLinkedOffers().get(0).getKeptOwnPrice());
		assertEquals("5 Item 5", keptOn(cart(three)));
		own.setDiscountPercentage(30.0);
		assertEquals("null null", keptOn(cart(three)), "given: no line kept its own price");
		assertEquals(100.0 + 95, paid(three), 1e-9);
		own.setDiscountPercentage(10.0);
		assertEquals(100.0 + 115, paid(three), 1e-9);
		assertEquals(35.0, cart(three).getLineResults().get(2).getDiscountAmount());
		assertEquals(1, cart(three).getLineResults().get(2).getGiftQuantity());
		// the cheapest piece is the one that pays the least without the offer: item 4 at 80 with 50 % of its own pays 40
		own.setItem(f.items.get(4L));
		own.setDiscountPercentage(50.0);
		assertEquals(100.0 + 40 + 50, paid(lines), 1e-9, "the gift would give it 40 too: it keeps its own, the offer is used");
		// an amount once for the line stays whole on the other pieces (45 + 50 + 25), as beside a free gift; per piece, on each of them
		f.promotions.remove(own);
		Promotion five = f.onItem(f.fixed("FIVE", PromotionScope.ITEM, 5), 5);
		assertEquals(100.0 + 120, paid(three), 1e-9);
		CartItemDTO[] alone = { line(1, 1), line(2, 1), line(5, 1) };
		assertEquals(100.0 + 25, paid(alone), 1e-9, "no other piece: the better of the two, never both");
		five.setDiscountAmount(30.0);
		assertEquals(100.0 + 20, paid(alone), 1e-9);
		assertEquals(100.0 + 70 + 25, paid(three), 1e-9);
		five.setDiscountAmount(5.0);
		five.setDiscountPerPiece(true);
		assertEquals(100.0 + 115, paid(three), 1e-9);
		five.setDiscountAmount(30.0);
		assertEquals(100.0 + 60, paid(three), 1e-9, "20 a piece of its own, better than 25");
	}

	@Test
	@DisplayName("Zein's amounts of 2026-12-25: 3 B at 100, a member at -20 %, one free: 160; 2 B with their own 20 %, one free: 80; the same on"
			+ " one line or on several; 3 B with their own 20 %, a member's or a convention's, one at -50 %: 80 + 80 + 50 = 210")
	void oneDiscountPerPiece() throws Exception {
		member();
		Promotion p = f.linked("1-100", 1, null);
		f.part(p, PromotionPartRole.BUY, PromotionPartLevel.ITEM, "I7");
		f.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I6");
		Promotion members = f.onItem(f.percent("MEMBERS", PromotionScope.ITEM, 20), 6);
		members.setMemberOnly(true);
		CartItemDTO[] one = { line(7, 1), line(6, 3) }, split = { line(6, 1), line(7, 1), line(6, 1), line(6, 1) };
		CartCalculateResponseDTO cart = cart(MEMBER, one);
		assertEquals(20.0 + 160, f.paid(cart, one), 1e-9);
		assertEquals(20.0 + 160, f.paid(cart(MEMBER, split), split), 1e-9);
		PriceCalculateResponseDTO line = cart.getLineResults().get(1);
		assertEquals(members.getId(), line.getPromotionId(), "the paid pieces: the member's price");
		assertEquals(Boolean.TRUE, line.getMemberPrice());
		assertEquals(20.0, line.getDiscountPercentage());
		assertEquals(1, line.getFreeQuantity());
		assertEquals(p.getId(), line.getFreePromotionId());
		assertEquals(1, line.getGiftQuantity());
		assertEquals(20.0 + 200, f.paid(cart(null, one), one), 1e-9, "without the member");
		// an amount for members, once for the line or on each paid piece
		members.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.FIXED_DISCOUNT);
		members.setDiscountPercentage(null);
		members.setDiscountAmount(5.0);
		assertEquals(20.0 + 195, f.paid(cart(MEMBER, one), one), 1e-9);
		members.setDiscountPerPiece(true);
		assertEquals(20.0 + 190, f.paid(cart(MEMBER, one), one), 1e-9);
		// the best of the runs is worked out on the paid pieces: 50 off the line for everybody, 20 % for the member
		members.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PERCENTAGE_DISCOUNT);
		members.setDiscountPerPiece(null);
		members.setDiscountAmount(null);
		members.setDiscountPercentage(20.0);
		Promotion fifty = f.onItem(f.fixed("FIFTY", PromotionScope.ITEM, 50), 6);
		assertEquals(20.0 + 150, f.paid(cart(MEMBER, one), one), 1e-9, "3 pieces: 60 for the member; the 2 paid ones: 50 is more than 40");
		f.promotions.remove(fifty);
		f.promotions.remove(members);
		// the item's own discount, then a promotion
		for (int kind = 0; kind < 2; kind++) {
			if (kind == 0) {
				f.itemDiscount("I6", 20);
			} else {
				f.itemDiscounts.clear();
				f.onItem(f.percent("OWN", PromotionScope.ITEM, 20), 6);
			}
			CartItemDTO[] two = { line(7, 1), line(6, 2) }, apart = { line(6, 1), line(6, 1), line(7, 1) };
			assertEquals(20.0 + 80, paid(two), 1e-9);
			assertEquals(20.0 + 80, paid(apart), 1e-9);
			p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PERCENTAGE_DISCOUNT);
			p.setDiscountPercentage(50.0);
			assertEquals(20.0 + 210, paid(one), 1e-9);
			assertEquals(20.0 + 210, paid(split), 1e-9);
			PriceCalculateResponseDTO gift = cart(one).getLineResults().get(1);
			assertEquals("90.0 null " + p.getId() + " 1 50.0 null", gift.getDiscountAmount() + " " + gift.getDiscountPercentage() + " "
					+ gift.getPromotionId() + " " + gift.getGiftQuantity() + " " + gift.getGiftPercentage() + " " + gift.getMemberPrice());
			p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.FREE_QUANTITY);
			p.setDiscountPercentage(null);
		}
	}

	private void member() throws Exception {
		LoyaltyMember member = new LoyaltyMember();
		member.setId(MEMBER);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> id == MEMBER ? member : null, LoyaltyProgram::new, () -> true));
	}

	@Test
	@DisplayName("A member's line with a gift, free or at a percentage: its other pieces keep the member's price")
	void memberPrice() throws Exception {
		member();
		Promotion p = aGivesB(2, null);
		Promotion members = f.onItem(f.percent("MEMBERS", PromotionScope.ITEM, 20), 5);
		members.setMemberOnly(true);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(5, 3) };
		assertEquals(100.0 + 100, f.paid(cart(null, lines), lines), 1e-9);
		assertEquals(100.0 + 80, f.paid(cart(MEMBER, lines), lines), 1e-9, "one free, two at the member's price");
		p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.PERCENTAGE_DISCOUNT);
		p.setDiscountPercentage(50.0);
		CartCalculateResponseDTO cart = cart(MEMBER, lines);
		assertEquals(100.0 + 105, f.paid(cart, lines), 1e-9, "40 + 40 for the member, 25 by the gift");
		assertEquals(1, cart.getLinkedOffers().get(0).getGiven());
		assertEquals(p.getId(), cart.getLineResults().get(2).getPromotionId());
		assertEquals(Boolean.TRUE, cart.getLineResults().get(2).getMemberPrice());
		members.setDiscountPercentage(50.0);
		assertEquals(100.0 + 75, f.paid(cart(MEMBER, lines), lines), 1e-9);
		assertEquals(1, cart(MEMBER, lines).getLinkedOffers().get(0).getKeptOwnPrice(), "the member's price is as good: kept");
		p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.FREE_QUANTITY);
		p.setDiscountPercentage(null);
		members.setDiscountPercentage(40.0);
		// the pieces that buy keep the member's price
		members.setItem(f.items.get(1L));
		assertEquals(36.0 + 40 + 100, f.paid(cart(MEMBER, lines), lines), 1e-9);
	}

	@Test
	@DisplayName("Two offers: the highest priority first, then the oldest; a piece is the gift of one offer, a line holds the gift of one offer")
	void twoOffers() {
		Promotion first = aGivesB(2, 50.0);
		Promotion second = f.linked("6-B", 1, null);
		f.part(second, PromotionPartRole.BUY, PromotionPartLevel.ITEM, "I6");
		f.part(second, PromotionPartRole.GIFT, PromotionPartLevel.ITEM_FAMILY, "FB");
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(6, 1), line(4, 1), line(5, 1) };
		assertEquals(100.0 + 100 + 0 + 25, paid(lines), 1e-9, "the oldest takes the piece at 50, the other one the piece at 80");
		second.setPriority(5);
		assertEquals(100.0 + 100 + 40 + 0, paid(lines), 1e-9, "the highest priority takes the piece at 50");
		// one line of 2 pieces at 50: it holds the gift of the first offer only
		CartItemDTO[] oneLine = { line(1, 1), line(2, 1), line(6, 1), line(5, 2) };
		assertEquals(100.0 + 100 + 50, paid(oneLine), 1e-9);
		CartCalculateResponseDTO cart = cart(oneLine);
		assertEquals(1, cart.getLineResults().get(3).getFreeQuantity());
		assertEquals(second.getId(), cart.getLineResults().get(3).getFreePromotionId());
		assertEquals(1, cart.getLinkedOffers().get(1).getAvailable(), "the other offer has no other line: one more piece to add");
		assertEquals(first.getId(), cart.getLinkedOffers().get(1).getPromotionId());
		// the gift of an offer buys for another offer, as any piece
		f.promotions.clear();
		Promotion chain = f.linked("B-7", 1, null);
		f.part(chain, PromotionPartRole.BUY, PromotionPartLevel.ITEM_FAMILY, "FB");
		f.part(chain, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I7");
		aGivesB(2, null);
		assertEquals(100.0, paid(line(1, 1), line(2, 1), line(5, 1), line(7, 1)), 1e-9);
	}

	@Test
	@DisplayName("Its promo code, its days and hours, public only: an offer of another day or without its code gives nothing")
	void filters() {
		Promotion p = aGivesB(2, 50.0);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(4, 1), line(5, 1) };
		p.setRequiresCode(true);
		assertEquals(230.0, paid(lines), 1e-9);
		assertEquals(205.0, f.paid(f.engine.calculateCartPromotion(230.0, Arrays.asList(lines), codes("A-B"), null, null, null), lines), 1e-9);
		p.setRequiresCode(false);
		p.setDayOfWeek(java.time.LocalDate.now().plusDays(1).getDayOfWeek().name());
		assertEquals(230.0, paid(lines), 1e-9);
		p.setDayOfWeek(null);
		p.setActive(false);
		assertEquals(230.0, paid(lines), 1e-9);
	}

	@Test
	@DisplayName("The ticket's promotion is on the total the gift leaves; no query more than the same cart without the offer")
	void ticketPromotionAndQueries() {
		Promotion p = aGivesB(2, 50.0);
		Promotion ticket = f.percent("TICKET", PromotionScope.CART, 10);
		ticket.setPromotionType(PromotionType.CART_DISCOUNT);
		CartItemDTO[] lines = { line(1, 1), line(2, 1), line(4, 1), line(5, 1) };
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(205.0, Arrays.asList(lines), codes(), null, null, null);
		assertEquals(20.5, cart.getCartDiscountAmount());
		assertEquals(184.5, cart.getFinalTotal());
		Map<String, Integer> with = calls(() -> cart(lines));
		p.setActive(false);
		Map<String, Integer> without = calls(() -> cart(lines));
		assertEquals(without, with);
		assertEquals(1, with.get("findActiveCrossProductPromotions"));
	}

	@Test
	@DisplayName("The price call of a line says the gift when it reads the offers (a member here), as the cart pass; else the cart pass sets it")
	void priceCall() throws Exception {
		LoyaltyMember member = new LoyaltyMember();
		member.setId(MEMBER);
		member.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> id == MEMBER ? member : null, LoyaltyProgram::new, () -> true));
		aGivesB(2, 50.0);
		f.onItem(f.percent("MEMBERS", PromotionScope.ITEM, 5), 6).setMemberOnly(true); // a promotion for members: the offers are read
		List<CartItemDTO> lines = Arrays.asList(line(1, 1), line(2, 1), line(4, 1), line(5, 1));
		PriceCalculateResponseDTO call = f.engine.calculateItemPrice(5L, BigDecimal.ONE, null, codes(), lines, null, MEMBER);
		CartCalculateResponseDTO cart = cart(MEMBER, lines.toArray(new CartItemDTO[0]));
		assertEquals(JSON.writeValueAsString(cart.getLineResults().get(3)), JSON.writeValueAsString(call));
		assertEquals(25.0, call.getDiscountAmount());
		Map<String, Integer> before = calls(() -> f.engine.calculateItemPrice(5L, BigDecimal.ONE, null, codes(), lines, null, null));
		assertNull(before.get("findActiveCrossProductPromotions"), "without a member the price call does not read the offers");
		assertNull(f.engine.calculateItemPrice(5L, BigDecimal.ONE, null, codes(), lines, null, null).getGiftQuantity());
	}

	@Test
	@DisplayName("The promotions of an article: the offer on the line of its gift (a percentage: applied; free: in the cart), on a line"
			+ " that kept its own price, on an article that buys, on an article alone; the line's own promotion is explained")
	void explanation() {
		Promotion p = aGivesB(2, 100.0);
		Promotion own = f.onItem(f.percent("OWN", PromotionScope.ITEM, 30), 5);
		List<CartItemDTO> lines = Arrays.asList(line(1, 1), line(2, 1), line(5, 3));
		com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO gift = f.engine.explainItemPromotions(5L, BigDecimal.valueOf(3),
				null, codes(), lines, null, null);
		assertEquals(p.getId(), gift.getAppliedPromotionId());
		assertEquals(70.0, gift.getLineNet(), 1e-9, "50 by the gift, 30 of its own on the two others");
		assertEquals("APPLIED", row(gift, p).getStatus());
		assertEquals("A-B", row(gift, p).getGiftLabel());
		assertEquals("LINKED", row(gift, p).getScope());
		assertEquals("APPLIED null", row(gift, own).getStatus() + " " + row(gift, own).getReason(), "on the two other pieces");
		own.setDiscountPercentage(60.0);
		p.setDiscountPercentage(50.0);
		com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO kept = f.engine.explainItemPromotions(5L, BigDecimal.valueOf(3),
				null, codes(), lines, null, null);
		assertEquals(own.getId(), kept.getAppliedPromotionId());
		assertEquals("NOT_APPLIED SMALLER_DISCOUNT", row(kept, p).getStatus() + " " + row(kept, p).getReason());
		assertEquals(own.getId(), row(kept, p).getBeatenById());
		own.setDiscountPercentage(30.0);
		p.setBenefitType(com.digithink.zsretail.core.model.enumeration.PromotionBenefitType.FREE_QUANTITY);
		p.setDiscountPercentage(null);
		com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO free = f.engine.explainItemPromotions(5L, BigDecimal.valueOf(3),
				null, codes(), lines, null, null);
		assertEquals("CART", row(free, p).getStatus());
		assertEquals("APPLIED", row(free, own).getStatus());
		assertEquals(1, free.getPrice().getFreeQuantity());
		assertEquals(70.0, PromotionCalculationService.paidTtc(free.getPrice(), f.items.get(5L), BigDecimal.valueOf(3)), 1e-9,
				"2 pieces at -30 %, one free");
		com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO buys = f.engine.explainItemPromotions(1L, BigDecimal.ONE, null,
				codes(), lines, null, null);
		assertEquals("NOT_APPLIED CROSS_PRODUCT_BUY", row(buys, p).getStatus() + " " + row(buys, p).getReason());
		f.calls.clear();
		com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO alone = f.engine.explainItemPromotions(5L, BigDecimal.ONE, null,
				codes(), null, null, null);
		assertEquals(0, f.calls.getOrDefault("findActiveCrossProductPromotions", 0),
				"a line alone: the offers come with the query of the promotions to come, no query more");
		assertEquals(1, f.calls.getOrDefault("findAll", 0));
		assertEquals("NOT_APPLIED CROSS_PRODUCT_BENEFIT", row(alone, p).getStatus() + " " + row(alone, p).getReason());
		assertEquals(2, alone.getPromotions().size());
		assertEquals(1, f.engine.explainItemPromotions(7L, BigDecimal.ONE, null, codes(), lines, null, null).getPromotions().size()
				+ 1, "an article the offer does not name: not listed");
		for (com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO one : Arrays.asList(gift, kept, free, buys, alone)) {
			assertTrue(one.getPromotions().stream().noneMatch(r -> "UNEXPLAINED".equals(r.getReason())), JSONof(one));
		}
	}

	private static com.digithink.zsretail.core.dto.PromotionOfItemDTO row(com.digithink.zsretail.store.dto.ItemPromotionsExplanationDTO all,
			Promotion p) {
		return all.getPromotions().stream().filter(r -> p.getId().equals(r.getPromotionId())).findFirst()
				.orElseThrow(() -> new AssertionError("no row of " + p.getCode()));
	}

	private static String JSONof(Object value) {
		try {
			return JSON.writeValueAsString(value);
		} catch (Exception e) {
			return String.valueOf(value);
		}
	}

	/** A line with a discount typed by hand: what it takes off, VAT included; null: the till did not say it. */
	private CartItemDTO typed(CartItemDTO line, Double off) {
		line.setManualDiscount(true);
		line.setManualDiscountAmount(off);
		return line;
	}

	@Test
	@DisplayName("A at 30, \"3 of A, one A free\", 2 pieces with 4 typed off and 2 without: 116 in any order of the lines, no gift, and the"
			+ " article is named: the cheapest piece is the one the customer pays the least, its typed discount in it")
	void typedDiscountOnOneOfTwoLinesOfAnArticle() {
		Promotion p = f.linked("3A-A", 3, null);
		f.part(p, PromotionPartRole.BUY, PromotionPartLevel.ITEM, "I3");
		f.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I3");
		for (Double off : new Double[] { 4.0, null }) { // not said: the typed line all the same
			for (boolean typedFirst : new boolean[] { true, false }) {
				CartItemDTO typed = typed(line(3, 2), off), plain = line(3, 2);
				CartItemDTO[] lines = typedFirst ? new CartItemDTO[] { typed, plain } : new CartItemDTO[] { plain, typed };
				CartCalculateResponseDTO cart = cart(lines);
				String where = off + ", typed first " + typedFirst;
				assertEquals(116.0, f.paid(cart, lines) - 4, 1e-9, where);
				LinkedOfferDTO said = cart.getLinkedOffers().get(0);
				assertEquals(0, said.getGiven(), where);
				assertEquals(1, said.getTypedDiscount(), where);
				assertEquals(3L, said.getTypedDiscountItemId(), where);
				assertNotNull(said.getTypedDiscountItemName(), where);
			}
		}
	}

	@Test
	@DisplayName("A discount typed on a dearer article makes its piece the cheapest: no gift; on the dearest one it changes nothing")
	void typedDiscountMakesThePieceTheCheapest() {
		aGivesB(2, null); // B: 80 and 50
		CartItemDTO[] lines = { line(1, 1), line(2, 1), typed(line(4, 1), 40.0), line(5, 1) };
		assertEquals(230.0, paid(lines), 1e-9, "80 less 40 is below 50: that piece is the gift's, no gift");
		assertEquals(4L, cart(lines).getLinkedOffers().get(0).getTypedDiscountItemId());
		CartItemDTO[] less = { line(1, 1), line(2, 1), typed(line(4, 1), 10.0), line(5, 1) };
		assertEquals(180.0, paid(less), 1e-9, "70 is above 50: the piece at 50 is free");
		assertEquals(1, cart(less).getLinkedOffers().get(0).getGiven());
	}

	/** One article at this price, alone in its world. */
	private void alone(double price) throws Exception {
		f = new PromotionEngineFixture();
		f.item(1, null, price / 1.19);
	}

	private void givesItself(String code, int n, Double percentage) {
		Promotion p = f.linked(code, n, percentage);
		f.part(p, PromotionPartRole.BUY, PromotionPartLevel.ITEM, "I1");
		f.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I1");
	}

	@Test
	@DisplayName("The accepted limit (promotion.md, \"Linked offers\"): a line is in a promotion whole and holds the gift of one offer: with several"
			+ " offers at once, the same article on one line or on two may pay 240 or 230, 240 or 400; never more than without the offer")
	void oneLineOrTwoWithSeveralOffers() throws Exception {
		alone(50);
		givesItself("L1", 3, 20.0);
		givesItself("L2", 2, 20.0);
		assertEquals(240.0, paid(line(1, 5)), 1e-9, "one line: the gift of one offer");
		assertEquals(230.0, paid(line(1, 3), line(1, 2)), 1e-9, "two lines: one gift each");
		assertEquals(230.0, paid(line(1, 2), line(1, 3)), 1e-9);

		alone(100);
		Promotion free = f.free("3+1", PromotionScope.ALL_ITEMS, 3, 1);
		Promotion from = f.percent("FROM3", PromotionScope.ALL_ITEMS, 20);
		from.setPromotionType(com.digithink.zsretail.core.model.enumeration.PromotionType.QUANTITY_PROMOTION);
		from.setMinimumQuantity(3);
		assertEquals(480.0, paid(line(1, 6)), 1e-9, "without a linked offer");
		assertEquals(480.0, paid(line(1, 1), line(1, 5)), 1e-9, "without a linked offer: the line of 5 in the 3+1 (400) + 80");
		assertEquals(free.getId(), cart(line(1, 1), line(1, 5)).getLineResults().get(1).getPromotionId());
		givesItself("L1", 1, null);
		assertEquals(240.0, paid(line(1, 6)), 1e-9, "one line at 20 %: 3 pieces free, 3 at 80");
		assertEquals(400.0, paid(line(1, 1), line(1, 5)), 1e-9, "two lines: the line of 5 is the 3+1's, the piece alone is free");
		assertEquals(400.0, paid(line(1, 5), line(1, 1)), 1e-9);
	}

	// ─── Helpers ───────────────────────────────────────────────────

	private Map<String, Integer> calls(Runnable call) {
		f.calls.clear();
		call.run();
		return new HashMap<>(f.calls);
	}

	private CartItemDTO line(long item, int quantity) {
		return new CartItemDTO(item, BigDecimal.valueOf(quantity), f.items.get(item).getUnitPrice());
	}

	private CartItemDTO line(long item, String quantity) {
		return new CartItemDTO(item, new BigDecimal(quantity), f.items.get(item).getUnitPrice());
	}

	private CartCalculateResponseDTO cart(CartItemDTO... lines) {
		return cart(null, lines);
	}

	private CartCalculateResponseDTO cart(Long member, CartItemDTO... lines) {
		double total = 0;
		for (CartItemDTO line : lines) {
			total += f.items.get(line.getItemId()).getUnitPrice() * 1.19 * line.getQuantity().doubleValue();
		}
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(total, new ArrayList<>(Arrays.asList(lines)), codes(), null, null,
				member);
		assertEquals(lines.length, cart.getLineResults().size());
		return cart;
	}

	/** What the cart pays, the same with its lines in the other order. */
	private double paid(CartItemDTO... lines) {
		double paid = f.paid(cart(lines), lines);
		List<CartItemDTO> turned = new ArrayList<>(Arrays.asList(lines));
		Collections.reverse(turned);
		CartItemDTO[] other = turned.toArray(new CartItemDTO[0]);
		assertEquals(paid, f.paid(cart(other), other), 1e-9, "the same in the other order");
		assertTrue(paid >= 0);
		return paid;
	}
}
