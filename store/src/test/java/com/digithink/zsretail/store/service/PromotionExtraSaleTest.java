package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.utils.PromotionExtra;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO.SaleLineDTO;
import com.fasterxml.jackson.databind.ObjectMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * 3.11.0 (ZEN, docs/modules/promotion.md, "Remise supplémentaire", B3): what a sale line keeps of its promotion's extra
 * percentage, by the real save (SaleFixture): the sale, the ticket held, updated and paid, the split payment; the paid
 * pieces only; nothing kept, a WARN and the same sale when the parts do not add up. Prices VAT included (19 %). The
 * exchange and the return: ExchangeServiceTest.
 */
class PromotionExtraSaleTest {

	private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

	private SaleFixture f;
	private Item a;
	private Promotion percent;
	private Promotion fixed;
	private final Logger logger = (Logger) LoggerFactory.getLogger(SalesHeaderService.class);
	private final ListAppender<ILoggingEvent> log = new ListAppender<>();

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		a = f.item("A", 100.0);
		percent = f.promotion(70, "P50");
		percent.setBenefitType(PromotionBenefitType.PERCENTAGE_DISCOUNT);
		percent.setDiscountPercentage(50.0);
		fixed = f.promotion(71, "F30");
		fixed.setBenefitType(PromotionBenefitType.FIXED_DISCOUNT);
		fixed.setDiscountAmount(30.0);
		log.start();
		logger.addAppender(log);
	}

	@AfterEach
	void tearDown() {
		logger.detachAppender(log);
	}

	@Test
	@DisplayName("A sale: 100 at 50 % then 20 %: 20 % and 10 kept beside the one discount of 60; the line pays 40")
	void sale() throws Exception {
		SalesLine line = sold(sent(a, "1", percent, 60.0, 60.0, 20.0)).get(0);
		kept(line, 20.0, 10.0);
		assertEquals(60.0, line.getDiscountPercentage());
		assertEquals(60.0, line.getDiscountAmount(), 1e-9);
		assertEquals(40.0, line.getLineTotalIncludingVat(), 1e-9, "never applied again");
		kept(sold(sent(a, "2", fixed, null, 64.0, 20.0)).get(0), 20.0, 34.0); // 200 -> 170 -> 136
		assertTrue(warnings().isEmpty(), warnings().toString());
	}

	@Test
	@DisplayName("33 % then 15 % on prices with millimes: the extra's part to the millime, the promotion's the rest")
	void millimes() throws Exception {
		percent.setDiscountPercentage(33.0);
		for (double price : new double[] { 23.681, 19.899, 7.777, 129.412 }) {
			Item item = f.item("M" + price, price);
			double gross = 3 * price;
			kept(sold(sent(item, "3", percent, 43.05, gross * 0.4305, 15.0)).get(0), 15.0,
					Quantities.roundAmount(gross * 0.67 * 0.15));
		}
		assertTrue(warnings().isEmpty(), warnings().toString());
	}

	@Test
	@DisplayName("A decimal quantity: against the discount the server works out, not the till's")
	void decimalQuantity() throws Exception {
		Item bulk = f.item("BULK", 23.681); // 0.250: 5.920
		SalesLine line = sold(sent(bulk, "0.250", percent, 60.0, 3.5, 20.0)).get(0);
		assertEquals(3.552, line.getDiscountAmount(), 1e-9);
		kept(line, 20.0, 0.592); // 5.920 -> 2.960 -> 2.368
		fixed.setDiscountAmount(1.0);
		kept(sold(sent(bulk, "0.250", fixed, null, 1.984, 20.0)).get(0), 20.0, 0.984);
		assertTrue(warnings().isEmpty(), warnings().toString());
	}

	@Test
	@DisplayName("A ticket held, updated and paid keeps it each time; a held line's free pieces are not counted")
	void heldTicket() throws Exception {
		SalesHeader held = f.sales.savePendingSale(f.request(sent(a, "1", percent, 60.0, 60.0, 20.0)), f.cashier);
		kept(f.linesOf(held).get(0), 20.0, 10.0);

		// two pieces of which one is free (a "buy A, get B"): the till holds quantity 2, the amounts of one: 100 -> 70 -> 56
		SaleLineDTO free = sent(a, "1", fixed, null, 44.0, 20.0);
		free.setQuantity(new BigDecimal("2"));
		free.setFreeQuantity(1);
		f.sales.updatePendingSale(held.getId(), f.request(free), f.cashier);
		kept(f.linesOf(held).get(0), 20.0, 14.0);

		free.setQuantity(BigDecimal.ONE); // paid: the paid pieces, the free ones apart
		SalesHeader paid = f.sales.completePendingSale(held.getId(), f.request(free), f.cashier);
		List<SalesLine> lines = f.linesOf(paid);
		assertEquals(2, lines.size());
		kept(lines.get(0), 20.0, 14.0);
		none(lines.get(1));
		assertTrue(warnings().isEmpty(), warnings().toString());
	}

	@Test
	@DisplayName("A split payment: the part paid keeps what the held line had, the rest too")
	void split() throws Exception {
		SalesHeader table = f.sales.savePendingSale(f.request(sent(a, "1", percent, 60.0, 60.0, 20.0),
				SaleFixture.line(a, "1"), sent(a, "2", fixed, null, 64.0, 20.0)), f.cashier);
		List<SalesLine> lines = f.linesOf(table);
		SalesHeader part = f.sales.splitAndPay(table.getId(), f.split(table, lines.get(0), lines.get(1)), f.cashier);
		kept(f.linesOf(part).get(0), 20.0, 10.0);
		none(f.linesOf(part).get(1));
		kept(f.linesOf(table).get(0), 20.0, 34.0);
	}

	@Test
	@DisplayName("A fixed amount and a free piece: on the paid one, never on the free line; paid before the cart was priced"
			+ " again (64 instead of 44): nothing kept, a WARN, the sale saved as sent")
	void freePiece() throws Exception {
		SaleLineDTO right = sent(a, "1", fixed, null, 44.0, 20.0);
		right.setFreeQuantity(1);
		List<SalesLine> lines = sold(right);
		kept(lines.get(0), 20.0, 14.0);
		none(lines.get(1));
		assertEquals(0.0, lines.get(1).getLineTotalIncludingVat());
		assertTrue(warnings().isEmpty(), warnings().toString());

		SaleLineDTO early = sent(a, "1", fixed, null, 64.0, 20.0);
		early.setFreeQuantity(1);
		lines = sold(early);
		none(lines.get(0));
		assertEquals(64.0, lines.get(0).getDiscountAmount(), 1e-9);
		assertEquals(36.0, lines.get(0).getLineTotalIncludingVat(), 1e-9);
		assertEquals(1, warnings().size());
		assertTrue(warnings().get(0).contains("item A, promotion F30, extra 20.0 %, 1 paid"), warnings().get(0));
	}

	@Test
	@DisplayName("3.12.0: a \"buy A, get B\" gives a piece on a line at its own promotion: the free line is saved under the offer,"
			+ " the paid one under its promotion; at a sale and at a held ticket paid; a till that does not say it: as before")
	void freePieceOfAnotherOffer() throws Exception {
		Promotion offer = f.promotion(73, "OFFER");
		offer.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		SaleLineDTO line = sent(a, "1", percent, 50.0, 50.0, null);
		line.setFreeQuantity(1);
		line.setFreePromotionId(73L);
		assertEquals(java.util.Set.of(70L, 73L), ConventionSaleCheck.promotionIdsOf(f.request(line)));
		SalesHeader held = f.sales.savePendingSale(f.request(sent(a, "2", percent, 50.0, 50.0, null)), f.cashier);
		for (List<SalesLine> lines : List.of(sold(line), f.linesOf(f.sales.completePendingSale(held.getId(), f.request(line), f.cashier)))) {
			assertEquals(List.of("P50", "OFFER"), lines.stream().map(l -> l.getPromotion().getCode()).collect(Collectors.toList()));
			assertEquals(0.0, lines.get(1).getLineTotalIncludingVat());
		}
		line.setFreePromotionId(null);
		assertEquals(List.of("P50", "P50"), sold(line).stream().map(l -> l.getPromotion().getCode()).collect(Collectors.toList()));
		assertEquals(java.util.Set.of(70L), ConventionSaleCheck.promotionIdsOf(f.request(line)));
	}

	@Test
	@DisplayName("The parts do not add up: nothing kept, one WARN each, never a refusal")
	void mismatches() throws Exception {
		SaleLineDTO manual = sent(a, "1", percent, 60.0, 60.0, 20.0);
		manual.setDiscountSource("MANUAL");
		SaleLineDTO unknown = sent(a, "1", percent, 60.0, 60.0, 20.0);
		unknown.setPromotionId(999L);
		Promotion pieces = f.promotion(72, "FREE");
		pieces.setBenefitType(PromotionBenefitType.FREE_QUANTITY);
		SaleLineDTO[] wrong = { sent(a, "1", percent, 60.0, 60.0, 30.0), sent(a, "1", percent, 50.0, 50.0, 20.0),
				sent(a, "1", percent, 60.0, 60.002, 20.0), manual, unknown, sent(a, "1", pieces, 60.0, 60.0, 20.0),
				sent(a, "1", percent, 60.0, 60.0, -5.0), sent(a, "1", percent, 60.0, 60.0, 100.0) };
		for (int i = 0; i < wrong.length; i++) {
			none(sold(wrong[i]).get(0));
			assertEquals(i + 1, warnings().size(), "case " + i);
		}
		kept(sold(sent(a, "1", percent, 60.0, 60.001, 20.0)).get(0), 20.0, 10.0); // one millime
		assertEquals(wrong.length, warnings().size());
	}

	@Test
	@DisplayName("A till that sends nothing: nothing kept, nothing said, no key in the ticket's JSON, whatever the promotion's"
			+ " extra is today")
	void nothingSent() throws Exception {
		SaleLineDTO old = JSON.readValue("{\"itemId\":1,\"quantity\":1}", SaleLineDTO.class);
		assertNull(old.getPromotionExtraPercentage());
		percent.setExtraDiscountPercentage(20.0);
		SalesLine line = sold(sent(a, "1", percent, 50.0, 50.0, null)).get(0);
		none(line);
		none(sold(sent(a, "1", percent, 50.0, 50.0, 0.0)).get(0));
		assertTrue(warnings().isEmpty(), warnings().toString());
		String json = JSON.writeValueAsString(line);
		assertTrue(json.contains("\"code\":\"P50\""), json);
		assertFalse(json.toLowerCase().contains("extra"), json);
		line.getSalesHeader().setPromotion(percent);
		assertFalse(JSON.writeValueAsString(line.getSalesHeader()).toLowerCase().contains("extra"));

		String with = JSON.writeValueAsString(sold(sent(a, "1", percent, 60.0, 60.0, 20.0)).get(0));
		assertTrue(with.contains("\"promotionExtraPercentage\":20.0,\"promotionExtraAmount\":10.0"), with);
	}

	@Test
	@DisplayName("The parts read from what the engine gives: always its total, on whole and decimal quantities")
	void engineTotals() {
		for (double extra : new double[] { 5, 12.5, 15, 33.3 }) {
			for (double gross : new double[] { 0.335, 5.92, 84.54117, 129.412, 1500 }) {
				percent.setDiscountPercentage(33.33);
				double total = gross * PromotionExtra.totalPercentage(33.33, extra) / 100;
				Double part = PromotionExtra.partOf(percent, extra, gross, total);
				assertEquals(gross * 0.6667 * extra / 100, part, 0.0005001);
				fixed.setDiscountAmount(gross / 3);
				assertEquals(gross * 2 / 3 * extra / 100, PromotionExtra.partOf(fixed, extra, gross,
						PromotionExtra.totalAmount(gross / 3, extra, gross)), 0.0005001);
			}
		}
	}

	// ─── Helpers ──────────────────────────────────────────────────

	/** A line as the till sends it: its paid pieces, its one discount (money, and the percentage when it is one), the extra. */
	private static SaleLineDTO sent(Item item, String paid, Promotion promotion, Double percentage, double discount,
			Double extra) {
		SaleLineDTO line = SaleFixture.line(item, paid);
		double net = line.getLineTotalIncludingVat() - discount;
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

	private List<SalesLine> sold(SaleLineDTO line) throws Exception {
		return f.linesOf(f.sales.processCompleteSale(f.request(line), f.cashier));
	}

	private static void kept(SalesLine line, double percentage, double amount) {
		assertEquals(percentage, line.getPromotionExtraPercentage());
		assertEquals(amount, line.getPromotionExtraAmount());
	}

	private static void none(SalesLine line) {
		assertNull(line.getPromotionExtraPercentage());
		assertNull(line.getPromotionExtraAmount());
	}

	private List<String> warnings() {
		return log.list.stream().filter(e -> e.getLevel() == Level.WARN).map(ILoggingEvent::getFormattedMessage)
				.filter(m -> m.startsWith("Extra discount not kept")).collect(Collectors.toList());
	}
}
