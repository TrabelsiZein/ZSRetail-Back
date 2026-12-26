package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.PromotionType;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;

/** 3.12.0 (ZEN, topic 2): the carts that the review of the best price between promotions found, each at its right total. */
class PromotionReviewCartsTest {

	private static final long X = 1, Y = 2;

	private final ItemFamily family = PromotionEngineFixture.family(1, "F1");
	private PromotionEngineFixture f;

	@BeforeEach
	void setUp() throws Exception {
		f = new PromotionEngineFixture();
	}

	private Item item(long id, double price, int vat) {
		Item item = f.item(id, family, price);
		item.setDefaultVAT(vat);
		return item;
	}

	private static CartItemDTO line(long id, int quantity) {
		return new CartItemDTO(id, BigDecimal.valueOf(quantity), null);
	}

	private Promotion group(Promotion p, int priority, long... items) {
		p.setPriority(priority);
		return f.onGroup(p, items);
	}

	/** What the cart pays, the same in both orders of its lines. */
	private double total(Long member, CartItemDTO... sent) {
		double total = -1;
		List<CartItemDTO> lines = new ArrayList<>(Arrays.asList(sent));
		for (int order = 0; order < 2; order++) {
			CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(null, lines, codes(), null, null, member);
			double now = 0;
			for (int i = 0; i < lines.size(); i++) {
				now += Quantities.roundAmount(PromotionCalculationService.paidTtc(cart.getLineResults().get(i),
						f.items.get(lines.get(i).getItemId()), lines.get(i).getQuantity()));
			}
			now = Quantities.roundAmount(now);
			assertEquals(order == 0 ? now : total, now, "the order of the lines");
			total = now;
			Collections.reverse(lines);
		}
		return total;
	}

	private void assertPays(double expected, CartItemDTO... lines) {
		assertEquals(expected, total(null, lines));
	}

	@Test
	@DisplayName("Point 1: \"3+2\" on X and Y, \"1+1\" on X, 10 % on Y first: Y leaves the \"3+2\", X keeps its free piece: 280")
	void freePieceLost() {
		item(X, 100, 0);
		item(Y, 100, 0);
		group(f.free("3+2", PromotionScope.ITEM_GROUP, 3, 2), 0, X, Y);
		group(f.free("1+1", PromotionScope.ITEM_GROUP, 1, 1), 0, X);
		group(f.percent("10 %", PromotionScope.ITEM_GROUP, 10), 1, Y);
		assertPays(280, line(X, 2), line(Y, 2));
	}

	@Test
	@DisplayName("Point 1: \"2+1\" on X and Y, \"1+1\" on X, 30 off Y first: 270")
	void freePieceLostWithAnAmount() {
		item(X, 100, 0);
		item(Y, 100, 0);
		group(f.free("2+1", PromotionScope.ITEM_GROUP, 2, 1), 0, X, Y);
		group(f.free("1+1", PromotionScope.ITEM_GROUP, 1, 1), 0, X);
		group(f.fixed("30 off", PromotionScope.ITEM_GROUP, 30), 1, Y);
		assertPays(270, line(X, 2), line(Y, 2));
	}

	/** The ERP's discount or its price on these items: 0, none; 1, a discount of 10 %; 2, a price, the item's own amount. */
	private void erp(int kind, long... items) {
		for (long id : items) {
			if (kind == 1) {
				f.erpDiscount.put(id, 10.0);
			} else if (kind == 2) {
				f.salesPrice.put(id, f.items.get(id).getUnitPrice());
			}
		}
	}

	@Test
	@DisplayName("Point 3: 2 X and 1 Y, \"2+1\" on both, 10 % on Y, one priority: 200, at an ERP price as without")
	void freeAgainstAPercentageAtAnErpPrice() throws Exception {
		for (int kind = 0; kind < 3; kind++) {
			setUp();
			item(X, 100, 0);
			item(Y, 100, 0);
			erp(kind, X, Y);
			group(f.free("2+1", PromotionScope.ITEM_GROUP, 2, 1), 0, X, Y);
			group(f.percent("10 %", PromotionScope.ITEM_GROUP, 10), 0, Y);
			assertEquals(200, total(null, line(X, 2), line(Y, 1)), "ERP " + kind);
		}
	}

	@Test
	@DisplayName("Point 3: 4 at 150 and 4 at 40, \"3+2\" and \"2+2\" on both: 420, whichever is older, at an ERP price as without")
	void twoFreeOffersAtAnErpPrice() throws Exception {
		for (int kind = 0; kind < 3; kind++) {
			for (boolean older : new boolean[] { true, false }) {
				setUp();
				item(X, 150, 0);
				item(Y, 40, 0);
				erp(kind, X, Y);
				group(f.free("a", PromotionScope.ITEM_GROUP, older ? 3 : 2, 2), 0, X, Y);
				group(f.free("b", PromotionScope.ITEM_GROUP, older ? 2 : 3, 2), 0, X, Y);
				assertEquals(420, total(null, line(X, 4), line(Y, 4)), "ERP " + kind + ", " + older);
			}
		}
	}

	@Test
	@DisplayName("Point 3: 1 at 40 with its own 35 %, 4 at 100 with an ERP discount, \"3+2\", \"3+1\" and \"1+1\" on every item: 226")
	void severalFreeOffersAtAnErpPrice() throws Exception {
		for (int kind = 0; kind < 3; kind++) {
			setUp();
			item(X, 40, 0);
			item(Y, 100, 0);
			f.itemDiscount("I1", 35);
			erp(kind, Y);
			f.free("3+2", PromotionScope.ALL_ITEMS, 3, 2);
			f.free("3+1", PromotionScope.ALL_ITEMS, 3, 1);
			f.free("1+1", PromotionScope.ALL_ITEMS, 1, 1);
			assertEquals(226, total(null, line(Y, 4), line(X, 1)), "ERP " + kind);
			assertEquals(226, total(null, line(Y, 3), line(X, 1), line(Y, 1)), "ERP " + kind + ", on two lines");
		}
	}

	private void member() throws Exception {
		LoyaltyMember m = new LoyaltyMember();
		m.setId(1L);
		m.setActive(true);
		f.inject("memberPromotions", new MemberPromotions(id -> m, LoyaltyProgram::new, () -> true));
	}

	@Test
	@DisplayName("Point 4: \"2+1\" on X and Y, the member's 40 % on Y: Y at 60 leaves it when the cart pays less")
	void aMembersPriceAgainstFreePieces() throws Exception {
		member();
		item(X, 20, 0);
		item(Y, 100, 0);
		group(f.free("2+1", PromotionScope.ITEM_GROUP, 2, 1), 0, X, Y);
		group(f.percent("40 %", PromotionScope.ITEM_GROUP, 40), 0, Y).setMemberOnly(true);
		assertEquals(200, total(null, line(X, 1), line(Y, 2)));
		assertEquals(140, total(1L, line(X, 1), line(Y, 2)));
	}

	@Test
	@DisplayName("Topic 3 (A2), the case of the shop: 149.800 + 119.900 + 54.900, \"2+1\" gives 269.700, the members' 30 % on everything 227.220: the member pays 227.220")
	void theMemberPaysTheLowest() throws Exception {
		member();
		item(1, 149.8, 0);
		item(2, 119.9, 0);
		item(3, 54.9, 0);
		f.free("2+1", PromotionScope.ALL_ITEMS, 2, 1);
		Promotion members = f.percent("30 % members", PromotionScope.ALL_ITEMS, 30);
		members.setMemberOnly(true);
		assertEquals(269.7, total(null, line(1, 1), line(2, 1), line(3, 1)), "nobody: 324.600 less the cheapest piece");
		assertEquals(227.22, total(1L, line(1, 1), line(2, 1), line(3, 1)), "the member: 30 % of 324.600 off");
		CartCalculateResponseDTO cart = f.engine.calculateCartPromotion(null, Arrays.asList(line(1, 1), line(2, 1), line(3, 1)), codes(),
				null, null, 1L);
		cart.getLineResults().forEach(line -> {
			assertEquals(members.getId(), line.getPromotionId());
			assertEquals(30.0, line.getDiscountPercentage());
			assertEquals(Boolean.TRUE, line.getMemberPrice());
			assertTrue(line.getFreeQuantity() == null || line.getFreeQuantity() == 0, "no piece shown free");
		});
		members.setDiscountPercentage(10.0); // 292.140 at the members' price: more than 269.700, the "2+1" stays
		assertEquals(269.7, total(1L, line(1, 1), line(2, 1), line(3, 1)), "never more than without the member");
		members.setDiscountPercentage(16.9); // 269.743: 43 millimes more than the "2+1"
		assertEquals(269.7, total(1L, line(1, 1), line(2, 1), line(3, 1)));
		members.setDiscountPercentage(17.0); // 269.418: less
		assertEquals(269.418, total(1L, line(1, 1), line(2, 1), line(3, 1)));
	}

	@Test
	@DisplayName("3 at 25, \"1+1\", the member's 40 %: 45, with an ERP discount as good (40 %) or not (30 %) too; the ERP's alone never takes the"
			+ " line out: 50")
	void theMembersPriceBesideAnErpDiscountAsGood() throws Exception {
		member();
		item(X, 25, 0);
		f.free("1+1", PromotionScope.ALL_ITEMS, 1, 1);
		Promotion members = f.percent("40 % members", PromotionScope.ALL_ITEMS, 40);
		members.setMemberOnly(true);
		for (double erp : new double[] { 0, 30, 40 }) {
			f.erpDiscount.put(X, erp);
			assertEquals(45, total(1L, line(X, 3)), "ERP " + erp);
			assertEquals(50, total(null, line(X, 3)), "nobody, ERP " + erp);
		}
		f.erpDiscount.put(X, 50.0); // the member's 45 takes the line out of the "1+1", then it pays its best price
		assertEquals(37.5, total(1L, line(X, 3)));
		assertEquals(50, total(null, line(X, 3)));
		members.setDiscountPercentage(20.0); // 60 at the member's price: the "1+1" stays, whatever the ERP gives
		f.erpDiscount.put(X, 40.0);
		assertEquals(50, total(1L, line(X, 3)));
	}

	@Test
	@DisplayName("Point 7: 8 lines, a \"buy A, get B\", a \"2+1\" and a percentage: 950.801")
	void eightLines() {
		double[] prices = { 150, 40, 100, 33.45, 33.45, 40, 40, 33.45 };
		int[] vat = { 7, 19, 7, 7, 7, 19, 19, 7 }, own = { 30, 30, 0, 25, 0, 20, 0, 0 }, pieces = { 3, 2, 2, 3, 3, 2, 3, 3 };
		List<CartItemDTO> lines = new ArrayList<>();
		for (int id = 1; id <= 8; id++) {
			item(id, prices[id - 1], vat[id - 1]).setNavItemNo(id == 4 || id == 5 ? "NB" : "NA");
			if (own[id - 1] > 0) {
				f.itemDiscount("I" + id, own[id - 1]);
			}
			lines.add(line(id, pieces[id - 1]));
		}
		Promotion cross = f.onFamily(f.percent("45 % on B", PromotionScope.ITEM_FAMILY, 45), family);
		cross.setPromotionType(PromotionType.QUANTITY_PROMOTION);
		cross.setMinimumQuantity(3);
		cross.setGetNavItemNo("NA");
		cross.setPriority(1);
		f.free("2+1", PromotionScope.ALL_ITEMS, 2, 1).setPriority(1);
		f.onItem(f.percent("15 %", PromotionScope.ITEM, 15), 5).setMinimumQuantity(2);
		assertPays(950.801, lines.toArray(new CartItemDTO[0]));
	}
}
