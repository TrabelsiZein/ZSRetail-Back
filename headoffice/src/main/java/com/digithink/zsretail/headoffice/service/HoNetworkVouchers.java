package com.digithink.zsretail.headoffice.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.headoffice.model.HoVoucher;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;
import com.digithink.zsretail.headoffice.repository.HoVoucherRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;

/**
 * 3.7.0, exchange step 3, part 3g (docs/roadmap/exchange.md "Part 3g"): the network's vouchers for the head office's
 * "Bons du réseau" page (GET /admin/headoffice/vouchers). A page of vouchers, newest first, each with its figures and its
 * uses through the head office: amount, {@code usedAmount} (the issuing store's own uses not held here, as it
 * reported them), {@code forfeitedAmount}, {@code heldAmount} (HOLD uses), {@code confirmedAmount}, {@code rest} (as a
 * store asking now would read it, never below 0); and the tiles: open vouchers, uses held and confirmed, holds not
 * confirmed after headoffice.voucher-hold-unconfirmed-after-hours. Read only.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoNetworkVouchers {

	static final int DEFAULT_SIZE = 20;
	static final int MAX_SIZE = 100;

	private final HoVoucherRepository vouchers;
	private final HoVoucherUseRepository uses;
	private final HoVoucherHolds holds;

	public HoNetworkVouchers(HoVoucherRepository vouchers, HoVoucherUseRepository uses, HoVoucherHolds holds) {
		this.vouchers = vouchers;
		this.uses = uses;
		this.holds = holds;
	}

	@Transactional(readOnly = true)
	public Map<String, Object> page(Long storeId, String status, String number, Integer page, Integer size) {
		int pageNumber = page == null || page < 0 ? 0 : page;
		int pageSize = size == null || size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
		String statusFilter = blank(status) ? null : status.trim().toUpperCase(Locale.ROOT);
		String numberFilter = blank(number) ? null : "%" + number.trim().toUpperCase(Locale.ROOT) + "%";
		Page<HoVoucher> found = vouchers.search(storeId, statusFilter, numberFilter, PageRequest.of(pageNumber, pageSize));
		List<Long> ids = found.getContent().stream().map(HoVoucher::getId).collect(Collectors.toList());
		Map<Long, List<HoVoucherUse>> byVoucher = new HashMap<>();
		if (!ids.isEmpty()) {
			for (HoVoucherUse use : uses.findByVoucherIds(ids)) {
				byVoucher.computeIfAbsent(use.getVoucher().getId(), key -> new ArrayList<>()).add(use);
			}
		}
		List<Map<String, Object>> rows = new ArrayList<>();
		for (HoVoucher voucher : found.getContent()) {
			rows.add(row(voucher, byVoucher.getOrDefault(voucher.getId(), new ArrayList<>())));
		}
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("content", rows);
		answer.put("totalElements", found.getTotalElements());
		answer.put("page", pageNumber);
		answer.put("size", pageSize);
		answer.put("summary", summary());
		return answer;
	}

	/** The tiles of the page. */
	Map<String, Object> summary() {
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("openVouchers", vouchers.countByStatus(HoVoucher.OPEN));
		summary.put("heldUses", uses.countByStatus(HoVoucherUse.HOLD));
		summary.put("confirmedUses", uses.countByStatus(HoVoucherUse.CONFIRMED));
		summary.put("unconfirmedHolds", holds.unconfirmed().size());
		summary.put("afterHours", holds.getUnconfirmedAfterHours());
		return summary;
	}

	static Map<String, Object> row(HoVoucher voucher, List<HoVoucherUse> list) {
		double held = 0.0;
		double confirmed = 0.0;
		List<Map<String, Object>> useRows = new ArrayList<>();
		for (HoVoucherUse use : list) {
			double amount = use.getAmount() == null ? 0.0 : use.getAmount();
			if (HoVoucherUse.HOLD.equals(use.getStatus())) {
				held += amount;
			} else if (HoVoucherUse.CONFIRMED.equals(use.getStatus())) {
				confirmed += amount;
			}
			Map<String, Object> useRow = new LinkedHashMap<>();
			useRow.put("id", use.getId());
			useRow.put("storeCode", use.getStore().getCode());
			useRow.put("storeName", use.getStore().getName());
			useRow.put("salesNumber", use.getSalesNumber());
			useRow.put("amount", use.getAmount());
			useRow.put("status", use.getStatus());
			useRow.put("heldAt", use.getHeldAt());
			useRow.put("confirmedAt", use.getConfirmedAt());
			useRow.put("releasedAt", use.getReleasedAt());
			useRow.put("releasedBy", use.getReleasedBy());
			useRows.add(useRow);
		}
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("id", voucher.getId());
		row.put("storeCode", voucher.getStore().getCode());
		row.put("storeName", voucher.getStore().getName());
		row.put("voucherNumber", voucher.getVoucherNumber());
		row.put("returnNumber", voucher.getReturnNumber());
		row.put("voucherDate", voucher.getVoucherDate());
		row.put("expiryDate", voucher.getExpiryDate());
		row.put("amount", voucher.getAmount());
		row.put("usedAmount", voucher.getUsedAmount());
		row.put("forfeitedAmount", voucher.getForfeitedAmount());
		row.put("heldAmount", Quantities.roundAmount(held));
		row.put("confirmedAmount", Quantities.roundAmount(confirmed));
		row.put("rest", Quantities.roundAmount(Math.max(0.0, HoVoucherRegistry.rest(voucher) - held - confirmed)));
		row.put("status", voucher.getStatus());
		row.put("source", voucher.getSource());
		row.put("uses", useRows);
		return row;
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}

}
