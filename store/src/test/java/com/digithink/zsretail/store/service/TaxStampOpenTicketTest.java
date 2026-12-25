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
		store.jdbc.update("update general_setup set valeur = ? where code = ?", on, TaxStampRule.SETTING);
		store.jdbc.update("update general_setup set valeur = ? where code = ?", millimes, TaxStampRule.AMOUNT_SETTING);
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
	@DisplayName("The ticket promotions take out of the total the stamp the till counted")
	void ofTicket() {
		assertEquals(0.1, TaxStampRule.ofTicket(0.1, () -> 0.6));
		assertEquals(0.0, TaxStampRule.ofTicket(0.0, () -> 0.6));
		assertEquals(0.6, TaxStampRule.ofTicket(null, () -> 0.6));
		assertEquals(0.6, TaxStampRule.ofTicket(-1.0, () -> 0.6));
		assertEquals(0.6, TaxStampRule.ofTicket(Double.NaN, () -> 0.6));
	}
}
