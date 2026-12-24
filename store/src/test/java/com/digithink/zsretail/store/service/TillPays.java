package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.utils.LineDiscounts;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.CrossProductAdjustmentDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;

/** What the till of 3.11.0 and 3.12.0 shows for a cart pass's answer (ItemSelection.vue: applyLineResults, reconcileCrossAdjustments). */
final class TillPays {

	private TillPays() {
	}

	static double cart(PromotionEngineFixture f, CartCalculateResponseDTO cart, CartItemDTO... lines) {
		double total = 0;
		for (int i = 0; i < lines.length; i++) {
			total += line(f, cart, i, lines);
		}
		return Quantities.roundAmount(total);
	}

	static double line(PromotionEngineFixture f, CartCalculateResponseDTO cart, int i, CartItemDTO... lines) {
		PriceCalculateResponseDTO r = cart.getLineResults().get(i);
		long id = lines[i].getItemId();
		int vat = f.items.get(id).getDefaultVAT();
		BigDecimal quantity = lines[i].getQuantity();
		Map<Long, CrossProductAdjustmentDTO> freeOf = new HashMap<>(), discountOf = new HashMap<>();
		Map<Long, Integer> freeUnits = new LinkedHashMap<>(), units = new LinkedHashMap<>();
		for (CrossProductAdjustmentDTO adj : cart.getCrossProductAdjustments()) {
			boolean free = "FREE_QUANTITY".equals(adj.getBenefitType());
			Map<Long, CrossProductAdjustmentDTO> of = free ? freeOf : discountOf;
			if (adj.getGetItemId() != null) {
				of.put(adj.getGetItemId(), adj);
			}
			(free ? adj.getFreeByItemId() : adj.getEntitledByItemId()).forEach((item, n) -> {
				of.put(item, adj);
				(free ? freeUnits : units).put(item, n);
			});
		}
		boolean whole = Quantities.isWhole(quantity);
		int free = r.getFreeQuantity() != null ? r.getFreeQuantity() : 0;
		CrossProductAdjustmentDTO giving = whole ? freeOf.get(id) : null;
		if (giving != null) {
			free = Math.max(free, giving.getFreeByItemId().isEmpty() ? giving.getFreeQuantity() : freeUnits.getOrDefault(id, 0));
		}
		BigDecimal paid = quantity.subtract(BigDecimal.valueOf(free)).max(BigDecimal.ZERO);
		double unit = r.getUnitPrice() * (1 + vat / 100.0);
		double gross = Quantities.lineAmount(unit, paid);
		Double percentage = r.getDiscountPercentage();
		Double amount = r.getDiscountAmount();
		CrossProductAdjustmentDTO adj = whole ? discountOf.get(id) : null;
		boolean blocked = percentage != null || amount != null || "SALES_PRICE".equals(r.getSource())
				|| "SALES_DISCOUNT".equals(r.getSource());
		if (adj != null && !blocked) {
			int n = Math.min(adj.getEntitledByItemId().isEmpty() ? adj.getEntitledUnits() : units.getOrDefault(id, 0), paid.intValue());
			amount = n * (adj.getDiscountPercentage() != null ? unit * adj.getDiscountPercentage() / 100
					: Math.min(adj.getDiscountAmount(), unit));
		}
		return Quantities.roundAmount(Math.max(0, gross - LineDiscounts.money(gross, percentage, amount)));
	}
}
