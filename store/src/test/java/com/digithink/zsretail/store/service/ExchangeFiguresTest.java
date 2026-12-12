package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO;

/**
 * 3.7.0, exchange part 1d (docs/roadmap/exchange.md): the receipt's block "Articles retournés" (ExchangeTicketInfo) with
 * its three rest modes, and the tickets X / Z line "dont échanges" (SessionReportService.returns), the other figures
 * unchanged.
 */
class ExchangeFiguresTest {

	@Test
	@DisplayName("The block: the original ticket, the returned lines, the credit; a rest kept as a voucher")
	void restKeptAsVoucher() {
		ReturnHeader returned = exchangeReturn(53.699, null);
		Map<String, Object> info = ExchangeTicketInfo.info(returned, Collections.singletonList(line()), 22.61);
		assertEquals("T-1", info.get("originalTicketNumber"));
		assertEquals("R-1", info.get("returnNumber"));
		assertEquals(53.699, info.get("credit"));
		assertEquals(22.61, info.get("creditUsed"));
		assertEquals("KEPT_AS_VOUCHER", info.get("restMode"));
		assertEquals(31.089, info.get("rest"));
		assertEquals("VOU-1", info.get("voucherNumber"));
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> lines = (List<Map<String, Object>>) info.get("lines");
		assertEquals(1, lines.size());
		assertEquals("Chemise", lines.get(0).get("name"));
		assertEquals(new BigDecimal("2"), lines.get(0).get("quantity"));
		assertEquals(53.699, lines.get(0).get("amount"));
	}

	@Test
	@DisplayName("The block: a rest the customer gave up is FORFEITED with its amount; no rest is NONE")
	void forfeitedAndNone() {
		Map<String, Object> forfeited = ExchangeTicketInfo.info(exchangeReturn(50.0, 8.0),
				Collections.singletonList(line()), 42.0);
		assertEquals("FORFEITED", forfeited.get("restMode"));
		assertEquals(8.0, forfeited.get("forfeitedAmount"));

		Map<String, Object> none = ExchangeTicketInfo.info(exchangeReturn(50.0, null), Collections.singletonList(line()),
				50.0);
		assertEquals("NONE", none.get("restMode"));
		assertEquals(0.0, none.get("rest"));

		ReturnLine third = line();
		third.setLineTotalIncludingVat(12.308333333333332); // a part of a line: its amount in millimes
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> lines = (List<Map<String, Object>>) ExchangeTicketInfo.info(exchangeReturn(12.308, null),
				Collections.singletonList(third), 12.308).get("lines");
		assertEquals(12.308, lines.get(0).get("amount"));
	}

	@Test
	@DisplayName("Tickets X / Z: 'dont échanges' counts the exchange returns; count, simple, voucher and total unchanged")
	void ticketsXZ() {
		ReturnHeader simple = plainReturn(ReturnType.SIMPLE_RETURN, 10.0);
		ReturnHeader voucher = plainReturn(ReturnType.RETURN_VOUCHER, 20.0);
		ReturnHeader exchange = exchangeReturn(30.0, null);
		SessionReportTicketDTO.Returns before = SessionReportService.returns(Arrays.asList(simple, voucher));
		assertEquals(0, before.getExchangeCount());
		assertEquals(0.0, before.getExchangeAmount());

		SessionReportTicketDTO.Returns block = SessionReportService.returns(Arrays.asList(simple, voucher, exchange));
		assertEquals(3, block.getCount());
		assertEquals(10.0, block.getSimpleAmount());
		assertEquals(50.0, block.getVoucherAmount(), "the exchange's credit stays under the voucher, as before");
		assertEquals(60.0, block.getTotalAmount());
		assertEquals(1, block.getExchangeCount());
		assertEquals(30.0, block.getExchangeAmount());
	}

	private static ReturnHeader exchangeReturn(double credit, Double forfeited) {
		ReturnHeader returned = plainReturn(ReturnType.RETURN_VOUCHER, credit);
		returned.setId(5L);
		returned.setReturnNumber("R-1");
		returned.setExchangeSalesHeaderId(6L);
		SalesHeader original = new SalesHeader();
		original.setSalesNumber("T-1");
		returned.setOriginalSalesHeader(original);
		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setVoucherNumber("VOU-1");
		voucher.setVoucherAmount(credit);
		voucher.setForfeitedAmount(forfeited);
		returned.setReturnVoucher(voucher);
		return returned;
	}

	private static ReturnHeader plainReturn(ReturnType type, double amount) {
		ReturnHeader returned = new ReturnHeader();
		returned.setReturnType(type);
		returned.setTotalReturnAmount(amount);
		return returned;
	}

	private static ReturnLine line() {
		Item item = new Item();
		item.setItemCode("CH-1");
		item.setName("Chemise");
		ReturnLine line = new ReturnLine();
		line.setItem(item);
		line.setQuantity(new BigDecimal("2"));
		line.setLineTotalIncludingVat(53.699);
		return line;
	}

	@Test
	@DisplayName("A return without an exchange gives no block data source (null link)")
	void notAnExchange() {
		assertNull(new ExchangeTicketInfo().of(new SalesHeader()));
	}
}
