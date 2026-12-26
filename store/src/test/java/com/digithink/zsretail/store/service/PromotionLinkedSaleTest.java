package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.PromotionEngineFixture.codes;
import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.enumeration.PromotionPartRole;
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
 * 3.12.0, the linked offers (docs/modules/promotion.md, "Linked offers"): the real path, from the cart to the saved ticket.
 * The cart is priced by the real engine, each line is sent as the till sends it (a percentage gift: the answer's amount; a
 * free gift: the paid pieces, the free ones and their promotion apart), and the ticket is saved by the real sale save, which
 * prices it again (MemberSaleCheck). Prices VAT included (19 %): A is 60 and 40, B is 80 and 50; for 2 pieces of A, one of B.
 */
class PromotionLinkedSaleTest {

	/** The four moments a ticket is saved. */
	enum Moment {
		SALE, HOLD, UPDATE, PAY
	}

	private static final double[] PRICES = { 60, 40, 80, 50, 20 };

	private SaleFixture f;
	private PromotionEngineFixture engine;
	private Promotion offer;
	private final Item[] items = new Item[PRICES.length];
	/** The cart passes the save's check asked for. */
	private final List<String> passes = new ArrayList<>();

	@BeforeEach
	void setUp() throws Exception {
		f = new SaleFixture();
		engine = new PromotionEngineFixture();
		for (int i = 0; i < PRICES.length; i++) {
			items[i] = f.item("P" + (int) PRICES[i], PRICES[i]);
			engine.item(items[i].getId(), null, PRICES[i] / 1.19); // the engine's prices are before VAT
		}
		offer = offer(50.0);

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

	/** For 2 pieces of the items at 60 and 40, one piece of the items at 80 and 50: free (null) or at a percentage. */
	private Promotion offer(Double percentage) {
		Promotion p = engine.linked("A-B", 2, percentage);
		for (int i = 0; i < 4; i++) {
			engine.part(p, i < 2 ? PromotionPartRole.BUY : PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I" + items[i].getId());
		}
		f.promotions.put(p.getId(), p);
		return p;
	}

	// ─── A gift at a percentage ────────────────────────────────────

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("60 + 40 of A, 80 + 50 of B at -50 %: the saved ticket is 205; the gift's line one amount of 25 under the offer;"
			+ " priced again once at the save: 40 sent is refused with 409 PROMOTION_SALE_PRICE_CHANGED")
	void giftAtAPercentage(Moment moment) throws Exception {
		List<SalesLine> lines = f.linesOf(saved(moment, 205.0, cart(0, 1, 1, 1, 2, 1, 3, 1)));
		assertEquals(4, lines.size());
		SalesLine gift = lines.get(3);
		assertEquals(25.0, gift.getDiscountAmount(), 1e-9);
		assertNull(gift.getDiscountPercentage());
		assertEquals("PROMOTION", gift.getDiscountSource());
		assertSame(offer, gift.getPromotion());
		assertEquals(25.0, gift.getLineTotalIncludingVat(), 1e-9);
		for (int i = 0; i < 3; i++) {
			assertNull(lines.get(i).getPromotion(), "line " + i);
		}
		assertEquals(1, passes.size(), "priced again once: " + passes);
		ProcessSaleRequestDTO wrong = ticket(cart(0, 1, 1, 1, 2, 1, 3, 1));
		discount(wrong, 3, 40.0);
		MemberSaleRefusal refusal = refused(moment, wrong, MemberSaleCheck.PROMOTION_PRICE_CHANGED);
		assertEquals(40.0, refusal.getParams().get("sent"));
		assertEquals(25.0, refusal.getParams().get("allowed"));
		assertEquals("A-B", refusal.getParams().get("promotionName"));
		assertEquals(items[3].getId(), refusal.getParams().get("itemId"));
	}

	@ParameterizedTest
	@EnumSource(Moment.class)
	@DisplayName("The gift sent on the dearer piece, or kept after a piece that bought it was taken off: refused, nothing written")
	void giftNotTheServers(Moment moment) throws Exception {
		ProcessSaleRequestDTO dearer = ticket(cart(0, 1, 1, 1, 2, 1, 3, 1));
		SaleLineDTO[] sent = dearer.getLines().toArray(new SaleLineDTO[0]);
		sent[3] = SaleFixture.line(items[3], "1");
		sent[2].setDiscountSource("PROMOTION");
		sent[2].setPromotionId(offer.getId());
		discount(sent[2], 40.0);
		MemberSaleRefusal refusal = refused(moment, f.request(sent), MemberSaleCheck.PROMOTION_PRICE_CHANGED);
		assertEquals(40.0, refusal.getParams().get("sent"));
		assertEquals(0.0, refusal.getParams().get("allowed"));
		passes.clear();
		ProcessSaleRequestDTO whole = ticket(cart(0, 1, 1, 1, 2, 1, 3, 1));
		ProcessSaleRequestDTO less = f.request(whole.getLines().get(0), whole.getLines().get(2), whole.getLines().get(3));
		assertEquals(0.0, refused(moment, less, MemberSaleCheck.PROMOTION_PRICE_CHANGED).getParams().get("allowed"));
	}

	@Test
	@DisplayName("A ticket without a linked offer is not priced again at the save, as before; a smaller discount than the server's passes")
	void onlyWithAnOffer() throws Exception {
		assertEquals(100.0, f.sales.processCompleteSale(ticket(cart(0, 1, 1, 1)), f.cashier).getTotalAmount(), 1e-9);
		assertEquals(190.0, f.sales.processCompleteSale(ticket(cart(0, 1, 2, 1, 3, 1)), f.cashier).getTotalAmount(), 1e-9);
		assertTrue(passes.isEmpty(), passes.toString());
		ProcessSaleRequestDTO smaller = ticket(cart(0, 1, 1, 1, 2, 1, 3, 1));
		discount(smaller, 3, 10.0);
		assertEquals(220.0, f.sales.processCompleteSale(smaller, f.cashier).getTotalAmount(), 1e-9);
	}

	// ─── A free gift ───────────────────────────────────────────────

	@Test
	@DisplayName("Free, 60 + 40 of A and 2 pieces at 50: 150; the paid piece on its line, the free one on a free line under the offer;"
			+ " the whole line free: 100; a free piece without the pieces that buy it is refused")
	void freeGift() throws Exception {
		offer.setActive(false);
		Promotion free = offer(null);
		ProcessSaleRequestDTO ticket = ticket(cart(0, 1, 1, 1, 3, 2));
		SaleLineDTO sent = ticket.getLines().get(2);
		assertEquals(0, BigDecimal.ONE.compareTo(sent.getQuantity()), "the till sends the paid pieces");
		assertEquals(1, sent.getFreeQuantity());
		assertEquals(free.getId(), sent.getFreePromotionId());
		assertEquals(free.getId(), sent.getPromotionId(), "no promotion of its own: the answer names the offer, as a \"buy A, get B\"");
		SalesHeader saved = f.sales.processCompleteSale(ticket, f.cashier);
		assertEquals(150.0, saved.getTotalAmount(), 1e-9);
		List<SalesLine> lines = f.linesOf(saved);
		assertEquals(4, lines.size());
		assertNull(lines.get(2).getPromotion());
		assertEquals(50.0, lines.get(2).getLineTotalIncludingVat(), 1e-9);
		assertSame(free, lines.get(3).getPromotion());
		assertEquals(0.0, lines.get(3).getLineTotalIncludingVat(), 1e-9);
		assertEquals(0, BigDecimal.ONE.compareTo(lines.get(3).getQuantity()));
		assertEquals(1, passes.size(), passes.toString());
		assertEquals(items[0].getId() + "x1 " + items[1].getId() + "x1 " + items[3].getId() + "x2", passes.get(0),
				"priced again with every piece of the line");

		ProcessSaleRequestDTO without = f.request(SaleFixture.line(items[0], "1"), ticket.getLines().get(2));
		MemberSaleRefusal refusal = assertThrows(MemberSaleRefusal.class, () -> f.sales.processCompleteSale(without, f.cashier));
		assertEquals(MemberSaleCheck.PROMOTION_PRICE_CHANGED, refusal.getCode());
		assertEquals(50.0, refusal.getParams().get("sent"));
		assertEquals(0.0, refusal.getParams().get("allowed"));
		assertEquals("A-B", refusal.getParams().get("promotionName"));
	}

	@Test
	@DisplayName("A free gift on a line with 20 % of its own: 60 + 40 + 2 pieces at 50, one free: 140, the paid piece under its own promotion, the"
			+ " free one under the offer; 30 % sent is refused: 20 % is allowed on the paid piece only, not on the free one")
	void freeGiftOnADiscountedLine() throws Exception {
		offer.setActive(false);
		Promotion free = offer(null);
		Promotion own = engine.onItem(engine.percent("OWN", com.digithink.zsretail.core.model.enumeration.PromotionScope.ITEM, 20),
				items[3].getId());
		f.promotions.put(own.getId(), own);
		SalesHeader saved = f.sales.processCompleteSale(ticket(cart(0, 1, 1, 1, 3, 2)), f.cashier);
		assertEquals(140.0, saved.getTotalAmount(), 1e-9);
		List<SalesLine> lines = f.linesOf(saved);
		assertSame(own, lines.get(2).getPromotion());
		assertEquals(40.0, lines.get(2).getLineTotalIncludingVat(), 1e-9);
		assertSame(free, lines.get(3).getPromotion());
		ProcessSaleRequestDTO more = ticket(cart(0, 1, 1, 1, 3, 2));
		SaleLineDTO line = more.getLines().get(2);
		line.setDiscountPercentage(30.0);
		line.setLineTotalIncludingVat(35.0);
		MemberSaleRefusal refusal = assertThrows(MemberSaleRefusal.class, () -> f.sales.processCompleteSale(more, f.cashier));
		assertEquals(65.0, refusal.getParams().get("sent"));
		assertEquals(60.0, refusal.getParams().get("allowed"));
	}

	@Test
	@DisplayName("\"A + B gives C free\": 60 + 80 + the piece at 20 free: the saved ticket is 140, the gift a free line under the offer;"
			+ " the same ticket without the piece of B is refused")
	void aAndBGiveC() throws Exception {
		offer.setActive(false);
		Promotion pair = engine.linked("A+B", 1, null);
		engine.part(pair, PromotionPartRole.BUY, PromotionPartLevel.ITEM, "I" + items[0].getId());
		engine.part(pair, PromotionPartRole.BUY_2, PromotionPartLevel.ITEM, "I" + items[2].getId());
		engine.part(pair, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I" + items[4].getId());
		f.promotions.put(pair.getId(), pair);
		ProcessSaleRequestDTO ticket = ticket(cart(0, 1, 2, 1, 4, 1));
		SaleLineDTO gift = ticket.getLines().get(2);
		assertEquals(0, gift.getQuantity().signum(), "no paid piece");
		assertEquals(1, gift.getFreeQuantity());
		assertEquals(pair.getId(), gift.getFreePromotionId());
		SalesHeader saved = f.sales.processCompleteSale(ticket, f.cashier);
		assertEquals(140.0, saved.getTotalAmount(), 1e-9);
		List<SalesLine> lines = f.linesOf(saved);
		SalesLine free = lines.get(lines.size() - 1);
		assertSame(pair, free.getPromotion());
		assertEquals(0.0, free.getLineTotalIncludingVat(), 1e-9);
		assertEquals(1, passes.size(), passes.toString());

		ProcessSaleRequestDTO without = f.request(ticket.getLines().get(0), ticket.getLines().get(2));
		MemberSaleRefusal refusal = assertThrows(MemberSaleRefusal.class, () -> f.sales.processCompleteSale(without, f.cashier));
		assertEquals(MemberSaleCheck.PROMOTION_PRICE_CHANGED, refusal.getCode());
		assertEquals(20.0, refusal.getParams().get("sent"));
		assertEquals(0.0, refusal.getParams().get("allowed"));
	}

	// ─── By the ticket's amount ────────────────────────────────────

	/** From 120, one piece of the items at 80, 50 and 20 free. */
	private Promotion byAmount() {
		offer.setActive(false);
		Promotion p = engine.linked("DES120", 1, null);
		p.setMinimumAmount(120.0);
		for (int i = 2; i < 5; i++) {
			engine.part(p, PromotionPartRole.GIFT, PromotionPartLevel.ITEM, "I" + items[i].getId());
		}
		f.promotions.put(p.getId(), p);
		return p;
	}

	/** The free pieces are the server's when the ticket is paid; put on hold they are not written nor checked, as every free piece. */
	@ParameterizedTest
	@EnumSource(value = Moment.class, names = { "SALE", "PAY" })
	@DisplayName("From 120, one piece free: 60 + 80 + 20: 140, the piece at 20 a free line under the offer; an article taken off without being"
			+ " priced again: refused, nothing written")
	void giftByTheAmount(Moment moment) throws Exception {
		Promotion p = byAmount();
		ProcessSaleRequestDTO ticket = ticket(cart(0, 1, 2, 1, 4, 1));
		SalesHeader saved = save(moment, heldFor(moment), ticket);
		assertEquals(140.0, saved.getTotalAmount(), 1e-9);
		List<SalesLine> given = f.linesOf(saved).stream().filter(line -> line.getPromotion() != null).collect(Collectors.toList());
		assertEquals(1, given.size());
		assertSame(p, given.get(0).getPromotion());
		assertSame(items[4], given.get(0).getItem());
		assertEquals(0.0, given.get(0).getLineTotalIncludingVat(), 1e-9);
		ProcessSaleRequestDTO less = f.request(ticket.getLines().get(1), ticket.getLines().get(2));
		MemberSaleRefusal refusal = refused(moment, less, MemberSaleCheck.PROMOTION_PRICE_CHANGED);
		assertEquals(20.0, refusal.getParams().get("sent"));
		assertEquals(0.0, refusal.getParams().get("allowed"));
	}

	@Test
	@DisplayName("A typed discount on another line, as the ticket sends it (an amount or a percentage): 80 at -15 leaves 125: saved; at -30, or"
			+ " at -40 %, less than 120: the gift is refused")
	void typedDiscountUnderTheAmount() throws Exception {
		byAmount();
		assertEquals(125.0, f.sales.processCompleteSale(typed(15.0, null), f.cashier).getTotalAmount(), 1e-9);
		for (ProcessSaleRequestDTO more : Arrays.asList(typed(30.0, null), typed(32.0, 40.0))) {
			assertEquals(MemberSaleCheck.PROMOTION_PRICE_CHANGED, assertThrows(MemberSaleRefusal.class,
					() -> f.sales.processCompleteSale(more, f.cashier)).getCode());
		}
		assertEquals(124.0, f.sales.processCompleteSale(typed(16.0, 20.0), f.cashier).getTotalAmount(), 1e-9);
	}

	/** 60 + 80 with this discount typed + the piece at 20 sent free. */
	private ProcessSaleRequestDTO typed(double amount, Double percentage) {
		ProcessSaleRequestDTO ticket = ticket(cart(0, 1, 2, 1, 4, 1));
		SaleLineDTO line = ticket.getLines().get(1);
		line.setDiscountPercentage(percentage);
		line.setDiscountSource("MANUAL");
		discount(ticket, 1, amount);
		return ticket;
	}

	// ─── A table's bill ────────────────────────────────────────────

	@Test
	@DisplayName("A table's bill with the gift of a linked offer is not paid in parts (the preview says it too): PROMOTION_SALE_SPLIT;"
			+ " paid at once: 205")
	void tableBill() throws Exception {
		SalesHeader table = f.sales.savePendingSale(ticket(cart(0, 1, 1, 1, 2, 1, 3, 1)), f.cashier);
		SalesLine part = f.linesOf(table).get(0);
		int tickets = f.headers.size();
		MemberSaleRefusal preview = assertThrows(MemberSaleRefusal.class,
				() -> f.sales.splitPreview(table.getId(), Arrays.asList(part.getId()), null));
		assertEquals(MemberSaleCheck.PROMOTION_SPLIT, preview.getCode());
		assertEquals("A-B", preview.getParams().get("promotionName"));
		assertEquals(MemberSaleCheck.PROMOTION_SPLIT, assertThrows(MemberSaleRefusal.class,
				() -> f.sales.splitAndPay(table.getId(), f.split(table, part), f.cashier)).getCode());
		assertEquals(tickets, f.headers.size());
		assertEquals(TransactionStatus.PENDING, table.getStatus());
		assertEquals(205.0, f.sales.completePendingSale(table.getId(), ticket(cart(0, 1, 1, 1, 2, 1, 3, 1)), f.cashier).getTotalAmount(),
				1e-9);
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
	 * A line as the till sends it from the engine's answer: its paid pieces, the free ones and their promotion apart; the
	 * discount (one amount for the line), the total after it, the source and the promotion when the answer takes something off.
	 */
	private static SaleLineDTO sent(Item item, int quantity, PriceCalculateResponseDTO answer) {
		int free = answer.getFreeQuantity() == null ? 0 : answer.getFreeQuantity();
		SaleLineDTO line = SaleFixture.line(item, String.valueOf(quantity - free));
		if (free > 0) {
			line.setFreeQuantity(free);
			line.setFreePromotionId(answer.getFreePromotionId());
			line.setPromotionId(answer.getPromotionId());
		}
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
		int before = passes.size();
		SalesHeader held = f.sales.savePendingSale(f.request(SaleFixture.line(items[4], "1")), f.cashier);
		assertEquals(before, passes.size());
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
		assertEquals(total, f.linesOf(saved).stream().mapToDouble(line -> Quantities.roundAmount(line.getLineTotalIncludingVat())).sum(),
				1e-9);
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
}
