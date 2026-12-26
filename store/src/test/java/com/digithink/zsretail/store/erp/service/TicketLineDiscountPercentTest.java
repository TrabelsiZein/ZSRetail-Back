package com.digithink.zsretail.store.erp.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.SalesLine;

/**
 * What the ERP receives as a line's discount percentage (TicketExportService.lineDiscountPercent, also a returned line's):
 * the stored percentage, else the one worked out from the line's total. 3.12.0, topic 3: a line of a progressive promotion
 * stores one amount and no percentage, as a fixed amount does: 4 x 100 paid 320 is sent as 20 %.
 */
class TicketLineDiscountPercentTest {

	@Test
	@DisplayName("A progressive line (one amount, no percentage): 4 x 100 paid 320 is 20 %; 100 + 80 + 60 + 50: 10, 30 and 40 %")
	void progressiveLine() {
		assertEquals(20.0, TicketExportService.lineDiscountPercent(line(100, 4, null, 80.0)).doubleValue(), 1e-9);
		assertEquals(10.0, TicketExportService.lineDiscountPercent(line(80, 1, null, 8.0)).doubleValue(), 1e-9);
		assertEquals(30.0, TicketExportService.lineDiscountPercent(line(60, 1, null, 18.0)).doubleValue(), 1e-9);
		assertEquals(40.0, TicketExportService.lineDiscountPercent(line(50, 1, null, 20.0)).doubleValue(), 1e-9);
		// prices with millimes: 3 x 23.681 with 11.445 off: 16.11 % to 5 decimals of the ERP's
		assertEquals(100 * 11.445 / 71.043, TicketExportService.lineDiscountPercent(line(23.681, 3, null, 11.445)).doubleValue(), 1e-9);
	}

	@Test
	@DisplayName("As before: the stored percentage first; no discount: none")
	void asBefore() {
		assertEquals(15.0, TicketExportService.lineDiscountPercent(line(100, 2, 15.0, 30.0)).doubleValue(), 1e-9);
		assertNull(TicketExportService.lineDiscountPercent(line(100, 1, null, null)));
		assertNull(TicketExportService.lineDiscountPercent(null));
	}

	/** A saved line: the unit price and the total before VAT (19 %), the discount VAT included. */
	private static SalesLine line(double unitTtc, int quantity, Double percentage, Double discountTtc) {
		SalesLine line = new SalesLine();
		line.setUnitPrice(unitTtc / 1.19);
		line.setQuantity(BigDecimal.valueOf(quantity));
		line.setDiscountPercentage(percentage);
		line.setDiscountAmount(discountTtc);
		line.setLineTotal((unitTtc * quantity - (discountTtc == null ? 0 : discountTtc)) / 1.19);
		return line;
	}
}
