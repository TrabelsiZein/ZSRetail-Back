package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.PromotionAfterLast;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO.SaleLineDTO;
import com.digithink.zsretail.store.exception.MemberSaleRefusal;

/**
 * 3.12.0, topic 3, B (docs/modules/promotion.md, "The progressive promotion"): the real path, from the cart to the saved
 * ticket. The cart is priced by the real engine (PromotionEngineFixture), each line is sent as the till sends it (the
 * answer's amount, the line's total after it), and the ticket is saved by the real sale save (SaleFixture), which prices it
 * again (MemberSaleCheck). The four amounts of the request: 244, 320, 293 and 268, at the four moments a ticket is saved;
 * a discount above the server's refused, nothing written; a held ticket; a table's bill; what the saved line holds for the
 * receipt, the reports and the ERP. Prices VAT included (19 %): 100, 80, 60, 50 and 40.
 */
class PromotionProgressiveSaleTest {

	/** The four moments a ticket is saved. */
	enum Moment {
		SALE, HOLD, UPDATE, PAY
	}

	private static final double[] PRICES = { 100, 80, 60, 50, 40 };

	private SaleFixture f;
	private PromotionEngineFixture engine;
	private Promotion prog;
	private final Item[] items = new Item[PRICES.length];
	/** The cart passes the save's check asked for: the items priced. */
	private final List<String> passes = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		f = new SaleFixture();
		engine = new PromotionEngineFixture();
		for (int i = 0; i < PRICES.length; i++) {
			items[i] = f.item("P" + (int) PRICES[i], PRICES[i]);
			engine.item(items[i].getId(), null, PRICES[i] / 1.19); // the engine's prices are before VAT
		}
		prog = engine.progressive("PROG", PromotionScope.ALL_ITEMS, "2:10;3:30;4:40", PromotionAfterLast.NEW_CYCLE);
		f.promotions.put(prog.getId(), prog);

		MemberPromotions members = new MemberPromotions(id -> null, LoyaltyProgram::new, () -> false);
		engine.inject("memberPromotions", members);
		engine.inject("customerRepository", proxy(CustomerRepository.class,
				(m, args) -> "findById".equals(m) ? Optional.of(f.customer) : UNHANDLED));
		PromotionCalculationService pricing = new PromotionCalculationService() {
			@Override
			public CartCalculateResponseDTO calculateCartPromotion(Double total, List<CartItemDTO> cart, List<String> codes,
					Long customerId, String card, Long memberId) {
				passes.add(cart.stream().map(i -> i.getItemId() + "x" + i.getQuantity().stripTrailingZeros().toPlainString())
						.collect(Collectors.joining(" ")));
				return engine.engine.calculateCartPromotion(total, cart, codes, customerId, card, memberId);
			}
		};
		set(f.sales, SalesHeaderService.class, "memberSaleCheck", new MemberSaleCheck(
				proxy(PromotionRepository.class, (m, args) -> "findById".equals(m)
						? Optional.ofNullable(f.promotions.get(args[0])) : UNHANDLED),
				members, pricing, proxy(SalesLineRepository.class,
						(m, args) -> "findBySalesHeader".equals(m) ? f.linesOf((SalesHeader) args[0]) : UNHANDLED)));
		set(f.sales, SalesHeaderService.class, "splitTicketDiscount", new SplitTicketDiscount(pricing, null));
	}

	// ─── The four amounts, from the cart to the saved ticket ───────

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("100 + 80 + 60 + 50: the saved ticket is 244; each line its own amount, no percentage, the promotion")
	void fourItems(Moment moment) throws Exception {
		SalesHeader saved = saved(moment, 244.0, cart(0, 1, 1, 1, 2, 1, 3, 1));
		List<SalesLine> lines = f.linesOf(saved);
		assertEquals(Arrays.asList(100.0, 72.0, 42.0, 30.0), totals(lines));
		assertEquals(Arrays.asList(null, 8.0, 18.0, 20.0), lines.stream().map(SalesLine::getDiscountAmount).collect(Collectors.toList()));
		for (SalesLine line : lines.subList(1, 4)) {
			assertSame(prog, line.getPromotion());
			assertNull(line.getDiscountPercentage());
		}
		assertNull(lines.get(0).getPromotion(), "the dearest piece pays its price: nothing to say on its line");
	}

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("4 x 100 on one line: the saved ticket is 320, the line one amount of 80")
	void onePiecePrice(Moment moment) throws Exception {
		SalesLine line = f.linesOf(saved(moment, 320.0, cart(0, 4))).get(0);
		assertEquals(0, new BigDecimal("4").compareTo(line.getQuantity()));
		assertEquals(80.0, line.getDiscountAmount(), 1e-9);
		assertNull(line.getDiscountPercentage());
		assertEquals(320.0, line.getLineTotalIncludingVat(), 1e-9);
		assertEquals(320.0 / 1.19, line.getLineTotal(), 1e-6);
		assertEquals(100.0, line.getUnitPriceIncludingVat(), 1e-9);
		assertSame(prog, line.getPromotion());
	}

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("100 + 80 + 60 + 50 + 40: a new cycle after the 4th piece: 293; the last percentage kept: 268")
	void afterTheLastPiece(Moment moment) throws Exception {
		assertEquals(Arrays.asList(100.0, 80.0, 54.0, 35.0, 24.0), totals(f.linesOf(saved(moment, 293.0, cart(0, 1, 1, 1, 2, 1, 3, 1, 4, 1)))));
		prog.setProgressiveAfterLast(PromotionAfterLast.KEEP_LAST);
		assertEquals(Arrays.asList(100.0, 72.0, 42.0, 30.0, 24.0), totals(f.linesOf(saved(moment, 268.0, cart(0, 1, 1, 1, 2, 1, 3, 1, 4, 1)))));
	}

	// ─── Priced again at the save ──────────────────────────────────

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("A discount above the server's: refused with 409 PROMOTION_SALE_PRICE_CHANGED, nothing written; one millime more"
			+ " and a smaller one pass")
	void largerDiscount(Moment moment) throws Exception {
		ProcessSaleRequestDTO wrong = ticket(cart(0, 1, 1, 1, 2, 1, 3, 1));
		discount(wrong, 3, 25.0); // the 50 at -25 instead of -20
		MemberSaleRefusal refusal = refused(moment, wrong, MemberSaleCheck.PROMOTION_PRICE_CHANGED);
		assertEquals(MemberSaleRefusal.STATUS, 409);
		assertEquals(25.0, refusal.getParams().get("sent"));
		assertEquals(20.0, refusal.getParams().get("allowed"));
		assertEquals("PROG", refusal.getParams().get("promotionName"));
		assertEquals(items[3].getId(), refusal.getParams().get("itemId"));
		assertNull(refusal.getRemoved(), "no event: the till prices the ticket again");
		assertEquals(Arrays.asList("error", "code", "params"), new ArrayList<>(refusal.body().keySet()));

		ProcessSaleRequestDTO millime = ticket(cart(0, 1, 1, 1, 2, 1, 3, 1));
		discount(millime, 3, 20.001);
		assertNotNull(save(moment, heldFor(moment), millime));
		ProcessSaleRequestDTO smaller = ticket(cart(0, 1, 1, 1, 2, 1, 3, 1));
		discount(smaller, 3, 15.0);
		assertEquals(249.0, save(moment, heldFor(moment), smaller).getTotalAmount(), 1e-9);
	}

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("A cart not priced again: the 100 taken out, the three others sent with the amounts of four pieces (8 + 18 + 20):"
			+ " three pieces give 0 + 6 + 15: refused; the promotion stopped meanwhile: refused")
	void cartNotPricedAgain(Moment moment) throws Exception {
		ProcessSaleRequestDTO four = ticket(cart(0, 1, 1, 1, 2, 1, 3, 1));
		ProcessSaleRequestDTO stale = f.request(four.getLines().subList(1, 4).toArray(new SaleLineDTO[0]));
		MemberSaleRefusal refusal = refused(moment, stale, MemberSaleCheck.PROMOTION_PRICE_CHANGED);
		assertEquals(8.0, refusal.getParams().get("sent"));
		assertEquals(0.0, refusal.getParams().get("allowed"));

		ProcessSaleRequestDTO right = ticket(cart(0, 1, 1, 1, 2, 1, 3, 1));
		prog.setActive(false);
		refusal = refused(moment, right, MemberSaleCheck.PROMOTION_PRICE_CHANGED);
		assertEquals(8.0, refusal.getParams().get("sent"));
		assertEquals(0.0, refusal.getParams().get("allowed"));
	}

	@Test
	@DisplayName("Only a ticket with a progressive promotion is priced again, once per save; any other is saved as before")
	void onlyWithAProgressivePromotion() throws Exception {
		Promotion ten = engine.percent("TEN", PromotionScope.ITEM, 10);
		ten.setItem(engine.items.get(items[0].getId()));
		f.promotions.put(ten.getId(), ten);
		prog.setActive(false);
		f.sales.processCompleteSale(f.request(SaleFixture.line(items[1], "2")), f.cashier);
		f.sales.processCompleteSale(f.request(SaleFixture.promoted(items[0], "1", ten.getId(), 10)), f.cashier);
		// a public percentage sent too large: never checked, as before (the till's rights are another matter)
		f.sales.processCompleteSale(f.request(SaleFixture.promoted(items[0], "1", ten.getId(), 50)), f.cashier);
		assertTrue(passes.isEmpty(), passes.toString());

		prog.setActive(true);
		saved(Moment.SALE, 256.0, cart(1, 4)); // 4 x 80: 80 + 72 + 56 + 48
		assertEquals(1, passes.size(), passes.toString());
	}

	// ─── A held ticket, a table's bill ─────────────────────────────

	@Test
	@DisplayName("A held ticket: held with its amounts, saved again with one more piece, then paid: each time the engine's amounts")
	void heldTicket() throws Exception {
		SalesHeader held = f.sales.savePendingSale(ticket(cart(0, 1, 1, 1, 2, 1, 3, 1)), f.cashier);
		assertEquals(TransactionStatus.PENDING, held.getStatus());
		assertEquals(Arrays.asList(100.0, 72.0, 42.0, 30.0), totals(f.linesOf(held)));
		assertSame(prog, f.linesOf(held).get(3).getPromotion());

		f.sales.updatePendingSale(held.getId(), ticket(cart(0, 1, 1, 1, 2, 1, 3, 1, 4, 1)), f.cashier);
		assertEquals(Arrays.asList(100.0, 80.0, 54.0, 35.0, 24.0), totals(f.linesOf(held)));

		SalesHeader paid = f.sales.completePendingSale(held.getId(), ticket(cart(0, 1, 1, 1, 2, 1, 3, 1, 4, 1)), f.cashier);
		assertEquals(293.0, paid.getTotalAmount(), 1e-9);
		assertEquals(293.0, totals(f.linesOf(paid)).stream().mapToDouble(Double::doubleValue).sum(), 1e-9);
		assertEquals(3, passes.size(), "priced again at each save");

		// recalled and paid without being priced again after a piece left: refused, the ticket stays held as it was
		SalesHeader other = f.sales.savePendingSale(ticket(cart(0, 1, 1, 1, 2, 1, 3, 1)), f.cashier);
		ProcessSaleRequestDTO four = ticket(cart(0, 1, 1, 1, 2, 1, 3, 1));
		ProcessSaleRequestDTO stale = f.request(four.getLines().subList(1, 4).toArray(new SaleLineDTO[0]));
		assertEquals(MemberSaleCheck.PROMOTION_PRICE_CHANGED, assertThrows(MemberSaleRefusal.class,
				() -> f.sales.completePendingSale(other.getId(), stale, f.cashier)).getCode());
		assertEquals(TransactionStatus.PENDING, other.getStatus());
		assertEquals(4, f.linesOf(other).size());
	}

	@Test
	@DisplayName("A table's bill with a progressive line is not paid in parts (the preview says it too): PROMOTION_SALE_SPLIT; paid"
			+ " at once: 244")
	void tableBill() throws Exception {
		SalesHeader table = f.sales.savePendingSale(ticket(cart(0, 1, 1, 1, 2, 1, 3, 1)), f.cashier);
		SalesLine part = f.linesOf(table).get(0);
		int tickets = f.headers.size();
		MemberSaleRefusal preview = assertThrows(MemberSaleRefusal.class,
				() -> f.sales.splitPreview(table.getId(), Arrays.asList(part.getId()), null));
		assertEquals(MemberSaleCheck.PROMOTION_SPLIT, preview.getCode());
		assertEquals("PROG", preview.getParams().get("promotionName"));
		assertEquals(MemberSaleCheck.PROMOTION_SPLIT, assertThrows(MemberSaleRefusal.class,
				() -> f.sales.splitAndPay(table.getId(), f.split(table, part), f.cashier)).getCode());
		assertEquals(tickets, f.headers.size());
		assertEquals(TransactionStatus.PENDING, table.getStatus());
		assertEquals(4, f.linesOf(table).size());
		assertEquals(244.0, f.sales.completePendingSale(table.getId(), ticket(cart(0, 1, 1, 1, 2, 1, 3, 1)), f.cashier).getTotalAmount(), 1e-9);
	}

	// ─── A fixed amount per piece (topic 4c) ───────────────────────

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("Topic 4c, 3 x 40 at 5 off a piece: the saved ticket is 105, the line one amount of 15; priced again at the save:"
			+ " 20 sent is refused with 409 PROMOTION_SALE_PRICE_CHANGED")
	void amountPerPiece(Moment moment) throws Exception {
		prog.setActive(false);
		Promotion five = perPiece();
		SalesLine line = f.linesOf(saved(moment, 105.0, cart(4, 3))).get(0);
		assertEquals(15.0, line.getDiscountAmount(), 1e-9);
		assertNull(line.getDiscountPercentage());
		assertSame(five, line.getPromotion());
		assertEquals(1, passes.size(), "priced again once: " + passes);
		ProcessSaleRequestDTO wrong = ticket(cart(4, 3));
		discount(wrong, 0, 20.0);
		MemberSaleRefusal refusal = refused(moment, wrong, MemberSaleCheck.PROMOTION_PRICE_CHANGED);
		assertEquals(20.0, refusal.getParams().get("sent"));
		assertEquals(15.0, refusal.getParams().get("allowed"));
		assertEquals("FIVE", refusal.getParams().get("promotionName"));
	}

	@Test
	@DisplayName("Topic 4c, the same amount once for the line: 115, never priced again at the save, as before")
	void amountOnceForTheLine() throws Exception {
		prog.setActive(false);
		perPiece().setDiscountPerPiece(null);
		assertEquals(115.0, f.sales.processCompleteSale(ticket(cart(4, 3)), f.cashier).getTotalAmount(), 1e-9);
		assertTrue(passes.isEmpty(), passes.toString());
	}

	@Test
	@DisplayName("Topic 4c, with a remise supplémentaire of 20 %: 3 x 40, 15 then 20 % of 105: the line keeps 36 off, 21 of them the extra's")
	void amountPerPieceWithExtra() throws Exception {
		prog.setActive(false);
		Promotion five = perPiece();
		five.setExtraDiscountPercentage(20.0);
		five.setExtraStartDate(java.time.LocalDate.now().minusDays(1));
		ProcessSaleRequestDTO ticket = ticket(cart(4, 3));
		ticket.getLines().get(0).setPromotionExtraPercentage(20.0);
		SalesHeader saved = f.sales.processCompleteSale(ticket, f.cashier);
		assertEquals(84.0, saved.getTotalAmount(), 1e-9);
		SalesLine line = f.linesOf(saved).get(0);
		assertEquals(36.0, line.getDiscountAmount(), 1e-9);
		assertEquals(20.0, line.getPromotionExtraPercentage());
		assertEquals(21.0, line.getPromotionExtraAmount(), 1e-9);
	}

	@Test
	@DisplayName("Topic 4c, a table paid in parts: 3 x 40 at 5 off a piece and 100: the line paid first keeps its 15 off (105), the"
			+ " rest pays 100; the other way round too; the parts are the table at once (205)")
	void amountPerPieceOnASplitTable() throws Exception {
		prog.setActive(false);
		Promotion five = perPiece();
		for (int first = 0; first < 2; first++) {
			SalesHeader table = f.sales.savePendingSale(ticket(cart(4, 3, 0, 1)), f.cashier);
			SalesLine line = f.linesOf(table).get(first);
			double[] amounts = first == 0 ? new double[] { 105, 100 } : new double[] { 100, 105 };
			assertEquals(amounts[0], f.sales.splitPreview(table.getId(), Arrays.asList(line.getId()), null).total, 1e-9);
			SalesHeader part = f.sales.splitAndPay(table.getId(), f.split(table, line), f.cashier);
			assertEquals(amounts[0], part.getTotalAmount(), 1e-9);
			SalesHeader rest = f.sales.completePendingSale(table.getId(), ticket(first == 0 ? cart(0, 1) : cart(4, 3)), f.cashier);
			assertEquals(amounts[1], rest.getTotalAmount(), 1e-9);
			SalesLine reduced = f.linesOf(first == 0 ? part : rest).get(0);
			assertEquals(15.0, reduced.getDiscountAmount(), 1e-9);
			assertEquals(105.0, reduced.getLineTotalIncludingVat(), 1e-9);
			assertNull(reduced.getDiscountPercentage());
			assertSame(five, reduced.getPromotion());
		}
	}

	@Test
	@DisplayName("Topic 4c, a table paid in parts, 5 off a piece from 3 pieces, two lines (1 + 2): the piece paid first keeps its 5;"
			+ " the two left are no more 3: their old amount is refused, priced again they pay 80")
	void amountPerPieceFromThreeOnASplitTable() throws Exception {
		prog.setActive(false);
		Promotion five = perPiece();
		five.setPromotionType(com.digithink.zsretail.core.model.enumeration.PromotionType.QUANTITY_PROMOTION);
		five.setMinimumQuantity(3);
		ProcessSaleRequestDTO bill = ticket(cart(4, 1, 4, 2));
		assertEquals(105.0, bill.getTotalAmount(), 1e-9);
		SalesHeader table = f.sales.savePendingSale(bill, f.cashier);
		assertEquals(35.0, f.sales.splitAndPay(table.getId(), f.split(table, f.linesOf(table).get(0)), f.cashier).getTotalAmount(), 1e-9);
		ProcessSaleRequestDTO old = f.request(bill.getLines().get(1));
		assertEquals(MemberSaleCheck.PROMOTION_PRICE_CHANGED, assertThrows(MemberSaleRefusal.class,
				() -> f.sales.completePendingSale(table.getId(), old, f.cashier)).getCode());
		assertEquals(80.0, f.sales.completePendingSale(table.getId(), ticket(cart(4, 2)), f.cashier).getTotalAmount(), 1e-9);
	}

	/** 5 off each piece of the item at 40. */
	private Promotion perPiece() {
		Promotion five = engine.fixed("FIVE", PromotionScope.ITEM, 5);
		five.setItem(engine.items.get(items[4].getId()));
		five.setDiscountPerPiece(true);
		f.promotions.put(five.getId(), five);
		return five;
	}

	// ─── Helpers ───────────────────────────────────────────────────

	/** A cart: item index, quantity, item index, quantity... */
	private static int[][] cart(int... pairs) {
		int[][] lines = new int[pairs.length / 2][];
		for (int i = 0; i < lines.length; i++) {
			lines[i] = new int[] { pairs[2 * i], pairs[2 * i + 1] };
		}
		return lines;
	}

	/** The till: the cart priced by the engine, each line sent with what its answer says, the ticket's total their sum. */
	private ProcessSaleRequestDTO ticket(int[][] cart) {
		List<CartItemDTO> asked = new ArrayList<>();
		double total = 0;
		for (int[] line : cart) {
			asked.add(new CartItemDTO(items[line[0]].getId(), BigDecimal.valueOf(line[1]), PRICES[line[0]] / 1.19));
			total += PRICES[line[0]] * line[1];
		}
		CartCalculateResponseDTO priced = engine.engine.calculateCartPromotion(total, asked, codes(), SaleFixture.CUSTOMER_ID, null, null);
		SaleLineDTO[] sent = new SaleLineDTO[cart.length];
		for (int i = 0; i < cart.length; i++) {
			sent[i] = sent(items[cart[i][0]], cart[i][1], priced.getLineResults().get(i));
		}
		return f.request(sent);
	}

	/**
	 * A line as the till sends it from the engine's answer: the discount (a percentage, or one amount for the line), the total
	 * after it, the source and the promotion when the answer takes something off.
	 */
	private static SaleLineDTO sent(Item item, int quantity, PriceCalculateResponseDTO answer) {
		SaleLineDTO line = SaleFixture.line(item, String.valueOf(quantity));
		double discount = LineDiscounts.money(line.getLineTotalIncludingVat(), answer.getDiscountPercentage(), answer.getDiscountAmount());
		if (discount > 0) {
			line.setDiscountPercentage(answer.getDiscountPercentage());
			line.setDiscountSource(answer.getSource());
			line.setPromotionId(answer.getPromotionId());
			discount(line, discount);
		}
		return line;
	}

	private static void discount(SaleLineDTO line, double discount) {
		double net = Quantities.roundAmount(line.getUnitPriceIncludingVat() * line.getQuantity().doubleValue() - discount);
		line.setDiscountAmount(discount);
		line.setLineTotalIncludingVat(net);
		line.setLineTotal(net / 1.19);
		line.setVatAmount(net - net / 1.19);
	}

	/** Another discount on a line of the ticket, the ticket's totals after it. */
	private void discount(ProcessSaleRequestDTO ticket, int line, double discount) {
		discount(ticket.getLines().get(line), discount);
		ProcessSaleRequestDTO again = f.request(ticket.getLines().toArray(new SaleLineDTO[0]));
		ticket.setSubtotal(again.getSubtotal());
		ticket.setTaxAmount(again.getTaxAmount());
		ticket.setTotalAmount(again.getTotalAmount());
		ticket.setPaidAmount(again.getPaidAmount());
		ticket.setPayments(again.getPayments());
	}

	/** A ticket already on hold, without any promotion, for the moments that need one. */
	private SalesHeader heldFor(Moment moment) throws Exception {
		if (moment != Moment.UPDATE && moment != Moment.PAY) {
			return null;
		}
		boolean active = Boolean.TRUE.equals(prog.getActive());
		prog.setActive(false);
		int before = passes.size();
		SalesHeader held = f.sales.savePendingSale(f.request(SaleFixture.line(items[4], "1")), f.cashier);
		assertEquals(before, passes.size());
		prog.setActive(active);
		return held;
	}

	private SalesHeader save(Moment moment, SalesHeader held, ProcessSaleRequestDTO request) throws Exception {
		switch (moment) {
			case SALE:
				return f.sales.processCompleteSale(request, f.cashier);
			case HOLD:
				return f.sales.savePendingSale(request, f.cashier);
			case UPDATE:
				return f.sales.updatePendingSale(held.getId(), request, f.cashier);
			default:
				return f.sales.completePendingSale(held.getId(), request, f.cashier);
		}
	}

	/** The cart priced, sent and saved at this moment: the ticket's total and the sum of its lines. */
	private SalesHeader saved(Moment moment, double total, int[][] cart) throws Exception {
		SalesHeader saved = save(moment, heldFor(moment), ticket(cart));
		assertEquals(total, saved.getTotalAmount(), 1e-9);
		assertEquals(total, totals(f.linesOf(saved)).stream().mapToDouble(Double::doubleValue).sum(), 1e-9);
		return saved;
	}

	/** Refused with this code, and nothing written: the tickets and the lines as they were. */
	private MemberSaleRefusal refused(Moment moment, ProcessSaleRequestDTO request, String code) throws Exception {
		SalesHeader held = heldFor(moment);
		List<Long> tickets = new ArrayList<>(f.headers.keySet());
		List<SalesLine> lines = new ArrayList<>(f.savedLines);
		TransactionStatus status = held == null ? null : held.getStatus();
		Double total = held == null ? null : held.getTotalAmount();
		MemberSaleRefusal refusal = assertThrows(MemberSaleRefusal.class, () -> save(moment, held, request));
		assertEquals(code, refusal.getCode());
		assertEquals(tickets, new ArrayList<>(f.headers.keySet()));
		assertEquals(lines, f.savedLines);
		if (held != null) {
			assertEquals(status, held.getStatus());
			assertEquals(total, held.getTotalAmount());
		}
		return refusal;
	}

	private static List<Double> totals(List<SalesLine> lines) {
		return lines.stream().map(line -> Quantities.roundAmount(line.getLineTotalIncludingVat())).collect(Collectors.toList());
	}
}
