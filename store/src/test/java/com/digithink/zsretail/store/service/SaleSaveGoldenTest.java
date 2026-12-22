package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.SaleFixture.line;
import static com.digithink.zsretail.store.service.SaleFixture.promoted;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.StockMovement;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * 3.6.0, conventions step 2, part B3: a sale without a convention card is saved EXACTLY as before. What the sale save
 * computes and stores (each header's amounts, discount, source, promotion and status; each line's quantity, prices,
 * discount, totals, VAT, source and promotion; the stock movements) for the sale, the held ticket saved, updated and
 * paid, and the split payment, with whole and decimal lines, a percentage, a fixed amount, a fixed amount larger than
 * the line, a promotion, free pieces and a ticket discount, was recorded with the code of before B3
 * (sale-save-golden.json, written with -Dgolden.write=true and committed alone) and is compared as JSON. The sales
 * number and the dates are left out (they change with the clock).
 * <p>
 * 3.11.0 (Zein's decision of 2026-12-22): four recorded values corrected, those of one fault only, the total before VAT of
 * a held line with a discount (HeldLineAmountsTest): article A in "held" and "split-part" 17.62 to 18, in "updated" and
 * "held-paid" 26.43 to 27. Every other value is the one recorded before B3.
 */
class SaleSaveGoldenTest {

	static final Path GOLDEN = Paths.get("src/test/resources/sale-save-golden.json");

	static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
			.enable(SerializationFeature.INDENT_OUTPUT);

	/** Every scenario, run on a fresh fixture, by name. */
	static Map<String, Object> answers(java.util.function.Supplier<SaleFixture> fixtures) throws Exception {
		Map<String, Object> out = new LinkedHashMap<>();

		SaleFixture f = fixtures.get();
		Item a = f.item("A", 11.9);
		Item b = f.item("B", 23.8);
		Item bulk = f.item("BULK", 50.0);
		f.promotion(70, "P70");
		f.promotion(71, "P71");
		ProcessSaleRequestDTO.SaleLineDTO manual = line(b, "1");
		manual.setDiscountSource("MANUAL");
		manual.setDiscountAmount(2.0);
		manual.setLineTotalIncludingVat(manual.getLineTotalIncludingVat() - 2.0);
		ProcessSaleRequestDTO.SaleLineDTO decimalPercent = line(bulk, "0.2");
		decimalPercent.setDiscountPercentage(10.0);
		decimalPercent.setDiscountAmount(123.0);
		ProcessSaleRequestDTO.SaleLineDTO decimalCapped = line(bulk, "0.05");
		decimalCapped.setDiscountAmount(15.0);
		ProcessSaleRequestDTO.SaleLineDTO free = line(a, "3");
		free.setFreeQuantity(1);
		free.setDiscountSource("PROMOTION");
		free.setPromotionId(71L);
		ProcessSaleRequestDTO sale = f.request(promoted(a, "2", 70, 10), manual, decimalPercent, decimalCapped, free,
				line(bulk, "0.333"));
		sale.setDiscountPercentage(5.0);
		sale.setDiscountAmount(3.0);
		sale.setDiscountSource("PROMOTION");
		sale.setPromotionId(71L);
		out.put("sale", ticket(f, f.sales.processCompleteSale(sale, f.cashier)));

		f = fixtures.get();
		a = f.item("A", 11.9);
		bulk = f.item("BULK", 50.0);
		f.promotion(70, "P70");
		SalesHeader held = f.sales.savePendingSale(f.request(promoted(a, "2", 70, 10), line(bulk, "0.2")), f.cashier);
		out.put("held", ticket(f, held));
		ProcessSaleRequestDTO.SaleLineDTO fixedBulk = line(bulk, "0.3");
		fixedBulk.setDiscountAmount(1.5);
		SalesHeader updated = f.sales.updatePendingSale(held.getId(), f.request(promoted(a, "3", 70, 10), fixedBulk),
				f.cashier);
		out.put("updated", ticket(f, updated));
		SalesHeader paid = f.sales.completePendingSale(held.getId(), f.request(promoted(a, "3", 70, 10), fixedBulk),
				f.cashier);
		out.put("held-paid", ticket(f, paid));

		f = fixtures.get();
		a = f.item("A", 11.9);
		b = f.item("B", 23.8);
		Item c = f.item("C", 5.95);
		f.promotion(70, "P70");
		SalesHeader table = f.sales.savePendingSale(f.request(promoted(a, "2", 70, 10), line(b, "1"), line(c, "4")),
				f.cashier);
		List<SalesLine> tableLines = f.linesOf(table);
		SalesHeader part = f.sales.splitAndPay(table.getId(), f.split(table, tableLines.get(0), tableLines.get(2)), f.cashier);
		out.put("split-part", ticket(f, part));
		out.put("split-rest", ticket(f, table));
		return out;
	}

	/** A ticket as stored: its header, its lines, the stock movements of the fixture so far. */
	static Map<String, Object> ticket(SaleFixture f, SalesHeader h) {
		Map<String, Object> header = new LinkedHashMap<>();
		header.put("status", h.getStatus());
		header.put("subtotal", h.getSubtotal());
		header.put("taxAmount", h.getTaxAmount());
		header.put("discountAmount", h.getDiscountAmount());
		header.put("discountPercentage", h.getDiscountPercentage());
		header.put("discountSource", h.getDiscountSource());
		header.put("promotionId", h.getPromotion() != null ? h.getPromotion().getId() : null);
		header.put("totalAmount", h.getTotalAmount());
		header.put("paidAmount", h.getPaidAmount());
		header.put("changeAmount", h.getChangeAmount());
		header.put("customerId", h.getCustomer() != null ? h.getCustomer().getId() : null);
		// 2026-11-29: a split ticket's note names the ticket's number, which holds the date: masked as the number is
		header.put("notes", h.getNotes() == null ? null
				: h.getNotes().replaceAll("^Split from [A-Z0-9-]+$", "Split from <sales number>"));
		header.put("tableNumber", h.getTableNumber());
		List<Map<String, Object>> lines = new ArrayList<>();
		for (SalesLine l : f.linesOf(h)) {
			Map<String, Object> line = new LinkedHashMap<>();
			line.put("item", l.getItem() != null ? l.getItem().getItemCode() : null);
			line.put("quantity", l.getQuantity() != null ? Quantities.plain(l.getQuantity()) : null);
			line.put("unitPrice", l.getUnitPrice());
			line.put("lineTotal", l.getLineTotal());
			line.put("discountPercentage", l.getDiscountPercentage());
			line.put("discountAmount", l.getDiscountAmount());
			line.put("vatPercent", l.getVatPercent());
			line.put("vatAmount", l.getVatAmount());
			line.put("unitPriceIncludingVat", l.getUnitPriceIncludingVat());
			line.put("lineTotalIncludingVat", l.getLineTotalIncludingVat());
			line.put("discountSource", l.getDiscountSource());
			line.put("promotionId", l.getPromotion() != null ? l.getPromotion().getId() : null);
			lines.add(line);
		}
		List<String> movements = new ArrayList<>();
		for (StockMovement m : f.stock.movements) {
			movements.add(m.getMovementType() + " " + (m.getItem() != null ? m.getItem().getItemCode() : null) + " "
					+ Quantities.plain(m.getQuantity()));
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("header", header);
		out.put("lines", lines);
		out.put("movements", movements);
		return out;
	}

	static String json(Map<String, Object> answers) throws Exception {
		return JSON.writeValueAsString(answers).replace("\r\n", "\n");
	}

	@Test
	@DisplayName("A sale without a card: every ticket of the scenarios stored as recorded (sale, held, updated, paid, split)")
	void sameTickets() throws Exception {
		String now = json(answers(SaleFixture::new));
		if (Boolean.getBoolean("golden.write")) {
			Files.write(GOLDEN, now.getBytes(StandardCharsets.UTF_8));
		}
		assertTrue(Files.exists(GOLDEN), "the recorded tickets: " + GOLDEN.toAbsolutePath());
		String recorded = new String(Files.readAllBytes(GOLDEN), StandardCharsets.UTF_8).replace("\r\n", "\n");
		assertEquals(recorded, now);
	}
}
