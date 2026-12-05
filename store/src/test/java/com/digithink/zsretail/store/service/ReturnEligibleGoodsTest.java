package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.repository.ReturnLineRepository;

/**
 * 3.6.0, loyalty rules A and B: what a return gives LoyaltyService.applyReturn for a ticket with lines that earned no
 * points (ReturnHeaderService.eligibleGoods): the goods TTC of the lines that earned and what was returned of them so far,
 * this return included (earlier returns, partial quantities); the stamp and the marked lines never count. A ticket
 * without a marked line (every line earned, every ticket of before): null, the return of before.
 */
class ReturnEligibleGoodsTest {

	private long nextId = 1;
	private final List<ReturnLine> stored = new ArrayList<>();

	@Test
	@DisplayName("No marked line (defaults, old tickets): null, the 6-argument return of before")
	void noMarkedLine() {
		List<SalesLine> ticket = Arrays.asList(line(100.0, null), line(50.0, null), stampLine(1.0));
		assertNull(ReturnHeaderService.eligibleGoods(ticket, returned(), Collections.singletonList(back(ticket.get(0), 50.0))));
	}

	@Test
	@DisplayName("The eligible line only, the non-eligible line only, both")
	void byLine() {
		SalesLine eligible = line(100.0, null);
		SalesLine marked = line(50.0, false);
		List<SalesLine> ticket = Arrays.asList(eligible, marked, stampLine(1.0));
		assertArrayEquals(new double[] { 100.0, 100.0 },
				ReturnHeaderService.eligibleGoods(ticket, returned(), Collections.singletonList(back(eligible, 100.0))), 1e-9);
		assertArrayEquals(new double[] { 100.0, 0.0 },
				ReturnHeaderService.eligibleGoods(ticket, returned(), Collections.singletonList(back(marked, 50.0))), 1e-9);
		assertArrayEquals(new double[] { 100.0, 100.0 }, ReturnHeaderService.eligibleGoods(ticket, returned(),
				Arrays.asList(back(eligible, 100.0), back(marked, 50.0), back(ticket.get(2), 1.0))), 1e-9);
	}

	@Test
	@DisplayName("Partial quantities over several returns: the earlier returns of the eligible line count, the marked line's never")
	void partialAndCumulative() {
		SalesLine eligible = line(100.0, null); // 4 pieces of 25
		SalesLine marked = line(50.0, false);
		List<SalesLine> ticket = Arrays.asList(eligible, marked);
		ReturnHeader first = new ReturnHeader();
		stored.add(stored(first, back(eligible, 25.0)));
		stored.add(stored(first, back(marked, 25.0)));
		assertArrayEquals(new double[] { 100.0, 75.0 }, ReturnHeaderService.eligibleGoods(ticket,
				returned(first), Collections.singletonList(back(eligible, 50.0))), 1e-9);
	}

	private ReturnHeaderService.Returned returned(ReturnHeader... headers) {
		ReturnLineRepository repository = (ReturnLineRepository) Proxy.newProxyInstance(
				ReturnLineRepository.class.getClassLoader(), new Class<?>[] { ReturnLineRepository.class },
				(p, m, a) -> {
					if ("findByReturnHeader".equals(m.getName())) {
						return stored.stream().filter(l -> l.getReturnHeader() == a[0]).collect(Collectors.toList());
					}
					throw new UnsupportedOperationException(m.getName());
				});
		return ReturnHeaderService.Returned.of(Arrays.asList(headers), repository);
	}

	private static ReturnLine stored(ReturnHeader header, ReturnLine line) {
		line.setReturnHeader(header);
		return line;
	}

	private ReturnLine back(SalesLine original, double ttc) {
		ReturnLine line = new ReturnLine();
		line.setOriginalSalesLine(original);
		line.setItem(original.getItem());
		line.setQuantity(BigDecimal.ONE);
		line.setLineTotalIncludingVat(ttc);
		return line;
	}

	private SalesLine line(double ttc, Boolean eligible) {
		Item item = new Item();
		item.setId(nextId++);
		item.setItemCode("IT" + item.getId());
		SalesLine line = new SalesLine();
		line.setId(nextId++);
		line.setItem(item);
		line.setLineTotalIncludingVat(ttc);
		line.setLoyaltyEligible(eligible);
		return line;
	}

	private SalesLine stampLine(double amount) {
		SalesLine line = line(amount, null);
		line.getItem().setItemCode("TAX_STAMP");
		return line;
	}
}
