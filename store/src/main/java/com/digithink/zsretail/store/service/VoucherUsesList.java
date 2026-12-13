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
 * own ticket). Read only. After the step 3 screen test: {@code notChecked} (true) on this store's own ticket paid with
 * the voucher without the head office's check (its payment has no voucher store code, VOUCHER_NOT_CHECKED), only when
 * the voucher was also used in other stores: before the vouchers between stores, or with them off, no payment has that
 * code, and the mark would say nothing. Absent otherwise. {@link #overUsed}: the amount above the voucher's.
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
		List<ReturnVoucherUse> elsewhere = voucher.getId() == null ? new ArrayList<>()
				: uses.findByReturnVoucherIdOrderByUsedAtAscIdAsc(voucher.getId());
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
			// After the step 3 screen test: taken here without the head office's check (no store code on the payment,
			// VOUCHER_NOT_CHECKED), said only where it matters: the voucher was also used in other stores
			if (!elsewhere.isEmpty() && (payment.getVoucherStoreCode() == null || payment.getVoucherStoreCode().trim().isEmpty())) {
				row.put("notChecked", true);
			}
		}
		rows.addAll(bySale.values());
		if (voucher.getId() != null) {
			for (ReturnVoucherUse use : elsewhere) {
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

	/**
	 * After the step 3 screen test: the Returns list's "used elsewhere" mark, one query for the page: per voucher id of
	 * these, {@code usedElsewhereCount} and {@code usedElsewhereAmount} (its uses in other stores, copied down). A voucher
	 * without any is not in the map; no id, no query.
	 */
	public Map<Long, Map<String, Object>> elsewhereByVoucher(java.util.Collection<Long> voucherIds) {
		Map<Long, Map<String, Object>> found = new java.util.HashMap<>();
		if (voucherIds == null || voucherIds.isEmpty()) {
			return found;
		}
		for (Object[] row : uses.sumByVoucherIds(voucherIds)) {
			Map<String, Object> mark = new LinkedHashMap<>();
			mark.put("usedElsewhereCount", ((Number) row[1]).longValue());
			mark.put("usedElsewhereAmount", Quantities.roundAmount(row[2] == null ? 0.0 : ((Number) row[2]).doubleValue()));
			found.put((Long) row[0], mark);
		}
		return found;
	}

	/**
	 * After the step 3 screen test: what the voucher was used above its amount (used plus given up, less the amount; 0
	 * when not over): a use confirmed in another store copied down after a use here not checked by the head office.
	 */
	public static double overUsed(ReturnVoucher voucher) {
		if (voucher == null) {
			return 0.0;
		}
		double over = Quantities.roundAmount(nz(voucher.getUsedAmount()) + nz(voucher.getForfeitedAmount())
				- nz(voucher.getVoucherAmount()));
		return over > 0 ? over : 0.0;
	}

	private static double nz(Double value) {
		return value == null ? 0.0 : value;
	}
}
