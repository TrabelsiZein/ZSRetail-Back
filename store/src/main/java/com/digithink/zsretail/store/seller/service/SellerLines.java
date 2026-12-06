package com.digithink.zsretail.store.seller.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.seller.SellerRefusal;
import com.digithink.zsretail.store.seller.model.Seller;
import com.digithink.zsretail.store.seller.repository.SellerRepository;

/**
 * 3.7.0, sellers B4 (docs/modules/sellers.md): the sellers of a ticket's lines, checked at each save before anything is
 * written. Only with seller.enabled=true on a store (Installation.SELLER): off, no bean, SalesHeaderService stores no
 * seller and checks nothing.
 * <ul>
 * <li>every save (a sale, a held ticket saved or changed, its payment): a sellerId no seller has is refused, 400
 * SELLER_UNKNOWN (an inactive seller passes: a ticket held before its deactivation is still paid);</li>
 * <li>a completing save (the sale, the held ticket paid, the split payment) with SELLER_MODE MANDATORY (decision 4): a
 * line without a seller is refused, 409 SELLER_REQUIRED with the lines' positions (1 for the first); the tax stamp line
 * is never asked one. A hold is never refused for a missing seller.</li>
 * </ul>
 */
@Component
@ConditionalOnInstallation(Installation.SELLER)
public class SellerLines {

	private final SellerRepository sellers;
	private final GeneralSetupService generalSetup;
	private final ItemRepository items;

	public SellerLines(SellerRepository sellers, GeneralSetupService generalSetup, ItemRepository items) {
		this.sellers = sellers;
		this.generalSetup = generalSetup;
		this.items = items;
	}

	/** SELLER_MODE MANDATORY (an absent or other value: OPTIONAL). */
	public boolean mandatory() {
		return SellerSettings.MANDATORY.equals(SellerSettings.mode(generalSetup.findValueByCode(SellerSettings.MODE)));
	}

	/** The till's lines: the ids known; completing, a seller on each line when the mode is MANDATORY. */
	public void check(List<ProcessSaleRequestDTO.SaleLineDTO> lines, boolean completing) {
		if (lines == null || lines.isEmpty()) {
			return;
		}
		known(lines.stream().map(ProcessSaleRequestDTO.SaleLineDTO::getSellerId).collect(Collectors.toList()));
		if (completing) {
			required(lines, ProcessSaleRequestDTO.SaleLineDTO::getSellerId, l -> itemCode(l.getItemId()));
		}
	}

	/** The split payment: the held lines paid now, each with its stored seller, when the mode is MANDATORY. */
	public void checkSplit(List<SalesLine> lines) {
		if (lines != null && !lines.isEmpty()) {
			required(lines, SalesLine::getSellerId, l -> l.getItem() == null ? null : l.getItem().getItemCode());
		}
	}

	private void known(List<Long> ids) {
		Set<Long> wanted = new LinkedHashSet<>();
		ids.forEach(id -> {
			if (id != null) {
				wanted.add(id);
			}
		});
		if (wanted.isEmpty()) {
			return;
		}
		Set<Long> found = sellers.findByIdIn(wanted).stream().map(Seller::getId).collect(Collectors.toSet());
		for (Long id : wanted) {
			if (!found.contains(id)) {
				throw SellerRefusal.badRequest(SellerRefusal.UNKNOWN, "No seller has the id " + id
						+ ": reload the till's sellers.", "sellerId", id);
			}
		}
	}

	private <L> void required(List<L> lines, Function<L, Long> sellerOf, Function<L, String> itemCodeOf) {
		if (lines.stream().allMatch(l -> sellerOf.apply(l) != null) || !mandatory()) {
			return;
		}
		List<Integer> missing = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			L line = lines.get(i);
			if (sellerOf.apply(line) == null && !TaxStampRule.ITEM_CODE.equals(itemCodeOf.apply(line))) {
				missing.add(i + 1);
			}
		}
		if (!missing.isEmpty()) {
			throw SellerRefusal.conflict(SellerRefusal.REQUIRED, "A seller is required on each line of the ticket (lines "
					+ missing + ").", "lines", missing);
		}
	}

	private String itemCode(Long itemId) {
		Optional<Item> item = itemId == null ? Optional.empty() : items.findById(itemId);
		return item.map(Item::getItemCode).orElse(null);
	}
}
