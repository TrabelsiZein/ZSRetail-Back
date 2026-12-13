package com.digithink.zsretail.store.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.model.ReturnVoucherUse;
import com.digithink.zsretail.store.repository.ReturnVoucherUseRepository;

/**
 * 3.7.0, exchange step 3, part 3g: where a voucher was used, for the return's detail (GET /return-header/{id}/details,
 * {@code returnVoucher.uses}): this store's finished tickets paid with it (their payments, one row per ticket) and its
 * uses in other stores confirmed by the head office (return_voucher_use, copied down, part 3f), oldest first. Each row:
 * {@code storeCode}, {@code storeName}, {@code salesNumber}, {@code amount}, {@code usedAt}, {@code here} (this store's
 * own ticket). Read only.
 */
@Service
public class VoucherUsesList {

	private final PaymentRepository payments;
	private final ReturnVoucherUseRepository uses;
	private final GeneralSetupService generalSetup;

	public VoucherUsesList(PaymentRepository payments, ReturnVoucherUseRepository uses, GeneralSetupService generalSetup) {
		this.payments = payments;
		this.uses = uses;
		this.generalSetup = generalSetup;
	}

	public List<Map<String, Object>> of(ReturnVoucher voucher) {
		List<Map<String, Object>> rows = new ArrayList<>();
		if (voucher == null || voucher.getVoucherNumber() == null) {
			return rows;
		}
		String own = generalSetup.findValueByCode(SaleVouchers.STORE_CODE_SETTING);
		Map<String, Map<String, Object>> bySale = new LinkedHashMap<>();
		for (Payment payment : payments.findVoucherUses(voucher.getVoucherNumber().trim())) {
			if (payment.getSalesHeader() == null) {
				continue;
			}
			String sale = payment.getSalesHeader().getSalesNumber();
			Map<String, Object> row = bySale.computeIfAbsent(sale, key -> {
				Map<String, Object> made = new LinkedHashMap<>();
				made.put("storeCode", own == null ? null : own.trim());
				made.put("storeName", null);
				made.put("salesNumber", key);
				made.put("amount", 0.0);
				made.put("usedAt", payment.getSalesHeader().getSalesDate());
				made.put("here", true);
				return made;
			});
			double paid = payment.getTotalAmount() == null ? 0.0 : payment.getTotalAmount();
			row.put("amount", Quantities.roundAmount((Double) row.get("amount") + paid));
		}
		rows.addAll(bySale.values());
		if (voucher.getId() != null) {
			for (ReturnVoucherUse use : uses.findByReturnVoucherIdOrderByUsedAtAscIdAsc(voucher.getId())) {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("storeCode", use.getStoreCode());
				row.put("storeName", use.getStoreName());
				row.put("salesNumber", use.getSalesNumber());
				row.put("amount", use.getAmount());
				row.put("usedAt", use.getUsedAt() != null ? use.getUsedAt() : use.getConfirmedAt());
				row.put("here", false);
				rows.add(row);
			}
		}
		rows.sort(Comparator.comparing(row -> (LocalDateTime) row.get("usedAt"),
				Comparator.nullsLast(Comparator.naturalOrder())));
		return rows;
	}
}
