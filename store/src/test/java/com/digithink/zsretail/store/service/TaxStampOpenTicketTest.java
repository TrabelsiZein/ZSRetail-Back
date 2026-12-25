package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.store.paymentmethod.StorePaymentBed;

/** 3.12.0: the fiscal stamp changed while a cart was open at the till, by the store or by its head office. */
class TaxStampOpenTicketTest {

	private StorePaymentBed store;
	private Long cash;

	@BeforeEach
	void setUp() throws Exception {
		store = new StorePaymentBed("stamp_open_ticket").usual();
		store.setting(TaxStampRule.SETTING, "true", ConfigType.BOOLEAN);
		store.setting(TaxStampRule.AMOUNT_SETTING, "100", ConfigType.NUMBER);
		store.setting("DEFAULT_LOCATION", "S1", ConfigType.STRING);
		Item stamp = new Item();
		stamp.setItemCode(TaxStampRule.ITEM_CODE);
		stamp.setName("Timbre fiscal");
		store.context.getBean(ItemRepository.class).save(stamp);
		store.open("S1");
		cash = store.methods.findByCode("CLIENT_ESPECES").get().getId();
	}

	@AfterEach
	void tearDown() {
		store.close();
	}

	private void now(String on, String millimes) {
		store.change(TaxStampRule.SETTING, on);
		store.change(TaxStampRule.AMOUNT_SETTING, millimes);
	}

	/** Every change of before, this many hours ago. */
	private void hoursAgo(int hours) {
		store.jdbc.update("update general_setup_change_log set created_at = ?",
				java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusHours(hours)));
	}

	/** What the ticket promotions take out of the till's total. */
	private double inTheCart(Double sent) {
		TaxStampRule rule = store.context.getBean(TaxStampRule.class);
		return rule.ofTicket(sent, rule::amount);
	}

	/** Total, then the sum of the lines. */
	private String amounts(SalesHeader ticket) {
		Double lines = store.jdbc.queryForObject("select sum(line_total_including_vat) from sales_line where sales_header_id = ?",
				Double.class, ticket.getId());
		return String.format(java.util.Locale.ROOT, "%.3f %.3f", ticket.getTotalAmount(), lines);
	}

	@Test
	@DisplayName("The ticket keeps the stamp of its total, whatever changed: its lines add up to what the customer paid")
	void keepsItsStamp() {
		assertEquals("10.100 10.100", amounts(store.sellWithStamp(cash, 0.1, 0.1)));
		now("true", "600");
		assertEquals("10.100 10.100", amounts(store.sellWithStamp(cash, 0.1, 0.1)), "the amount changed");
		assertEquals("10.600 10.600", amounts(store.sellWithStamp(cash, 0.6, 0.6)), "the next ticket");
		now("false", "600");
		assertEquals("10.600 10.600", amounts(store.sellWithStamp(cash, 0.6, 0.6)), "switched off");
		assertEquals("10.000 10.000", amounts(store.sellWithStamp(cash, 0, 0.0)), "the next ticket");
		now("true", "600");
		assertEquals("10.000 10.000", amounts(store.sellWithStamp(cash, 0, 0.0)), "switched on");
	}

	@Test
	@DisplayName("A till of before, which does not tell its stamp: the present setting, as until now (what the correction is for)")
	void olderTill() {
		assertEquals("10.100 10.100", amounts(store.sellWithStamp(cash, 0.1, null)));
		now("true", "600");
		assertEquals("10.100 10.600", amounts(store.sellWithStamp(cash, 0.1, null)));
	}

	@Test
	@DisplayName("Two tills: the one opened before the change keeps its stamp for its ticket, the other one has the new one; both right")
	void twoTills() {
		now("true", "600");
		assertEquals("10.100 10.100", amounts(store.sellWithStamp(cash, 0.1, 0.1)), "till 1, its cart open since before");
		assertEquals("10.600 10.600", amounts(store.sellWithStamp(cash, 0.6, 0.6)), "till 2, opened after");
	}

	@Test
	@DisplayName("A ticket held before the change, taken back at a till that shows the old stamp or the new one")
	void heldTicket() {
		Long first = store.hold(0.1, 0.1);
		Long second = store.hold(0.1, 0.1);
		now("true", "600");
		assertEquals("10.600 10.600", amounts(store.payHeld(first, cash, 0.6, 0.6)), "a till that shows the new one");
		assertEquals("10.100 10.100", amounts(store.payHeld(second, cash, 0.1, 0.1)), "a till that still shows the old one");
	}

	@Test
	@DisplayName("An amount that was never in force is not taken: the server's own, for the ticket and for its promotions")
	void neverInForce() {
		now("true", "600");
		for (Double invented : new Double[] { 0.0, 0.05, 0.5, 1000.0, -0.1, Double.NaN, Double.POSITIVE_INFINITY }) {
			assertEquals("10.000 10.600", amounts(store.sellWithStamp(cash, 0, invented)), "sent " + invented);
			assertEquals(0.6, inTheCart(invented), "sent " + invented);
		}
		assertEquals(0.1, inTheCart(0.1));
		assertEquals(0.6, inTheCart(null));
	}

	@Test
	@DisplayName("Several changes one after the other: each stamp that was in force is taken, an amount typed while it was off is not")
	void severalChanges() {
		store.change(TaxStampRule.AMOUNT_SETTING, "600");
		store.change(TaxStampRule.SETTING, "false");
		store.change(TaxStampRule.AMOUNT_SETTING, "300");
		store.change(TaxStampRule.AMOUNT_SETTING, "1000");
		store.change(TaxStampRule.SETTING, "true");
		assertEquals("0.1 0.6 0.0 1.0 1.0", inTheCart(0.1) + " " + inTheCart(0.6) + " " + inTheCart(0.0) + " " + inTheCart(1.0) + " "
				+ inTheCart(0.3));
	}

	@Test
	@DisplayName("A change of long ago: the stamp of before is no longer taken")
	void longAgo() {
		now("true", "600");
		hoursAgo(TaxStampRule.TICKET_HOURS - 1);
		assertEquals("10.100 10.100", amounts(store.sellWithStamp(cash, 0.1, 0.1)));
		hoursAgo(TaxStampRule.TICKET_HOURS + 1);
		assertEquals("10.100 10.600", amounts(store.sellWithStamp(cash, 0.1, 0.1)));
	}

	@Test
	@DisplayName("Without its item no stamp is ever taken")
	void withoutItem() {
		now("false", "100");
		store.jdbc.update("delete from item where item_code = ?", TaxStampRule.ITEM_CODE);
		assertEquals(0.0, inTheCart(0.1));
	}
}
