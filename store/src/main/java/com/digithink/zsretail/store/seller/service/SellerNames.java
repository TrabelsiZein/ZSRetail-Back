package com.digithink.zsretail.store.seller.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.store.seller.model.Seller;
import com.digithink.zsretail.store.seller.repository.SellerRepository;

/**
 * 3.7.0, sellers B5 (docs/modules/sellers.md): the seller's code and name on the ticket lines read back (SalesLine's
 * transient sellerCode and sellerName, beside the stored sellerId): the till's answers, the held tickets, the history,
 * a ticket's details, the return screen, the head office copies (B6). One query for the lines given, none when no line
 * names a seller. A bean on every store, the module on or off: a ticket sold while it was on keeps its seller's name.
 */
@Component
public class SellerNames {

	private final SellerRepository sellers;

	public SellerNames(SellerRepository sellers) {
		this.sellers = sellers;
	}

	/** Fills the code and the name of the lines naming a seller; the lines given back. Null lines are skipped. */
	public <C extends Collection<SalesLine>> C fill(C lines) {
		if (lines == null || lines.isEmpty()) {
			return lines;
		}
		Set<Long> ids = new LinkedHashSet<>();
		for (SalesLine line : lines) {
			if (line != null && line.getSellerId() != null) {
				ids.add(line.getSellerId());
			}
		}
		if (ids.isEmpty()) {
			return lines;
		}
		Map<Long, Seller> byId = new HashMap<>();
		List<Long> all = new ArrayList<>(ids);
		for (int i = 0; i < all.size(); i += 1000) { // SQL Server: at most 2,100 parameters
			sellers.findByIdIn(all.subList(i, Math.min(all.size(), i + 1000))).forEach(s -> byId.put(s.getId(), s));
		}
		for (SalesLine line : lines) {
			Seller s = line == null || line.getSellerId() == null ? null : byId.get(line.getSellerId());
			if (s != null) {
				line.setSellerCode(s.getCode());
				line.setSellerName(s.getName());
			}
		}
		return lines;
	}

	/** sellerId, sellerCode and sellerName of a line into a hand-made map; nothing for a line without a seller. */
	public static void put(Map<String, Object> map, SalesLine line) {
		if (line == null || line.getSellerId() == null) {
			return;
		}
		map.put("sellerId", line.getSellerId());
		if (line.getSellerCode() != null) {
			map.put("sellerCode", line.getSellerCode());
			map.put("sellerName", line.getSellerName());
		}
	}
}
