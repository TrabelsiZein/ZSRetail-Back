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
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ItemDiscountsOfDay;
import com.digithink.zsretail.core.service.LoyaltyEligibility;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.support.InMemoryStock;
import com.digithink.zsretail.store.controller.SalesHeaderAPI;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO.SaleLineDTO;
import com.digithink.zsretail.store.exception.ItemDiscountChangedRefusal;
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
				return new ItemDiscountsOfDay(codes -> codes.contains("A") && row.getPercentage() != null
						? Arrays.asList(row) : Arrays.asList());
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
		f.promotion(71, "2+1").setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		SaleLineDTO counted = sent(a, "2", 0);
		counted.setPromotionId(71L); // as the till sends it: the offer has the line, its free piece is on another one
		SalesLine line = f.linesOf(f.sales.savePendingSale(f.request(counted), f.cashier)).get(0);
		assertNull(line.getDiscountPercentage());
		assertEquals(200.0, line.getLineTotalIncludingVat(), 1e-9);
		assertEquals(200 / 1.19, line.getLineTotal(), 1e-9);
	}

	@Test
	@DisplayName("The cart open at 20 %, then the discount stopped: refused with its own code, no right asked, not even to a"
			+ " cashier who has it; priced again it is paid 100")
	void stoppedWhileTheCartIsOpen() throws Exception {
		SaleLineDTO before = sent(a, "1", 20);
		discount.setPercentage(null);
		for (boolean mayDiscount : new boolean[] { false, true }) {
			if (mayDiscount) {
				f.cashier.getAppRole().getPermissions().add(BadgePermission.APPLY_LINE_DISCOUNT.key());
			}
			ItemDiscountChangedRefusal refusal = refused(() -> f.sales.processCompleteSale(f.request(sent(plain, "1", 0), before),
					f.cashier));
			assertEquals("{error=The discount of an item has changed on 1 line(s): the ticket must be priced again.,"
					+ " code=ITEM_DISCOUNT_CHANGED, params={lines=[{lineIndex=1, itemId=" + a.getId() + ", itemCode=A, itemName="
					+ a.getName() + ", sent=20.0, now=0.0}]}}", refusal.body().toString());
		}
		assertTrue(rights.log.isEmpty(), "no right used");
		SalesHeader sale = f.sales.processCompleteSale(f.request(sent(a, "1", 0)), f.cashier);
		assertEquals(100.0, f.linesOf(sale).get(0).getLineTotalIncludingVat(), 1e-9);
	}

	@Test
	@DisplayName("Lowered to 15 %: every line concerned is told, with 15; raised to 30 %: told too, the sale at 30 % passes")
	void loweredOrRaised() throws Exception {
		discount.setPercentage(new BigDecimal("15"));
		ItemDiscountChangedRefusal refusal = refused(() -> f.sales.processCompleteSale(f.request(sent(a, "1", 20), sent(plain, "1", 5),
				sent(a, "2", 15), sent(a, "2", 20)), f.cashier));
		assertEquals("[0:20.0>15.0, 1:5.0>0.0, 3:20.0>15.0]", ((List<?>) refusal.getParams().get("lines")).stream()
				.map(l -> (Map<?, ?>) l).map(l -> l.get("lineIndex") + ":" + l.get("sent") + ">" + l.get("now"))
				.collect(Collectors.toList()).toString());
		discount.setPercentage(new BigDecimal("30"));
		refusal = refused(() -> f.sales.processCompleteSale(f.request(sent(a, "1", 20)), f.cashier));
		assertEquals("[{lineIndex=0, itemId=" + a.getId() + ", itemCode=A, itemName=" + a.getName()
				+ ", sent=20.0, now=30.0, raised=true}]", refusal.getParams().get("lines").toString());
		check(f.sales.processCompleteSale(f.request(sent(a, "1", 30)), f.cashier), 70, 30);
	}

	@Test
	@DisplayName("Started or raised while the cart was open: a line without a discount, or at a promotion that gives less now, is"
			+ " refused, held or paid; not a promotion that gives as much, a typed discount, nor a line of a \"buy N, get M\"")
	void raisedWhileTheCartIsOpen() throws Exception {
		rights.promotion(70, true);
		f.promotion(70, "P");
		f.promotion(71, "2+1").setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		rights.promotion(71, true);
		f.cashier.getAppRole().getPermissions().add(BadgePermission.APPLY_LINE_DISCOUNT.key());
		assertEquals("0.0>20.0", raised(sent(a, "1", 0)), "it had none when the till priced it");
		assertEquals("10.0>20.0", raised(promoted("1", 10, true)));
		assertEquals("null>20.0", raised(promoted("2", 19.9, false)), "a promotion of an amount: 39.8 of 200");
		SalesHeader ticket = f.sales.savePendingSale(f.request(sent(plain, "1", 0)), f.cashier);
		refused(() -> f.sales.savePendingSale(f.request(sent(a, "1", 0)), f.cashier));
		refused(() -> f.sales.updatePendingSale(ticket.getId(), f.request(sent(a, "1", 0)), f.cashier));
		refused(() -> f.sales.completePendingSale(ticket.getId(), f.request(sent(a, "1", 0)), f.cashier));

		SaleLineDTO typed = sent(a, "1", 5);
		typed.setDiscountSource("MANUAL");
		SaleLineDTO free = sent(a, "2", 0);
		free.setFreeQuantity(1);
		free.setDiscountSource("PROMOTION");
		free.setPromotionId(71L);
		SaleLineDTO counted = sent(a, "2", 0);
		counted.setPromotionId(71L);
		for (SaleLineDTO line : new SaleLineDTO[] { promoted("1", 20, true), promoted("2", 20, false), promoted("1", 30, true), typed, free,
				counted, sent(plain, "1", 0) }) {
			f.sales.processCompleteSale(f.request(line), f.cashier);
		}
	}

	@Test
	@DisplayName("A held ticket at 20 %, its item raised to 30 % since: refused at 20, paid at 30; paid in parts, the held line as it is")
	void heldThenRaised() throws Exception {
		SalesHeader ticket = f.sales.savePendingSale(f.request(sent(a, "1", 20)), f.cashier);
		SalesHeader table = f.sales.savePendingSale(f.request(sent(a, "1", 20), sent(plain, "1", 0)), f.cashier);
		discount.setPercentage(new BigDecimal("30"));
		rights.storedLines.addAll(f.linesOf(ticket));
		refused(() -> f.sales.completePendingSale(ticket.getId(), f.request(sent(a, "1", 20)), f.cashier));
		check(f.sales.completePendingSale(ticket.getId(), f.request(sent(a, "1", 30)), f.cashier), 70, 30);
		check(f.sales.splitAndPay(table.getId(), f.split(table, f.linesOf(table).get(0)), f.cashier), 80, 20);
	}

	/** "sent>now" of the one line refused, raised. */
	private String raised(SaleLineDTO line) {
		Map<?, ?> said = (Map<?, ?>) ((List<?>) refused(() -> f.sales.processCompleteSale(f.request(line), f.cashier)).getParams()
				.get("lines")).get(0);
		assertEquals(true, said.get("raised"));
		return said.get("sent") + ">" + said.get("now");
	}

	/** Article A at a promotion's percentage, or at the same money as an amount. */
	private SaleLineDTO promoted(String quantity, double percentage, boolean asPercentage) {
		SaleLineDTO line = sent(a, quantity, percentage);
		line.setDiscountSource("PROMOTION");
		line.setPromotionId(70L);
		if (!asPercentage) {
			line.setDiscountPercentage(null);
		}
		return line;
	}

	@Test
	@DisplayName("A held ticket keeps the 20 % it holds, paid whole or in parts; a line it did not hold is refused, put on hold too")
	void heldTicketAfterTheChange() throws Exception {
		SalesHeader ticket = f.sales.savePendingSale(f.request(sent(a, "1", 20)), f.cashier);
		SalesHeader table = f.sales.savePendingSale(f.request(sent(a, "1", 20), sent(plain, "1", 0)), f.cashier);
		SalesHeader none = f.sales.savePendingSale(f.request(sent(plain, "1", 0)), f.cashier);
		discount.setPercentage(null);
		rights.storedLines.addAll(f.linesOf(ticket));
		check(f.sales.completePendingSale(ticket.getId(), f.request(sent(a, "1", 20)), f.cashier), 80, 20);
		check(f.sales.splitAndPay(table.getId(), f.split(table, f.linesOf(table).get(0)), f.cashier), 80, 20);
		rights.storedLines.clear();
		assertEquals(none.getSalesNumber(), refused(() -> f.sales.updatePendingSale(none.getId(), f.request(sent(a, "1", 20)),
				f.cashier)).getTicket().getSalesNumber(), "named in the event");
		refused(() -> f.sales.completePendingSale(none.getId(), f.request(sent(a, "1", 20)), f.cashier));
		refused(() -> f.sales.savePendingSale(f.request(sent(a, "1", 20)), f.cashier));
	}

	@Test
	@DisplayName("A false SALES_DISCOUNT made by hand never passes: too high, on an item without a discount, an amount without a"
			+ " percentage; a discount typed by the cashier still asks the right")
	void madeByHand() {
		refused(() -> f.sales.processCompleteSale(f.request(sent(a, "1", 21)), f.cashier));
		refused(() -> f.sales.processCompleteSale(f.request(sent(plain, "1", 5)), f.cashier));
		SaleLineDTO amount = sent(a, "1", 90);
		amount.setDiscountPercentage(null);
		refused(() -> f.sales.processCompleteSale(f.request(amount), f.cashier));
		SaleLineDTO more = sent(a, "1", 20); // its right percentage, a larger amount
		more.setDiscountAmount(20.002);
		refused(() -> f.sales.processCompleteSale(f.request(more), f.cashier));
		refused(() -> f.sales.savePendingSale(f.request(more), f.cashier));
		SaleLineDTO typed = sent(a, "1", 25);
		typed.setDiscountSource("MANUAL");
		assertThrows(TillRightRequiredException.class, () -> f.sales.processCompleteSale(f.request(typed), f.cashier));
	}

	@Test
	@DisplayName("The ERP's discounts used (enable-sales-price-group): the right is asked, as before 3.12.0")
	void erpDiscounts() {
		InMemoryStock.set(rights.guard, TillRightsGuard.class, "pricingService", new PricingService() {
			@Override
			public boolean usesErpDiscounts() {
				return true;
			}
		});
		assertThrows(TillRightRequiredException.class,
				() -> f.sales.processCompleteSale(f.request(sent(a, "1", 20)), f.cashier));
	}

	@Test
	@DisplayName("A held ticket at 20 %, sent back by hand with the 20 % and a larger amount: refused, updated or paid")
	void heldWithALargerAmount() throws Exception {
		SalesHeader ticket = f.sales.savePendingSale(f.request(sent(a, "1", 20)), f.cashier);
		rights.storedLines.addAll(f.linesOf(ticket));
		SaleLineDTO more = sent(a, "1", 20);
		more.setDiscountAmount(90.0);
		refused(() -> f.sales.updatePendingSale(ticket.getId(), f.request(more), f.cashier));
		refused(() -> f.sales.completePendingSale(ticket.getId(), f.request(more), f.cashier));
		check(f.sales.completePendingSale(ticket.getId(), f.request(sent(a, "1", 20)), f.cashier), 80, 20);
	}

	@Test
	@DisplayName("Every sale endpoint with the real check behind it: process-sale, save-pending, update-pending, complete-pending: 409,"
			+ " its code, the line; the held ticket stays as it was; a bill paid in parts takes the held lines, never refused")
	void everyEndpoint() throws Exception {
		SalesHeader held = f.sales.savePendingSale(f.request(sent(plain, "1", 0)), f.cashier);
		SalesHeader table = f.sales.savePendingSale(f.request(sent(a, "1", 20), sent(plain, "1", 0)), f.cashier);
		discount.setPercentage(null);
		SalesHeaderAPI api = new SalesHeaderAPI();
		InMemoryStock.set(api, _BaseController.class, "service", f.sales);
		InMemoryStock.set(api, SalesHeaderAPI.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return f.cashier;
			}
		});
		List<ResponseEntity<?>> answers = Arrays.asList(api.processSale(f.request(sent(plain, "1", 0), sent(a, "1", 20))),
				api.savePendingSale(f.request(sent(plain, "1", 0), sent(a, "1", 20))),
				api.updatePendingSale(held.getId(), f.request(sent(plain, "1", 0), sent(a, "1", 20))),
				api.completePendingSale(held.getId(), f.request(sent(plain, "1", 0), sent(a, "1", 20))));
		for (ResponseEntity<?> answer : answers) {
			assertEquals(409, answer.getStatusCodeValue());
			Map<?, ?> body = (Map<?, ?>) answer.getBody();
			assertEquals("ITEM_DISCOUNT_CHANGED", body.get("code"));
			Map<?, ?> line = (Map<?, ?>) ((List<?>) ((Map<?, ?>) body.get("params")).get("lines")).get(0);
			assertEquals("1 A 20.0 0.0", line.get("lineIndex") + " " + line.get("itemCode") + " " + line.get("sent") + " " + line.get("now"));
		}
		assertEquals(1, f.linesOf(held).size());
		assertEquals(TransactionStatus.PENDING, held.getStatus());
		check(f.sales.splitAndPay(table.getId(), f.split(table, f.linesOf(table).get(0)), f.cashier), 80, 20);
	}

	@Test
	@DisplayName("40 discounted lines checked: each priced once, not twice; the same answer")
	void eachLinePricedOnce() {
		int[] priced = { 0 };
		InMemoryStock.set(rights.guard, TillRightsGuard.class, "pricingService", new PricingService() {
			@Override
			public ItemDiscountsOfDay itemDiscountsOn(LocalDate day) {
				return new ItemDiscountsOfDay(codes -> codes.contains("A") ? Arrays.asList(discount) : Arrays.asList());
			}

			@Override
			public PricingResult calculateItemPrice(Item item, Customer customer, BigDecimal quantity, String center,
					ItemDiscountsOfDay discounts) {
				priced[0]++;
				return super.calculateItemPrice(item, customer, quantity, center, discounts);
			}
		});
		SaleLineDTO[] lines = new SaleLineDTO[40];
		Arrays.setAll(lines, i -> sent(a, String.valueOf(1 + i), 20));
		rights.guard.checkSale(f.request(lines), f.cashier, null, null, "SALE");
		assertEquals(40, priced[0]);
		assertTrue(rights.log.isEmpty(), "no right used");
		lines[7] = sent(a, "1", 25);
		priced[0] = 0;
		assertEquals("7", ((Map<?, ?>) ((List<?>) refused(() -> rights.guard.checkSale(f.request(lines), f.cashier, null, null, "SALE"))
				.getParams().get("lines")).get(0)).get("lineIndex").toString());
		assertEquals(40, priced[0]);
	}

	private static ItemDiscountChangedRefusal refused(org.junit.jupiter.api.function.Executable save) {
		return assertThrows(ItemDiscountChangedRefusal.class, save);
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
	@DisplayName("2 B at 20 %, one free by a \"buy A, get B\": promotionId with SALES_DISCOUNT: the free line gets the promotion only")
	void freePieceOfAnotherArticle() throws Exception {
		f.promotion(71, "BUY-A").setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		rights.promotion(71, true);
		SaleLineDTO b = sent(a, "1", 20);
		b.setFreeQuantity(1);
		b.setPromotionId(71L);
		List<SalesLine> lines = f.linesOf(f.sales.processCompleteSale(f.request(sent(plain, "1", 0), b), f.cashier));
		assertEquals(3, lines.size());
		SalesLine paid = lines.get(1), free = lines.get(2);
		assertEquals("SALES_DISCOUNT", paid.getDiscountSource());
		assertNull(paid.getPromotion());
		assertEquals(80.0, paid.getLineTotalIncludingVat(), 1e-3);
		assertEquals(71L, free.getPromotion().getId());
		assertEquals(0.0, free.getLineTotalIncludingVat(), 1e-9);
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
		refused(() -> f.sales.processCompleteSale(f.request(sent(a, "1", 20)), f.cashier));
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
