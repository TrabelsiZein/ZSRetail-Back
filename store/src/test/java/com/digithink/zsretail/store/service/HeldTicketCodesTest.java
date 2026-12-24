package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.store.service.SaleFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;

/** 3.12.0: a held ticket, a table's too, keeps the promo codes typed, those that win nothing included, through the real save. */
class HeldTicketCodesTest {

	private SaleFixture f;
	private Item a;

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		a = f.item("A", 99.9);
	}

	private ProcessSaleRequestDTO request(String... codes) {
		ProcessSaleRequestDTO request = f.request(line(a, "1"));
		request.setAppliedCodes(codes == null ? null : Arrays.asList(codes));
		return request;
	}

	@Test
	@DisplayName("Put on hold with two codes: kept; put on hold again: the codes of that moment; paid: none left on the ticket")
	void heldAgainThenPaid() throws Exception {
		SalesHeader held = f.sales.savePendingSale(request("T2L10", "WINS-NOTHING"), f.cashier);
		assertEquals(List.of("T2L10", "WINS-NOTHING"), held.getAppliedCodes());
		f.sales.updatePendingSale(held.getId(), request("WINS-NOTHING"), f.cashier);
		assertEquals(List.of("WINS-NOTHING"), held.getAppliedCodes());
		f.sales.updatePendingSale(held.getId(), request(), f.cashier);
		assertEquals(List.of(), held.getAppliedCodes());
		f.sales.updatePendingSale(held.getId(), request("T2L10"), f.cashier);
		assertEquals(List.of(), f.sales.completePendingSale(held.getId(), request("T2L10"), f.cashier).getAppliedCodes());
	}

	@Test
	@DisplayName("A table's ticket keeps them, also after a part of it is paid apart; the part has none, nor a direct sale")
	void table() throws Exception {
		ProcessSaleRequestDTO two = f.request(line(a, "1"), line(f.item("B", 50.0), "1"));
		two.setTableNumber(4);
		two.setAppliedCodes(List.of("T2L10"));
		SalesHeader table = f.sales.savePendingSale(two, f.cashier);
		SalesHeader part = f.sales.splitAndPay(table.getId(), f.split(table, f.linesOf(table).get(0)), f.cashier);
		assertEquals(List.of("T2L10"), table.getAppliedCodes());
		assertEquals(List.of(), part.getAppliedCodes());
		assertEquals(List.of(), f.sales.processCompleteSale(request("T2L10"), f.cashier).getAppliedCodes());
	}
}
