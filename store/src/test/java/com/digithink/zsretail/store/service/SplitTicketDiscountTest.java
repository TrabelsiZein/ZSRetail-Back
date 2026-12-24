package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.SaleFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;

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
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.SplitBillRequestDTO;
import com.digithink.zsretail.store.exception.ConventionSaleRefusal;

/**
 * 3.6.0, S1 (decided 2026-11-29): the ticket discount of a part of a table paid apart, the marginal share (the cart pass
 * on the table before the part leaves, minus the cart pass on what stays), through the real split save (SaleFixture)
 * with a cart pass scripted per case. The parts and the rest add up exactly to the table paid at once; the part stores
 * its share as a sale (amount, source PROMOTION, promotion, its percentage when it is exactly the offer's, HT and VAT
 * from what is paid); a reserved ticket offer needs the table's card (the B3 check); a table without a ticket discount
 * is split exactly as before; a total that changed since the window's preview is refused, nothing written.
 */
class SplitTicketDiscountTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

	private SaleFixture f;
	/** The scripted cart pass: (cart total TTC, card number or null) to its answer. */
	private BiFunction<Double, String, CartCalculateResponseDTO> offer;
	private final List<String> cardsAsked = new ArrayList<>();

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		f.promotion(16, "PUB5");
		f.promotion(17, "FIX10");
		f.promotion(73, "MS-TICKET8").setConventionId(1L);
		offer = (total, card) -> none();
		PromotionCalculationService pricing = new PromotionCalculationService() {
			@Override
			public CartCalculateResponseDTO calculateCartPromotion(Double cartTotal,
					List<CartCalculateRequestDTO.CartItemDTO> cartItems, List<String> appliedCodes, Long customerId,
					String conventionCardNumber, Long loyaltyMemberId) {
				cardsAsked.add(conventionCardNumber);
				return offer.apply(cartTotal, conventionCardNumber);
			}
		};
		ConventionResolver resolver = resolver();
		set(f.sales, SalesHeaderService.class, "splitTicketDiscount", new SplitTicketDiscount(pricing, resolver));
		set(f.sales, SalesHeaderService.class, "conventionSaleCheck", new ConventionSaleCheck(resolver,
				proxy(PromotionRepository.class, (m, a) -> "findById".equals(m)
						? Optional.ofNullable(f.promotions.get(a[0])) : UNHANDLED)));
	}

	// ─── The offers ──────────────────────────────────────────────────

	private static CartCalculateResponseDTO none() {
		return new CartCalculateResponseDTO();
	}

	private static CartCalculateResponseDTO percent(double total, double pct, long promotionId, Long conventionId) {
		CartCalculateResponseDTO r = new CartCalculateResponseDTO();
		r.setCartDiscountAmount(total * pct / 100.0); // unrounded, as the engine answers
		r.setDiscountPercentage(pct);
		r.setPromotionId(promotionId);
		r.setPromotionName("Promo " + promotionId);
		r.setConventionId(conventionId);
		return r;
	}

	/** 10 TND off from a total of 50 (FIXED_DISCOUNT with a minimum amount). */
	private static CartCalculateResponseDTO fixedTenFromFifty(double total) {
		if (total < 50.0) {
			return none();
		}
		CartCalculateResponseDTO r = new CartCalculateResponseDTO();
		r.setCartDiscountAmount(10.0);
		r.setPromotionId(17L);
		r.setPromotionName("10 TND dès 50");
		return r;
	}

	// ─── The table, the split ────────────────────────────────────────

	private SalesHeader table(String card, ProcessSaleRequestDTO.SaleLineDTO... lines) throws Exception {
		ProcessSaleRequestDTO request = f.request(lines);
		request.setConventionCardNumber(card);
		return f.sales.savePendingSale(request, f.cashier);
	}

	private SalesLine lineOf(SalesHeader table, Item item) {
		return f.linesOf(table).stream().filter(l -> l.getItem() == item).findFirst().get();
	}

	/** The split request as the window sends it: the preview's total (S1). */
	private SplitBillRequestDTO split(SalesHeader table, SalesLine... paid) {
		SplitBillRequestDTO request = f.split(table, paid);
		List<Long> ids = request.getSelectedLineIds();
		double total = f.sales.splitPreview(table.getId(), ids, null).total;
		request.setTotalAmount(total);
		request.setPaidAmount(total);
		request.getPayments().get(0).setAmount(total);
		return request;
	}

	private static double ttc(List<SalesLine> lines) {
		return SplitTicketDiscount.ttc(lines);
	}

	/** The table's rest when paid on Payment: round(its lines - the cart pass on them), as the till pays it. */
	private double restPaid(SalesHeader table) {
		return atOnce(ttc(f.linesOf(table)));
	}

	/** What the till charges for lines of this TTC under the scripted offer: round(lines - offer). */
	private double atOnce(double linesTtc) {
		CartCalculateResponseDTO o = offer.apply(linesTtc, null);
		return Quantities.roundAmount(linesTtc - (o.getCartDiscountAmount() == null ? 0 : o.getCartDiscountAmount()));
	}

	// ─── The cases ───────────────────────────────────────────────────

	@Test
	@DisplayName("5 % on the table: the part gets 5 % of its lines (marginal = proportional), stored as a sale; part + rest"
			+ " = the table at once")
	void percentage() throws Exception {
		Item a = f.item("A", 11.9), b = f.item("B", 23.8), c = f.item("C", 5.95);
		offer = (total, card) -> percent(total, 5, 16, null);
		SalesHeader table = table(null, line(a, "2"), line(b, "1"), line(c, "4")); // 23.8 x 3 = 71.4
		double atOnce = atOnce(71.4); // 67.830
		SalesHeader part = f.sales.splitAndPay(table.getId(), split(table, lineOf(table, a)), f.cashier);
		assertEquals(1.19, part.getDiscountAmount(), 1e-9);
		assertEquals(22.61, part.getTotalAmount(), 1e-9);
		assertEquals("PROMOTION", part.getDiscountSource());
		assertEquals(16L, part.getPromotion().getId());
		assertEquals(5.0, part.getDiscountPercentage());
		assertEquals(part.getTotalAmount(), Quantities.roundAmount(part.getSubtotal() + part.getTaxAmount()), 1e-9,
				"HT + VAT = what the part pays (I-48)");
		assertEquals(0.0, table.getDiscountAmount(), "the rest keeps no discount: the cart pass gives it when paid");
		assertEquals(atOnce, Quantities.roundAmount(part.getTotalAmount() + restPaid(table)), 1e-9);
	}

	@Test
	@DisplayName("Three parts with awkward amounts (7 %): no millime lost, the parts and the rest = the table at once")
	void threeParts() throws Exception {
		Item x = f.item("X", 3.333), y = f.item("Y", 7.777), z = f.item("Z", 1.111), w = f.item("W", 2.468);
		offer = (total, card) -> percent(total, 7, 16, null);
		SalesHeader table = table(null, line(x, "1"), line(y, "1"), line(z, "1"), line(w, "1"));
		double atOnce = atOnce(ttc(f.linesOf(table)));
		double paid = 0;
		for (Item item : Arrays.asList(x, y, z)) {
			SalesHeader part = f.sales.splitAndPay(table.getId(), split(table, lineOf(table, item)), f.cashier);
			paid += part.getTotalAmount();
		}
		assertEquals(atOnce, Quantities.roundAmount(paid + restPaid(table)), 1e-9);
	}

	@Test
	@DisplayName("A half-millime tie (store B 2026-11-29: 23.800 + 56.525 + 415.310 at 5 %): the parts and the rest ="
			+ " 470.853, the table at once (the discount taken as the till charges it, not rounded alone)")
	void halfMillimeTie() throws Exception {
		Item grey = f.item("G", 23.8), white = f.item("W", 56.525), big = f.item("BIG", 415.31);
		offer = (total, card) -> percent(total, 5, 16, null);
		SalesHeader table = table(null, line(grey, "1"), line(white, "1"), line(big, "1"));
		double atOnce = atOnce(ttc(f.linesOf(table)));
		assertEquals(470.853, atOnce, 1e-9);
		double paid = f.sales.splitAndPay(table.getId(), split(table, lineOf(table, grey)), f.cashier).getTotalAmount();
		SalesHeader second = f.sales.splitAndPay(table.getId(), split(table, lineOf(table, white)), f.cashier);
		assertEquals(53.698, second.getTotalAmount(), 1e-9, "its share takes the rest's half millime");
		paid += second.getTotalAmount();
		assertEquals(394.545, restPaid(table), 1e-9);
		assertEquals(atOnce, Quantities.roundAmount(paid + restPaid(table)), 1e-9);
	}

	@Test
	@DisplayName("No ticket discount: the part is stored exactly as before (no discount, no source, the totals as sent)")
	void noTicketDiscount() throws Exception {
		Item a = f.item("A", 11.9), b = f.item("B", 23.8);
		SalesHeader table = table(null, line(a, "2"), line(b, "1"));
		SplitBillRequestDTO request = f.split(table, lineOf(table, a));
		SalesHeader part = f.sales.splitAndPay(table.getId(), request, f.cashier);
		assertEquals(0.0, part.getDiscountAmount());
		assertNull(part.getDiscountSource());
		assertNull(part.getPromotion());
		assertNull(part.getDiscountPercentage());
		assertEquals(request.getTotalAmount(), part.getTotalAmount());
		assertEquals(request.getSubtotal(), part.getSubtotal());
		assertEquals(request.getTaxAmount(), part.getTaxAmount());
	}

	@Test
	@DisplayName("10 TND off from 50, table 80 (30 + 50): the part of 30 first gets 0 (the rest still gets 10); the part of"
			+ " 50 first gets the 10 the rest loses; 70 paid either way, never 10 given twice")
	void fixedWithMinimum() throws Exception {
		Item small = f.item("S30", 30.0), big = f.item("B50", 50.0);
		offer = (total, card) -> fixedTenFromFifty(total);

		SalesHeader table = table(null, line(small, "1"), line(big, "1"));
		SalesHeader part = f.sales.splitAndPay(table.getId(), split(table, lineOf(table, small)), f.cashier);
		assertEquals(0.0, part.getDiscountAmount());
		assertEquals(30.0, part.getTotalAmount(), 1e-9);
		assertEquals(70.0, Quantities.roundAmount(part.getTotalAmount() + restPaid(table)), 1e-9);

		table = table(null, line(small, "1"), line(big, "1"));
		part = f.sales.splitAndPay(table.getId(), split(table, lineOf(table, big)), f.cashier);
		assertEquals(10.0, part.getDiscountAmount(), 1e-9);
		assertEquals(40.0, part.getTotalAmount(), 1e-9);
		assertNull(part.getDiscountPercentage(), "not the offer's percentage: the return uses the ratio paid");
		assertEquals(17L, part.getPromotion().getId());
		assertEquals(70.0, Quantities.roundAmount(part.getTotalAmount() + restPaid(table)), 1e-9);
	}

	@Test
	@DisplayName("A manual line discount: the line counts at what it costs after it (its TTC), the share follows")
	void manualLineDiscount() throws Exception {
		Item a = f.item("A", 11.9), b = f.item("B", 23.8);
		offer = (total, card) -> percent(total, 5, 16, null);
		ProcessSaleRequestDTO.SaleLineDTO manual = line(a, "2"); // 23.8 TTC, 8 % manual: 21.896
		manual.setDiscountPercentage(8.0);
		manual.setDiscountAmount(1.904);
		manual.setLineTotalIncludingVat(21.896);
		manual.setLineTotal(21.896 / 1.19);
		manual.setVatAmount(21.896 - 21.896 / 1.19);
		manual.setDiscountSource("MANUAL");
		SalesHeader table = table(null, manual, line(b, "1"));
		double atOnce = atOnce(45.696);
		SalesHeader part = f.sales.splitAndPay(table.getId(), split(table, lineOf(table, a)), f.cashier);
		assertEquals(Quantities.roundAmount(Quantities.roundAmount(45.696 * 0.05) - Quantities.roundAmount(23.8 * 0.05)),
				part.getDiscountAmount(), 1e-9);
		assertEquals("MANUAL", f.linesOf(part).get(0).getDiscountSource(), "the line keeps its own discount");
		assertEquals(atOnce, Quantities.roundAmount(part.getTotalAmount() + restPaid(table)), 1e-9);
	}

	@Test
	@DisplayName("A reserved ticket offer (8 % MIN-SANTE): computed with the table's card, stored with the convention and"
			+ " the card; the same offer on a table without a card: CARD_REQUIRED, nothing written")
	void reservedTicketDiscount() throws Exception {
		Item a = f.item("A", 11.9), b = f.item("B", 23.8);
		offer = (total, card) -> "MS-0001".equals(card) ? percent(total, 8, 73, 1L) : none();
		SalesHeader table = table("MS-0001", line(a, "2"), line(b, "1"));
		SalesHeader part = f.sales.splitAndPay(table.getId(), split(table, lineOf(table, a)), f.cashier);
		assertTrue(cardsAsked.contains("MS-0001"), "the cart pass asked with the table's card");
		assertEquals(73L, part.getPromotion().getId());
		assertEquals("PROMOTION", part.getDiscountSource());
		assertEquals(1.904, part.getDiscountAmount(), 1e-9);
		assertEquals(1L, part.getConventionId());
		assertEquals(901L, part.getConventionCardId());

		offer = (total, card) -> percent(total, 8, 73, 1L); // reserved, the table has no card
		SalesHeader noCard = table(null, line(a, "2"), line(b, "1"));
		int headers = f.headers.size();
		SplitBillRequestDTO request = split(noCard, lineOf(noCard, a));
		ConventionSaleRefusal refusal = assertThrows(ConventionSaleRefusal.class,
				() -> f.sales.splitAndPay(noCard.getId(), request, f.cashier));
		assertEquals(ConventionSaleCheck.CARD_REQUIRED, refusal.getCode());
		assertEquals(headers, f.headers.size(), "nothing written");
		assertEquals(2, f.linesOf(noCard).size());
	}

	@Test
	@DisplayName("The total the window showed no longer the one due (the offer changed): refused, nothing written")
	void totalChanged() throws Exception {
		Item a = f.item("A", 11.9), b = f.item("B", 23.8);
		offer = (total, card) -> percent(total, 5, 16, null);
		SalesHeader table = table(null, line(a, "2"), line(b, "1"));
		SplitBillRequestDTO request = split(table, lineOf(table, a));
		offer = (total, card) -> percent(total, 10, 16, null);
		int headers = f.headers.size();
		IllegalStateException refusal = assertThrows(IllegalStateException.class,
				() -> f.sales.splitAndPay(table.getId(), request, f.cashier));
		assertTrue(refusal.getMessage().contains("a changé"), refusal.getMessage());
		assertEquals(headers, f.headers.size());
		assertEquals(TransactionStatus.PENDING, table.getStatus());
		assertEquals(2, f.linesOf(table).size());
	}

	@Test
	@DisplayName("The preview: the part's lines, its share, what it pays, the table's discount; the split saves the same")
	void preview() throws Exception {
		Item a = f.item("A", 11.9), b = f.item("B", 23.8);
		offer = (total, card) -> percent(total, 5, 16, null);
		SalesHeader table = table(null, line(a, "2"), line(b, "1"));
		SplitTicketDiscount.Share share = f.sales.splitPreview(table.getId(),
				Collections.singletonList(lineOf(table, a).getId()), null);
		assertEquals(23.8, share.linesTotal, 1e-9);
		assertEquals(1.19, share.discount, 1e-9);
		assertEquals(22.61, share.total, 1e-9);
		assertEquals(2.38, share.tableDiscount, 1e-9);
		SalesHeader part = f.sales.splitAndPay(table.getId(), split(table, lineOf(table, a)), f.cashier);
		assertEquals(share.total, part.getTotalAmount(), 1e-9);
	}

	// ─── The card (MS-0001 of MIN-SANTE, in force) ───────────────────

	private ConventionResolver resolver() {
		Convention ms = new Convention();
		ms.setId(1L);
		ms.setCode("MIN-SANTE");
		ms.setName("Convention MIN-SANTE");
		ms.setStatus(ConventionStatus.ACTIVE);
		ms.setStartDate(TODAY.minusDays(10));
		ConventionCard card = new ConventionCard();
		card.setId(901L);
		card.setCardNumber("MS-0001");
		card.setStatus(ConventionCardStatus.ACTIVE);
		card.setConvention(ms);
		ConventionCardRepository cards = proxy(ConventionCardRepository.class, (m, a) -> {
			switch (m) {
				case "findWithConventionByCardNumber":
					return "MS-0001".equals(a[0]) ? Optional.of(card) : Optional.empty();
				case "findById":
					return 901L == (Long) a[0] ? Optional.of(card) : Optional.empty();
				default:
					return UNHANDLED;
			}
		});
		ConventionRepository conventions = proxy(ConventionRepository.class, (m, a) ->
				"findById".equals(m) ? (1L == (Long) a[0] ? Optional.of(ms) : Optional.empty()) : UNHANDLED);
		return new ConventionResolver(cards, conventions, () -> true, () -> TODAY);
	}
}
