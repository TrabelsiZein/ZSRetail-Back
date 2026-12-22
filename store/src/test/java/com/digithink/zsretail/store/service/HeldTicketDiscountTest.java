package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.support.InMemoryStock;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO.SaleLineDTO;

/**
 * 3.11.0 (docs/modules/promotion.md, "The discount of a held ticket"): a ticket held, updated, then paid stores on each line
 * the discount the till applied, never the ERP's percentage in its place, nor beside a line sent at full price.
 * An article at 100, VAT included (19 %).
 */
class HeldTicketDiscountTest {

	private static final double HT = 100 / 1.19;

	private SaleFixture f;
	private Item a;
	private Promotion promotion;
	/** The ERP's discount on every article; null: none. */
	private Double erp;

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		a = f.item("A", 100.0);
		promotion = f.promotion(70, "P");
		promotion.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		InMemoryStock.set(f.sales, SalesHeaderService.class, "pricingService", new PricingService() {
			@Override
			public PricingResult calculateItemPrice(Item i, Customer c, BigDecimal quantity, String responsibilityCenter) {
				return new PricingResult(i.getUnitPrice() / 1.19, false, erp, "ITEM");
			}
		});
	}

	@Test
	@DisplayName("ERP 10 %, promotion 30 %, held, updated, paid: 30 %, 30, PROMOTION each time; the total 70, before VAT too")
	void promotionOverErp() throws Exception {
		erp = 10.0;
		everyStep("1", 30.0, 30.0, 100, null);
	}

	@Test
	@DisplayName("ERP 30 %, promotion 10 % (the till's choice): 10 % and 10, the total 90")
	void smallerPromotion() throws Exception {
		erp = 30.0;
		everyStep("1", 10.0, 10.0, 100, null);
	}

	@Test
	@DisplayName("A fixed amount over the ERP's percentage: the amount, no percentage; three pieces: once for the line")
	void fixedAmount() throws Exception {
		erp = 10.0;
		promotion.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
		promotion.setDiscountAmount(25.0);
		everyStep("3", null, 25.0, 300, null);
	}

	@Test
	@DisplayName("With an extra: the one discount of 60 and its two parts, 50 and 10, with an ERP percentage too")
	void withAnExtra() throws Exception {
		erp = 10.0;
		promotion.setDiscountPercentage(50.0);
		SalesLine paid = everyStep("1", 60.0, 60.0, 100, 20.0);
		assertEquals(20.0, paid.getPromotionExtraPercentage());
		assertEquals(10.0, paid.getPromotionExtraAmount());
	}

	@Test
	@DisplayName("No ERP discount: the line as before")
	void noErpDiscount() throws Exception {
		SalesLine line = held(sent("1", 30.0, 30.0, 100, null));
		assertEquals(30.0, line.getDiscountPercentage());
		assertEquals(30.0, line.getDiscountAmount());
		assertEquals("PROMOTION", line.getDiscountSource());
		assertEquals(70.0, line.getLineTotalIncludingVat(), 1e-9);
		line = held(SaleFixture.line(a, "1"));
		assertNull(line.getDiscountPercentage());
		assertNull(line.getDiscountAmount());
		assertEquals(HT, line.getLineTotal(), 1e-9);
	}

	@Test
	@DisplayName("A line sent at full price (no discount, or 0): full price, never the ERP's percentage beside it; sent without"
			+ " its totals: worked out here, the ERP's percentage in them")
	void noOwnDiscount() throws Exception {
		erp = 10.0;
		SaleLineDTO zero = SaleFixture.line(a, "1");
		zero.setDiscountPercentage(0.0);
		zero.setDiscountAmount(0.0);
		for (SaleLineDTO sent : new SaleLineDTO[] { SaleFixture.line(a, "1"), zero }) {
			SalesLine line = held(sent);
			assertEquals(sent.getDiscountPercentage(), line.getDiscountPercentage());
			assertEquals(sent.getDiscountAmount(), line.getDiscountAmount());
			assertEquals(HT, line.getLineTotal(), 1e-9);
			assertEquals(100.0, line.getLineTotalIncludingVat(), 1e-9);
			assertNull(line.getDiscountSource());
		}
		SaleLineDTO noTotals = SaleFixture.line(a, "1");
		noTotals.setLineTotal(null);
		noTotals.setVatAmount(null);
		noTotals.setLineTotalIncludingVat(null);
		SalesLine worked = held(noTotals);
		assertEquals(10.0, worked.getDiscountPercentage());
		assertEquals(HT * 0.9, worked.getLineTotal(), 1e-9);
		assertEquals(90.0, worked.getLineTotalIncludingVat(), 1e-9);
		SalesLine decimal = held(SaleFixture.line(a, "0.500")); // worked out by the server, the ERP's percentage in it
		assertEquals(10.0, decimal.getDiscountPercentage());
		assertEquals(45.0, decimal.getLineTotalIncludingVat(), 1e-9);
	}

	@Test
	@DisplayName("The ERP's own discount applied by the till, a manual one: theirs, as a direct sale stores them")
	void otherSources() throws Exception {
		erp = 10.0;
		SaleLineDTO sent = sent("1", 10.0, 10.0, 100, null);
		sent.setDiscountSource("SALES_DISCOUNT");
		sent.setPromotionId(null);
		SalesLine line = held(sent);
		assertEquals("SALES_DISCOUNT", line.getDiscountSource());
		assertEquals(10.0, line.getDiscountPercentage());
		assertEquals(10.0, line.getDiscountAmount());
		assertEquals(HT * 0.9, line.getLineTotal(), 1e-9);

		sent = sent("1", null, 15.0, 100, null);
		sent.setDiscountSource("MANUAL");
		sent.setPromotionId(null);
		line = held(sent);
		assertEquals("MANUAL", line.getDiscountSource());
		assertNull(line.getDiscountPercentage());
		assertEquals(15.0, line.getDiscountAmount());
	}

	@Test
	@DisplayName("A decimal quantity: the till's fixed amount, no longer the ERP's percentage: the total of a direct sale")
	void decimalQuantity() throws Exception {
		erp = 10.0;
		SalesLine line = held(sent("0.500", null, 20.0, 50, null));
		assertNull(line.getDiscountPercentage());
		assertEquals(20.0, line.getDiscountAmount(), 1e-9);
		assertEquals(30.0, line.getLineTotalIncludingVat(), 1e-9);
		line = held(sent("0.500", 30.0, 15.0, 50, null));
		assertEquals(30.0, line.getDiscountPercentage());
		assertEquals(35.0, line.getLineTotalIncludingVat(), 1e-9);
	}

	@Test
	@DisplayName("A till that sends no total before VAT: worked out from the discount VAT included")
	void noTotalBeforeVat() throws Exception {
		erp = 10.0;
		SaleLineDTO sent = sent("1", 30.0, 30.0, 100, null);
		sent.setLineTotal(null);
		assertEquals(HT * 0.7, held(sent).getLineTotal(), 1e-9);
	}

	// ─── Helpers ──────────────────────────────────────────────────

	/** Held, updated and paid with the same line: the till's discount each time. Gives the paid line. */
	private SalesLine everyStep(String quantity, Double percentage, double discount, double gross, Double extra)
			throws Exception {
		SaleLineDTO sent = sent(quantity, percentage, discount, gross, extra);
		SalesHeader ticket = f.sales.savePendingSale(f.request(sent), f.cashier);
		check(ticket, percentage, discount, gross, extra);
		f.sales.updatePendingSale(ticket.getId(), f.request(sent), f.cashier);
		check(ticket, percentage, discount, gross, extra);
		SalesHeader paid = f.sales.completePendingSale(ticket.getId(), f.request(sent), f.cashier);
		return check(paid, percentage, discount, gross, extra);
	}

	private SalesLine check(SalesHeader ticket, Double percentage, double discount, double gross, Double extra) {
		assertEquals(1, f.linesOf(ticket).size());
		SalesLine line = f.linesOf(ticket).get(0);
		assertEquals(percentage, line.getDiscountPercentage());
		assertEquals(discount, line.getDiscountAmount(), 1e-9);
		assertEquals("PROMOTION", line.getDiscountSource());
		assertEquals(promotion, line.getPromotion());
		assertEquals(extra, line.getPromotionExtraPercentage());
		assertEquals(gross - discount, line.getLineTotalIncludingVat(), 1e-9);
		assertEquals((gross - discount) / 1.19, line.getLineTotal(), 1e-9);
		assertEquals(line.getLineTotalIncludingVat(), line.getLineTotal() + line.getVatAmount(), 1e-9);
		return line;
	}

	private SalesLine held(SaleLineDTO sent) throws Exception {
		return f.linesOf(f.sales.savePendingSale(f.request(sent), f.cashier)).get(0);
	}

	private SaleLineDTO sent(String quantity, Double percentage, double discount, double gross, Double extra) {
		SaleLineDTO line = SaleFixture.line(a, quantity);
		double net = gross - discount;
		line.setDiscountPercentage(percentage);
		line.setDiscountAmount(discount);
		line.setLineTotalIncludingVat(net);
		line.setLineTotal(net / 1.19);
		line.setVatAmount(net - net / 1.19);
		line.setDiscountSource("PROMOTION");
		line.setPromotionId(promotion.getId());
		line.setPromotionExtraPercentage(extra);
		return line;
	}
}
