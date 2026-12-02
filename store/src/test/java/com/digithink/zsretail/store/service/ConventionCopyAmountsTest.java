package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.holink.service.SalesCopyMapper;

/**
 * 3.6.0, conventions step 6 (U1, check A2): what the head office will count from the copies (the ticket's
 * conventionAmount minus its returns' conventionAmount, rounded once to the millime as Quantities.roundAmount does) is
 * the millime the store counts itself (ConventionUsage: the lines' amounts kept after their returns, summed, rounded
 * once). The copies carry unrounded sums and shares for that; the head office's columns are float, as the store's.
 */
class ConventionCopyAmountsTest {

	private static final SalesCopyMapper.CardNames CARD = new SalesCopyMapper.CardNames("D2-SANTE", "D2-SANTE-00011");

	/** One sold line: its counted amount and its quantity. */
	private static SalesLine sold(long id, double amount, String quantity) {
		Item item = new Item();
		item.setItemCode("ITM-" + id);
		SalesLine line = new SalesLine();
		line.setId(id);
		line.setItem(item);
		line.setQuantity(new BigDecimal(quantity));
		line.setConventionAmount(amount);
		return line;
	}

	/** The store's own count of the ticket after its returns (ConventionUsage.of: kept, summed, rounded once). */
	private static double storeCount(List<SalesLine> lines, List<List<BigDecimal>> returnedPerReturn) {
		double total = 0.0;
		for (int l = 0; l < lines.size(); l++) {
			BigDecimal returned = BigDecimal.ZERO;
			for (List<BigDecimal> back : returnedPerReturn) {
				returned = returned.add(back.get(l));
			}
			total += ConventionUsage.kept(lines.get(l).getConventionAmount(), lines.get(l).getQuantity(), returned);
		}
		return Quantities.roundAmount(total);
	}

	/** The head office's count from the copies: the ticket's amount minus its returns' amounts, rounded once. */
	private static double headOfficeCount(List<SalesLine> lines, List<List<BigDecimal>> returnedPerReturn) {
		SalesHeader ticket = new SalesHeader();
		ticket.setSalesNumber("T-1");
		ticket.setConventionUse(Boolean.TRUE);
		TicketCopyDTO copy = SalesCopyMapper.ticket(ticket, lines, null, CARD);
		BigDecimal total = BigDecimal.valueOf(copy.getConventionAmount());
		long id = 1000;
		for (List<BigDecimal> back : returnedPerReturn) {
			ReturnHeader header = new ReturnHeader();
			header.setReturnNumber("R-" + id);
			header.setOriginalSalesHeader(ticket);
			List<ReturnLine> returnLines = new ArrayList<>();
			for (int l = 0; l < lines.size(); l++) {
				if (back.get(l).signum() > 0) {
					ReturnLine line = new ReturnLine();
					line.setId(id++);
					line.setOriginalSalesLine(lines.get(l));
					line.setItem(lines.get(l).getItem());
					line.setQuantity(back.get(l));
					returnLines.add(line);
				}
			}
			ReturnCopyDTO returnCopy = SalesCopyMapper.returnCopy(header, returnLines, CARD);
			if (returnCopy.getConventionAmount() != null) {
				total = total.subtract(BigDecimal.valueOf(returnCopy.getConventionAmount()));
			}
		}
		return headOfficeRound(total);
	}

	/**
	 * How the head office rounds a card's amount (the rule N1 implements): every float column read as the decimal it
	 * prints as (BigDecimal.valueOf), summed exactly, the doubles' noise cut at 9 decimals, then half up to the millime.
	 */
	static double headOfficeRound(BigDecimal total) {
		return total.setScale(9, RoundingMode.HALF_UP).setScale(3, RoundingMode.HALF_UP).doubleValue();
	}

	private static List<BigDecimal> quantities(String... values) {
		List<BigDecimal> list = new ArrayList<>();
		for (String value : values) {
			list.add(new BigDecimal(value));
		}
		return list;
	}

	@Test
	@DisplayName("1 of 3 units returned: the store and the head office count the same millime (95.2 x 2 / 3 = 63.467)")
	void oneOfThree() {
		List<SalesLine> lines = Arrays.asList(sold(1, 95.2, "3"));
		List<List<BigDecimal>> returns = Arrays.asList(quantities("1"));
		assertEquals(63.467, storeCount(lines, returns), 0.0);
		assertEquals(63.467, headOfficeCount(lines, returns), 0.0);
		// then the other two in two returns: nothing left on either side
		List<List<BigDecimal>> all = Arrays.asList(quantities("1"), quantities("1"), quantities("1"));
		assertEquals(0.0, storeCount(lines, all), 0.0);
		assertEquals(0.0, headOfficeCount(lines, all), 0.0);
	}

	@Test
	@DisplayName("A half-millime tie (bulk: 384.925 for 4, 3.28 back; 643.17408 for 1.686, all back): 69.2865 is 69.287"
			+ " on both sides; the doubles summed and rounded as the store rounds would give 69.286")
	void halfMillimeTie() {
		List<SalesLine> lines = Arrays.asList(sold(1, 384.925, "4"), sold(2, 643.17408, "1.686"));
		List<List<BigDecimal>> returns = Arrays.asList(quantities("3.280", "1.686"));
		assertEquals(69.287, storeCount(lines, returns), 0.0);
		assertEquals(69.287, headOfficeCount(lines, returns), 0.0);
		double doubles = 384.925 + 643.17408 - (384.925 * 3.28 / 4 + 643.17408);
		assertEquals(69.286, Quantities.roundAmount(doubles), 0.0, "why N1 sums in decimal");
	}

	@Test
	@DisplayName("20,000 tickets (1 to 4 lines, whole and decimal quantities, millime and unrounded till amounts, 1 to 3"
			+ " returns, half-millime cases): the head office's millime is always the store's")
	void sameMillimeAlways() {
		Random random = new Random(20261202L);
		for (int n = 0; n < Integer.getInteger("cases", 20_000); n++) {
			int lineCount = 1 + random.nextInt(4);
			List<SalesLine> lines = new ArrayList<>();
			for (int l = 0; l < lineCount; l++) {
				String quantity = random.nextBoolean() ? Integer.toString(1 + random.nextInt(6))
						: BigDecimal.valueOf(1 + random.nextInt(9999), 3).toPlainString();
				double amount = random.nextInt(5) == 0 // an amount as a till may send it (L3), not rounded
						? BigDecimal.valueOf(random.nextInt(99_999_999) + 1, 5).doubleValue()
						: BigDecimal.valueOf(random.nextInt(999_999) + 1, 3).doubleValue();
				lines.add(sold(l + 1, amount, quantity));
			}
			int returnCount = 1 + random.nextInt(3);
			List<List<BigDecimal>> returns = new ArrayList<>();
			List<BigDecimal> left = new ArrayList<>();
			lines.forEach(line -> left.add(line.getQuantity()));
			for (int r = 0; r < returnCount; r++) {
				List<BigDecimal> back = new ArrayList<>();
				for (int l = 0; l < lineCount; l++) {
					BigDecimal max = left.get(l);
					BigDecimal q = r == returnCount - 1 && random.nextBoolean() ? max // sometimes all that is left
							: max.multiply(BigDecimal.valueOf(random.nextInt(101), 2)).setScale(3, RoundingMode.DOWN);
					back.add(q);
					left.set(l, max.subtract(q));
				}
				returns.add(back);
			}
			assertEquals(storeCount(lines, returns), headOfficeCount(lines, returns), 0.0, "case " + n + ": " + lines
					.stream().map(x -> x.getConventionAmount() + " x " + x.getQuantity()).reduce((a, b) -> a + ", " + b)
					.orElse("") + " returns " + returns);
		}
	}
}
