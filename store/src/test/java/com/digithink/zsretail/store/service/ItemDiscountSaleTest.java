package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.service.ItemDiscountsOfDay;
import com.digithink.zsretail.core.service.LoyaltyEligibility;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.support.InMemoryStock;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO.SaleLineDTO;
import com.digithink.zsretail.store.exception.TillRightRequiredException;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * 3.12.0 (ZEN), a discount per item in the sale itself (docs/modules/pricing.md, "A discount per item"): the till sends it as
 * an ERP discount (SALES_DISCOUNT); a cashier without any right sells it; held, updated, paid or paid in parts, the ticket is
 * the direct sale's; its loyalty points. The real PricingService, its setting off. Article A at 100, VAT included, at 20 %.
 */
class ItemDiscountSaleTest {

	private SaleFixture f;
	private Item a;
	private Item plain;
	private final ItemDiscount discount = new ItemDiscount();
	private final InMemoryTillRights rights = new InMemoryTillRights();

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		a = article("A", 100);
		plain = article("PLAIN", 50);
		ItemDiscount row = discount;
		row.setCode("A");
		row.setPercentage(new BigDecimal("20"));
		row.setStartDate(LocalDate.now());
		PricingService pricing = new PricingService() {
			@Override
			public ItemDiscountsOfDay itemDiscountsOn(LocalDate day) {
				return new ItemDiscountsOfDay(codes -> codes.contains("A") ? Arrays.asList(row) : Arrays.asList());
			}
		};
		InMemoryStock.set(f.sales, SalesHeaderService.class, "pricingService", pricing);

		// The real rights, for a cashier whose role holds none
		InMemoryStock.set(rights.guard, TillRightsGuard.class, "pricingService", pricing);
		InMemoryStock.set(rights.guard, TillRightsGuard.class, "itemRepository", f.stock.itemRepository());
		InMemoryStock.set(f.sales, SalesHeaderService.class, "tillRightsGuard", rights.guard);
		AppRole role = new AppRole("POS_USER", "POS_USER", true);
		role.setPermissions(new HashSet<>(Arrays.asList("read:cashier-interface")));
		f.cashier.setId(1L);
		f.cashier.setAppRole(role);
	}

	@Test
	@DisplayName("Sold, held, updated then paid: no right asked, and the same line each time: 20 %, SALES_DISCOUNT, 80")
	void directAndHeld() throws Exception {
		SalesHeader direct = f.sales.processCompleteSale(f.request(sent(a, "1", 20)), f.cashier);
		SalesLine sold = check(direct, 80, 20);
		SalesHeader ticket = f.sales.savePendingSale(f.request(sent(a, "1", 20)), f.cashier);
		same(sold, check(ticket, 80, 20));
		f.sales.updatePendingSale(ticket.getId(), f.request(sent(a, "1", 20)), f.cashier);
		same(sold, check(ticket, 80, 20));
		SalesHeader paid = f.sales.completePendingSale(ticket.getId(), f.request(sent(a, "1", 20)), f.cashier);
		same(sold, check(paid, 80, 20));
		assertEquals(direct.getTotalAmount(), paid.getTotalAmount());
	}

	@Test
	@DisplayName("Three pieces and a decimal quantity: the held total is the direct sale's")
	void quantities() throws Exception {
		for (String quantity : new String[] { "3", "0.500" }) {
			double total = 80 * Double.parseDouble(quantity);
			SalesLine sold = check(f.sales.processCompleteSale(f.request(sent(a, quantity, 20)), f.cashier), total, 20);
			same(sold, check(f.sales.savePendingSale(f.request(sent(a, quantity, 20)), f.cashier), total, 20));
		}
	}

	@Test
	@DisplayName("A bill paid in parts: the part and the rest keep the percentage: 80 + 50")
	void split() throws Exception {
		SalesHeader table = f.sales.savePendingSale(f.request(sent(a, "1", 20), sent(plain, "1", 0)), f.cashier);
		List<SalesLine> lines = f.linesOf(table);
		SalesHeader part = f.sales.splitAndPay(table.getId(), f.split(table, lines.get(0)), f.cashier);
		check(part, 80, 20);
		assertEquals(50.0, f.linesOf(table).get(0).getLineTotalIncludingVat(), 1e-9);
	}

	@Test
	@DisplayName("Held in a \"buy N, get M\" that gives this line no free piece: full price, the item's percentage not beside it")
	void heldAtFullPrice() throws Exception {
		SalesLine line = f.linesOf(f.sales.savePendingSale(f.request(sent(a, "2", 0)), f.cashier)).get(0);
		assertNull(line.getDiscountPercentage());
		assertEquals(200.0, line.getLineTotalIncludingVat(), 1e-9);
		assertEquals(200 / 1.19, line.getLineTotal(), 1e-9);
	}

	@Test
	@DisplayName("More than the item's percentage, or on an item without one: the right is asked")
	void moreThanItsPercentage() {
		assertThrows(TillRightRequiredException.class,
				() -> f.sales.processCompleteSale(f.request(sent(a, "1", 21)), f.cashier));
		assertThrows(TillRightRequiredException.class,
				() -> f.sales.processCompleteSale(f.request(sent(plain, "1", 5)), f.cashier));
	}

	@Test
	@DisplayName("Loyalty: promotionLinesEarnPoints off: the item's percentage, a promotion and a free piece earn 0; on: all earn")
	void loyaltyPoints() throws Exception {
		Promotion promotion = f.promotion(70, "P");
		promotion.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		promotion.setDiscountPercentage(30.0);
		Promotion free = f.promotion(71, "FREE");
		free.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		rights.promotion(70, true);
		rights.promotion(71, true);
		SaleLineDTO promoted = sent(plain, "1", 30);
		promoted.setDiscountSource("PROMOTION");
		promoted.setPromotionId(70L);
		SaleLineDTO withFree = sent(plain, "2", 0);
		withFree.setFreeQuantity(1);
		withFree.setDiscountSource("PROMOTION");
		withFree.setPromotionId(71L);
		SalesHeader sale = f.sales.processCompleteSale(f.request(sent(a, "1", 20), promoted, withFree, sent(plain, "1", 0)),
				f.cashier);
		List<SalesLine> lines = f.linesOf(sale);
		assertEquals(5, lines.size(), "the free piece is a line of its own");

		LoyaltyProgram program = new LoyaltyProgram();
		program.setPromotionLinesEarnPoints(true);
		assertEquals(1.0, LoyaltyEligibility.mark(program, sale, lines).ratio());
		assertTrue(lines.stream().allMatch(line -> line.getLoyaltyEligible() == null));

		program.setPromotionLinesEarnPoints(false);
		LoyaltyEligibility.Result marked = LoyaltyEligibility.mark(program, sale, lines);
		assertEquals(4, marked.marked().size());
		SalesLine earning = lines.stream().filter(line -> line.getLoyaltyEligible() == null).findFirst().get();
		assertNull(earning.getDiscountSource());
		assertEquals(50.0 / (80 + 35 + 100 + 50), marked.ratio(), 1e-9);

		// the clearance rule is only about the clearance price: a percentage of the item is not one
		lines.forEach(line -> line.setLoyaltyEligible(null));
		program.setPromotionLinesEarnPoints(true);
		program.setClearanceLinesEarnPoints(false);
		assertEquals(1.0, LoyaltyEligibility.mark(program, sale, lines).ratio());
	}

	@Test
	@DisplayName("Clearance 7.000 of 19.500 with 5.000 asked: sold, held and paid at 5.000, no right asked; both loyalty rules hold")
	void clearance() throws Exception {
		a.setUnitPrice(5.88235);
		a.setPublicPrice(16.38655);
		a.setClearance(true);
		discount.setPercentage(new BigDecimal("74.35897436"));
		SalesHeader direct = f.sales.processCompleteSale(f.request(sent(a, "1", 28.57142857)), f.cashier);
		SalesLine sold = check(direct, 5, 28.57142857);
		SalesHeader ticket = f.sales.savePendingSale(f.request(sent(a, "1", 28.57142857)), f.cashier);
		same(sold, check(ticket, 5, 28.57142857));
		SalesHeader paid = f.sales.completePendingSale(ticket.getId(), f.request(sent(a, "1", 28.57142857)), f.cashier);
		same(sold, check(paid, 5, 28.57142857));

		LoyaltyProgram program = new LoyaltyProgram();
		program.setClearanceLinesEarnPoints(false);
		assertEquals(1, LoyaltyEligibility.mark(program, direct, f.linesOf(direct)).marked().size());
		sold.setLoyaltyEligible(null);
		program.setClearanceLinesEarnPoints(true);
		program.setPromotionLinesEarnPoints(false);
		assertEquals(1, LoyaltyEligibility.mark(program, direct, f.linesOf(direct)).marked().size());

		discount.setPercentage(new BigDecimal("20")); // 15.600: the clearance price alone
		assertThrows(TillRightRequiredException.class,
				() -> f.sales.processCompleteSale(f.request(sent(a, "1", 20)), f.cashier));
	}

	// ─── Helpers ──────────────────────────────────────────────────

	/** Its price before VAT, as an item's is. */
	private Item article(String code, double priceWithVat) {
		return f.item(code, priceWithVat / 1.19);
	}

	/** The line as the till sends it once priced: the percentage (0: none), its source, the totals after it. */
	private static SaleLineDTO sent(Item item, String quantity, double percentage) {
		double gross = item.getUnitPrice() * 1.19 * Double.parseDouble(quantity);
		double net = gross * (1 - percentage / 100);
		SaleLineDTO line = SaleFixture.line(item, quantity);
		line.setUnitPrice(item.getUnitPrice());
		line.setUnitPriceIncludingVat(item.getUnitPrice() * 1.19);
		line.setLineTotalIncludingVat(net);
		line.setLineTotal(net / 1.19);
		line.setVatAmount(net - net / 1.19);
		if (percentage > 0) {
			line.setDiscountPercentage(percentage);
			line.setDiscountAmount(gross - net);
			line.setDiscountSource("SALES_DISCOUNT");
		}
		return line;
	}

	private SalesLine check(SalesHeader ticket, double total, double percentage) {
		assertEquals(1, f.linesOf(ticket).size());
		SalesLine line = f.linesOf(ticket).get(0);
		assertEquals("SALES_DISCOUNT", line.getDiscountSource());
		assertEquals(percentage, line.getDiscountPercentage());
		assertNull(line.getPromotion());
		assertEquals(total, line.getLineTotalIncludingVat(), 1e-3);
		return line;
	}

	private static void same(SalesLine expected, SalesLine actual) {
		assertEquals(expected.getUnitPrice(), actual.getUnitPrice(), 1e-9);
		assertEquals(expected.getDiscountAmount(), actual.getDiscountAmount(), 1e-9);
		assertEquals(expected.getLineTotal(), actual.getLineTotal(), 1e-9);
		assertEquals(expected.getVatAmount(), actual.getVatAmount(), 1e-9);
		assertEquals(expected.getLineTotalIncludingVat(), actual.getLineTotalIncludingVat(), 1e-9);
	}
}
