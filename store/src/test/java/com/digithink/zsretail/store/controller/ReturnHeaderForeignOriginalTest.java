package com.digithink.zsretail.store.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;

/**
 * 3.7.0, exchange step 2, part 2c: the return screens and prints (the list, process-return's and POST /exchange's
 * answer, the details) read the ticket given back from the return's snapshot when it is another store's ticket.
 */
class ReturnHeaderForeignOriginalTest {

	@Test
	@DisplayName("originalSalesHeader: this store's ticket as before; another store's from the snapshot, its store named")
	void originalInfo() {
		SalesHeader own = new SalesHeader();
		own.setId(4L);
		own.setSalesNumber("T-1");
		own.setTotalAmount(100.0);
		ReturnHeader local = new ReturnHeader();
		local.setOriginalSalesHeader(own);
		Map<String, Object> info = ReturnHeaderAPI.originalInfo(local);
		assertEquals(4L, info.get("id"));
		assertEquals("T-1", info.get("salesNumber"));
		assertEquals(100.0, info.get("totalAmount"));
		assertFalse(info.containsKey("storeCode"));

		ReturnHeader foreign = new ReturnHeader();
		foreign.setOriginalStoreCode("S02");
		foreign.setOriginalStoreName("Boutique Lac");
		foreign.setOriginalSalesNumber("S02-T-1");
		Map<String, Object> theirs = ReturnHeaderAPI.originalInfo(foreign);
		assertNull(theirs.get("id"));
		assertEquals("S02-T-1", theirs.get("salesNumber"));
		assertEquals("S02", theirs.get("storeCode"));
		assertEquals("Boutique Lac", theirs.get("storeName"));

		assertNull(ReturnHeaderAPI.originalInfo(new ReturnHeader()));
	}

	@Test
	@DisplayName("A return line's VAT rate: the sold line's, else the snapshot's, else the item's")
	void vatPercent() {
		Item item = new Item();
		item.setDefaultVAT(7);
		ReturnLine foreign = new ReturnLine();
		foreign.setItem(item);
		foreign.setOriginalVatPercent(19);
		assertEquals(19, ReturnHeaderAPI.returnLineData(foreign).get("vatPercent"));

		ReturnLine none = new ReturnLine();
		none.setItem(item);
		assertEquals(7, ReturnHeaderAPI.returnLineData(none).get("vatPercent"));

		SalesLine sold = new SalesLine();
		sold.setVatPercent(13);
		ReturnLine local = new ReturnLine();
		local.setItem(item);
		local.setOriginalSalesLine(sold);
		assertEquals(13, ReturnHeaderAPI.returnLineData(local).get("vatPercent"));
	}
}
