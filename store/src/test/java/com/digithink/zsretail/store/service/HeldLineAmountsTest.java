package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.support.InMemoryStock;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO.SaleLineDTO;

/**
 * 3.11.0 (docs/modules/promotion.md, "The discount of a held ticket"): a line held, held again, then paid has the amounts
 * of the same line sold directly at every step: its total before VAT, its VAT, its total VAT included and its discount. The
 * total before VAT of a held line had the discount, VAT included, taken off it (17.62 instead of 18 for 2 x 11.90 at 10 %
 * off), and counted the free pieces; a line with free pieces took the ERP's percentage when the article had one.
 */
class HeldLineAmountsTest {

	private SaleFixture f;

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		f.promotion(70, "P");
	}

	@Test
	@DisplayName("A percentage: 2 x 11.90 at 10 % off is 18.00 before VAT, 3.42 of VAT, 21.42")
	void percentage() throws Exception {
		check(likeADirectSale(sent(item("A", 11.9, 19), "2", 0, 10.0, null)), 18.0, 3.42, 21.42);
	}

	@Test
	@DisplayName("A percentage sent without its amount: the same totals")
	void percentageAlone() throws Exception {
		SaleLineDTO line = sent(item("A", 11.9, 19), "2", 0, 10.0, null);
		line.setDiscountAmount(null);
		check(likeADirectSale(line), 18.0, 3.42, 21.42);
	}

	@Test
	@DisplayName("A fixed amount, once for the line: 3 x 119 less 23.80 is 280 before VAT, 333.20")
	void fixedAmount() throws Exception {
		SalesLine paid = likeADirectSale(sent(item("A", 119.0, 19), "3", 0, null, 23.8));
		check(paid, 280.0, 53.2, 333.2);
		assertNull(paid.getDiscountPercentage());
		assertEquals(23.8, paid.getDiscountAmount(), 1e-9);
	}

	@Test
	@DisplayName("A discount larger than the line: 0 before VAT, never below")
	void wholeLine() throws Exception {
		check(held(sent(item("A", 11.9, 19), "1", 0, 100.0, null), 1), 0.0, 0.0, 0.0);
		check(held(sent(item("B", 11.9, 19), "1", 0, null, 50.0), 1), 0.0, 0.0, 0.0);
	}

	@Test
	@DisplayName("Free pieces, 3 bought and 1 free: 30 before VAT while the held quantity is 4; paid, the free line apart")
	void freePieces() throws Exception {
		check(likeADirectSale(sent(item("A", 11.9, 19), "3", 1, null, null)), 30.0, 5.7, 35.7);
	}

	@Test
	@DisplayName("A line whose pieces are all free: 0 before VAT at the hold too")
	void onlyFreePieces() throws Exception {
		SalesLine held = held(sent(item("A", 11.9, 19), "0", 1, null, null), 1);
		check(held, 0.0, 0.0, 0.0);
	}

	@Test
	@DisplayName("A decimal quantity, worked out by the server: 0.500 at 11.90, 10 % off, then 1 off")
	void decimalQuantity() throws Exception {
		check(likeADirectSale(sent(item("A", 11.9, 19), "0.5", 0, 10.0, null)), 4.5, 0.855, 5.355);
		check(likeADirectSale(sent(item("B", 11.9, 19), "0.5", 0, null, 1.19)), 4.0, 0.76, 4.76);
	}

	@Test
	@DisplayName("VAT 0 %: before VAT and VAT included are the same, with a percentage, an amount and free pieces")
	void noVat() throws Exception {
		check(likeADirectSale(sent(item("A", 10.0, 0), "2", 0, 10.0, null)), 18.0, 0.0, 18.0);
		check(likeADirectSale(sent(item("B", 10.0, 0), "2", 0, null, 3.0)), 17.0, 0.0, 17.0);
		check(likeADirectSale(sent(item("C", 10.0, 0), "3", 1, null, null)), 30.0, 0.0, 30.0);
	}

	@Test
	@DisplayName("A line without a discount: as before")
	void noDiscount() throws Exception {
		check(likeADirectSale(sent(item("A", 11.9, 19), "2", 0, null, null)), 20.0, 3.8, 23.8);
	}

	@Test
	@DisplayName("A table paid in parts: the part and what is left on the table have the right totals before VAT")
	void split() throws Exception {
		SaleLineDTO percentage = sent(item("A", 11.9, 19), "2", 0, 10.0, null);
		SaleLineDTO amount = sent(item("B", 119.0, 19), "3", 0, null, 23.8);
		SaleLineDTO left = sent(item("C", 11.9, 19), "3", 0, 10.0, null);
		SalesHeader table = f.sales.savePendingSale(f.request(percentage, amount, left), f.cashier);
		List<SalesLine> lines = f.linesOf(table);
		SalesHeader part = f.sales.splitAndPay(table.getId(), f.split(table, lines.get(0), lines.get(1)), f.cashier);
		check(f.linesOf(part).get(0), 18.0, 3.42, 21.42);
		check(f.linesOf(part).get(1), 280.0, 53.2, 333.2);
		assertEquals(27.0, table.getSubtotal(), 1e-9); // added up from the lines left (it was 26.43)
		assertEquals(5.13, table.getTaxAmount(), 1e-9);
		assertEquals(32.13, table.getTotalAmount(), 1e-9);
	}

	@Test
	@DisplayName("An ERP discount of 10 % and 3 bought, 1 free: 30 before VAT, no percentage, the promotion's, as sold directly")
	void freePiecesOverErp() throws Exception {
		erpDiscount(10.0);
		SalesLine paid = likeADirectSale(sent(item("A", 11.9, 19), "3", 1, null, null));
		check(paid, 30.0, 5.7, 35.7);
		noErpDiscount(paid);
		paid = likeADirectSale(sent(item("B", 10.0, 0), "3", 1, null, null)); // VAT 0 %
		check(paid, 30.0, 0.0, 30.0);
		noErpDiscount(paid);
	}

	@Test
	@DisplayName("An ERP discount and a line whose pieces are all free (bought with another article): 0, no percentage")
	void onlyFreePiecesOverErp() throws Exception {
		erpDiscount(10.0);
		SalesLine held = held(sent(item("A", 11.9, 19), "0", 1, null, null), 1);
		check(held, 0.0, 0.0, 0.0);
		noErpDiscount(held);
	}

	@Test
	@DisplayName("The ERP's discount applied by the till on the paid pieces, the free one from another article: kept, 27")
	void erpDiscountBesideFreePieces() throws Exception {
		erpDiscount(10.0);
		SaleLineDTO line = sent(item("A", 11.9, 19), "3", 1, 10.0, null);
		line.setDiscountSource("SALES_DISCOUNT");
		SalesLine paid = likeADirectSale(line);
		check(paid, 27.0, 5.13, 32.13);
		assertEquals(10.0, paid.getDiscountPercentage());
		assertEquals("SALES_DISCOUNT", paid.getDiscountSource());
	}

	@Test
	@DisplayName("ERP 10 %, a line of \"buy N, get M\" that got no free piece (another line has it): full price, as sold directly")
	void groupLineWithoutFreePiece() throws Exception {
		erpDiscount(10.0);
		SalesLine paid = likeADirectSale(groupLine(item("A", 11.9, 19)));
		check(paid, 30.0, 5.7, 35.7);
		assertNull(paid.getDiscountPercentage());
		assertNull(paid.getDiscountAmount());
		assertNull(paid.getDiscountSource());
		check(likeADirectSale(groupLine(item("B", 10.0, 0))), 30.0, 0.0, 30.0); // VAT 0 %
	}

	@Test
	@DisplayName("The same on a table paid in parts: the part and what is left at full price")
	void splitGroupLineWithoutFreePiece() throws Exception {
		erpDiscount(10.0);
		SaleLineDTO first = groupLine(item("A", 11.9, 19));
		SaleLineDTO left = groupLine(item("B", 11.9, 19));
		SalesHeader table = f.sales.savePendingSale(f.request(first, left), f.cashier);
		SalesHeader part = f.sales.splitAndPay(table.getId(), f.split(table, f.linesOf(table).get(0)), f.cashier);
		check(f.linesOf(part).get(0), 30.0, 5.7, 35.7);
		assertNull(f.linesOf(part).get(0).getDiscountPercentage());
		assertEquals(35.7, part.getPaidAmount(), 1e-9);
		assertEquals(30.0, table.getSubtotal(), 1e-9);
	}

	@Test
	@DisplayName("A line that has the ERP discount keeps it, held, held again and paid: 10 %, 27, SALES_DISCOUNT")
	void erpDiscountKept() throws Exception {
		erpDiscount(10.0);
		SaleLineDTO line = sent(item("A", 11.9, 19), "3", 0, 10.0, null);
		line.setDiscountSource("SALES_DISCOUNT");
		line.setPromotionId(null);
		SalesLine paid = likeADirectSale(line);
		check(paid, 27.0, 5.13, 32.13);
		assertEquals(10.0, paid.getDiscountPercentage());
		assertEquals(3.57, paid.getDiscountAmount(), 1e-9);
		assertEquals("SALES_DISCOUNT", paid.getDiscountSource());
	}

	@Test
	@DisplayName("A table paid in parts, an ERP discount and free pieces: the part and what is left as sold directly")
	void splitFreePiecesOverErp() throws Exception {
		erpDiscount(10.0);
		// a table's lines hold all their pieces, 3 paid and 1 free
		SaleLineDTO first = withQuantity(sent(item("A", 11.9, 19), "3", 1, null, null), BigDecimal.valueOf(4));
		SaleLineDTO left = withQuantity(sent(item("B", 11.9, 19), "3", 1, null, null), BigDecimal.valueOf(4));
		SalesHeader table = f.sales.savePendingSale(f.request(first, left), f.cashier);
		f.sales.updatePendingSale(table.getId(), f.request(first, left), f.cashier);
		SalesHeader part = f.sales.splitAndPay(table.getId(), f.split(table, f.linesOf(table).get(0)), f.cashier);
		SalesLine paid = f.linesOf(part).get(0);
		check(paid, 30.0, 5.7, 35.7);
		noErpDiscount(paid);
		assertEquals(35.7, part.getTotalAmount(), 1e-9);
		assertEquals(35.7, part.getPaidAmount(), 1e-9);
		assertEquals(30.0, table.getSubtotal(), 1e-9); // added up from the line left
		assertEquals(5.7, table.getTaxAmount(), 1e-9);
		assertEquals(35.7, table.getTotalAmount(), 1e-9);
	}

	// ─── Helpers ──────────────────────────────────────────────────

	/** Every article has this discount in the ERP, its price unchanged. */
	private void erpDiscount(double percentage) {
		InMemoryStock.set(f.sales, SalesHeaderService.class, "pricingService", new PricingService() {
			@Override
			public PricingResult calculateItemPrice(Item i, Customer c, BigDecimal quantity, String responsibilityCenter) {
				return new PricingResult(i.getUnitPrice(), true, percentage, "ITEM");
			}
		});
	}

	/** 3 pieces at full price, as the till sends them: the promotion's id, no free piece, no discount and no source. */
	private SaleLineDTO groupLine(Item item) {
		SaleLineDTO line = sent(item, "3", 0, null, null);
		line.setPromotionId(70L);
		return line;
	}

	private static void noErpDiscount(SalesLine line) {
		assertNull(line.getDiscountPercentage());
		assertNull(line.getDiscountAmount());
		assertEquals("PROMOTION", line.getDiscountSource());
		assertEquals(70L, line.getPromotion().getId());
	}

	/** Sold directly, then held, held again and paid: the same amounts each time. Gives the paid line. */
	private SalesLine likeADirectSale(SaleLineDTO sent) throws Exception {
		int free = sent.getFreeQuantity() != null ? sent.getFreeQuantity() : 0;
		SalesHeader sale = f.sales.processCompleteSale(f.request(sent), f.cashier);
		SalesLine direct = f.linesOf(sale).get(0);

		// at a hold the till sends all the pieces, the free ones too, and the amounts of the paid ones
		SaleLineDTO onHold = withQuantity(sent, sent.getQuantity().add(BigDecimal.valueOf(free)));
		SalesHeader ticket = f.sales.savePendingSale(f.request(onHold), f.cashier);
		same(direct, f.linesOf(ticket).get(0));
		f.sales.updatePendingSale(ticket.getId(), f.request(onHold), f.cashier);
		assertEquals(1, f.linesOf(ticket).size());
		same(direct, f.linesOf(ticket).get(0));

		SalesHeader paid = f.sales.completePendingSale(ticket.getId(), f.request(withQuantity(sent, sent.getQuantity())),
				f.cashier);
		List<SalesLine> lines = f.linesOf(paid);
		assertEquals(f.linesOf(sale).size(), lines.size());
		for (int i = 0; i < lines.size(); i++) { // the free line too
			same(f.linesOf(sale).get(i), lines.get(i));
			assertEquals(0, f.linesOf(sale).get(i).getQuantity().compareTo(lines.get(i).getQuantity()));
		}
		assertEquals(sale.getTotalAmount(), paid.getTotalAmount());
		assertEquals(sale.getPaidAmount(), paid.getPaidAmount());
		assertEquals(sale.getSubtotal(), paid.getSubtotal());
		assertEquals(sale.getTaxAmount(), paid.getTaxAmount());
		return lines.get(0);
	}

	private static void same(SalesLine direct, SalesLine held) {
		assertEquals(direct.getLineTotal(), held.getLineTotal(), 1e-9, "total before VAT");
		assertEquals(direct.getVatAmount(), held.getVatAmount(), "VAT");
		assertEquals(direct.getLineTotalIncludingVat(), held.getLineTotalIncludingVat(), "total VAT included");
		assertEquals(direct.getDiscountPercentage(), held.getDiscountPercentage(), "percentage");
		assertEquals(direct.getDiscountAmount(), held.getDiscountAmount(), "discount amount");
		assertEquals(direct.getDiscountSource(), held.getDiscountSource(), "source");
		assertEquals(direct.getPromotion(), held.getPromotion(), "promotion");
		assertEquals(direct.getUnitPrice(), held.getUnitPrice(), 1e-9, "unit price");
	}

	private static void check(SalesLine line, double beforeVat, double vat, double included) {
		assertEquals(beforeVat, line.getLineTotal(), 1e-9);
		assertEquals(vat, line.getVatAmount(), 1e-9);
		assertEquals(included, line.getLineTotalIncludingVat(), 1e-9);
	}

	private SalesLine held(SaleLineDTO sent, int quantity) throws Exception {
		return f.linesOf(f.sales.savePendingSale(f.request(withQuantity(sent, BigDecimal.valueOf(quantity))), f.cashier)).get(0);
	}

	private Item item(String code, double priceTtc, int vat) {
		Item item = f.item(code, priceTtc);
		item.setDefaultVAT(vat);
		return item;
	}

	/** A line as the till sends it (Payment.vue): {@code paid} pieces, its totals after the discount, VAT included first. */
	private SaleLineDTO sent(Item item, String paid, int free, Double percentage, Double amount) {
		double vat = 1.0 + item.getDefaultVAT() / 100.0;
		double gross = item.getUnitPrice() * new BigDecimal(paid).doubleValue();
		double discount = percentage != null ? gross * (percentage / 100) : amount != null ? Math.min(amount, gross) : 0;
		double net = gross - discount;
		SaleLineDTO line = new SaleLineDTO();
		line.setItemId(item.getId());
		line.setQuantity(new BigDecimal(paid));
		line.setUnitPrice(item.getUnitPrice() / vat);
		line.setUnitPriceIncludingVat(item.getUnitPrice());
		line.setVatPercent(item.getDefaultVAT());
		line.setDiscountPercentage(percentage);
		line.setDiscountAmount(discount > 0 ? discount : null);
		line.setLineTotalIncludingVat(net);
		line.setLineTotal(net / vat);
		line.setVatAmount(net - net / vat);
		if (free > 0) {
			line.setFreeQuantity(free);
		}
		if (free > 0 || discount > 0) {
			line.setDiscountSource("PROMOTION");
			line.setPromotionId(70L);
		}
		return line;
	}

	private static SaleLineDTO withQuantity(SaleLineDTO line, BigDecimal quantity) {
		SaleLineDTO copy = new SaleLineDTO();
		org.springframework.beans.BeanUtils.copyProperties(line, copy);
		copy.setQuantity(quantity);
		return copy;
	}
}
