package com.digithink.zsretail.store.controller;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.store.seller.model.Seller;
import com.digithink.zsretail.store.seller.repository.SellerRepository;
import com.digithink.zsretail.store.seller.service.SellerNames;

/**
 * 3.7.0, sellers B5 (docs/modules/sellers.md): the seller's code and name on the lines read back. SellerNames fills
 * them in one query (none when no line names a seller, a deleted seller's id left as it is); a hand-made line map
 * (the return screen) carries sellerId, sellerCode and sellerName only for a line with a seller; a return line's seller
 * is its sold line's (decision 5).
 */
class SellerReadbackTest {

	private final List<Collection<?>> queries = new ArrayList<>();

	private SellerNames names() {
		return new SellerNames(proxy(SellerRepository.class, (m, a) -> {
			if (!"findByIdIn".equals(m)) return UNHANDLED;
			queries.add(new ArrayList<>((Collection<?>) a[0]));
			List<Seller> found = new ArrayList<>();
			for (Object id : (Collection<?>) a[0]) {
				if (Long.valueOf(3L).equals(id)) {
					Seller s = new Seller();
					s.setId(3L);
					s.setCode("S01");
					s.setName("Sami");
					found.add(s);
				}
			}
			return found;
		}));
	}

	private static SalesLine line(Long sellerId) {
		SalesLine l = new SalesLine();
		l.setSellerId(sellerId);
		return l;
	}

	@Test
	@DisplayName("One query for the lines' sellers; the code and the name filled; a seller no longer there keeps its id")
	void fill() {
		SalesLine sami = line(3L);
		SalesLine none = line(null);
		SalesLine again = line(3L);
		SalesLine gone = line(8L);
		names().fill(Arrays.asList(sami, none, again, gone, null));
		assertEquals(1, queries.size());
		assertEquals(Arrays.asList(3L, 8L), queries.get(0));
		assertEquals("S01", sami.getSellerCode());
		assertEquals("Sami", again.getSellerName());
		assertNull(none.getSellerCode());
		assertNull(gone.getSellerCode());
		assertEquals(8L, gone.getSellerId());
	}

	@Test
	@DisplayName("No line with a seller: no query")
	void noQuery() {
		names().fill(Arrays.asList(line(null), line(null)));
		names().fill(new ArrayList<>());
		assertTrue(queries.isEmpty());
	}

	@Test
	@DisplayName("A hand-made map: sellerId, sellerCode, sellerName for a line with a seller, nothing otherwise")
	void put() {
		SalesLine sami = line(3L);
		names().fill(Arrays.asList(sami));
		Map<String, Object> m = new HashMap<>();
		SellerNames.put(m, sami);
		assertEquals(3L, m.get("sellerId"));
		assertEquals("S01", m.get("sellerCode"));
		assertEquals("Sami", m.get("sellerName"));
		Map<String, Object> empty = new HashMap<>();
		SellerNames.put(empty, line(null));
		SellerNames.put(empty, null);
		assertTrue(empty.isEmpty());
	}

	@Test
	@DisplayName("Decision 5: a return line's seller is its sold line's; none without one")
	void returnLine() {
		SalesLine sold = line(3L);
		names().fill(Arrays.asList(sold));
		ReturnLine returned = new ReturnLine();
		returned.setOriginalSalesLine(sold);
		Map<String, Object> data = ReturnHeaderAPI.returnLineData(returned);
		assertEquals("S01", data.get("sellerCode"));
		assertEquals("Sami", data.get("sellerName"));
		ReturnLine plain = new ReturnLine();
		plain.setOriginalSalesLine(line(null));
		assertFalse(ReturnHeaderAPI.returnLineData(plain).containsKey("sellerId"));
		assertFalse(ReturnHeaderAPI.returnLineData(new ReturnLine()).containsKey("sellerId"));
	}
}
