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
import com.digithink.zsretail.core.utils.ExportLimit;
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
 * store asking now would read it); and the tiles: open vouchers, uses held and confirmed, holds not confirmed after
 * headoffice.voucher-hold-unconfirmed-after-hours. Read only. After the step 3 screen test: {@code rest} below 0 when
 * the voucher is over-used (no longer capped at 0), {@code overUsedAmount}, {@code displayStatus} (OPEN, USED_UP,
 * OVER_USED, CLOSED; the stored {@code status} unchanged), the status filter on displayStatus, the tile
 * {@code overUsedVouchers}, and "open" counting the vouchers with something left.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoNetworkVouchers {

	/** After the step 3 screen test: the page's statuses (displayStatus), beside the stored CLOSED. */
	static final String OPEN = HoVoucher.OPEN;
	static final String USED_UP = "USED_UP";
	static final String OVER_USED = "OVER_USED";

	static final int DEFAULT_SIZE = 20;
	static final int MAX_SIZE = 100;
	/** 3.14.0, the Excel file: voucher ids per IN list (SQL Server takes 2,100 parameters). */
	static final int BLOCK = 1000;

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
		Page<HoVoucher> found = vouchers.search(storeId, statusFilter(status), numberFilter(number),
				PageRequest.of(pageNumber, pageSize));
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("content", rows(found.getContent()));
		answer.put("totalElements", found.getTotalElements());
		answer.put("page", pageNumber);
		answer.put("size", pageSize);
		answer.put("summary", summary());
		return answer;
	}

	/**
	 * 3.14.0, the Excel file (docs/modules/list-exports.md): the page's rows, each with its uses, for every voucher of the
	 * filters. Throws {@link ExportLimit.TooManyRows} above {@code max} vouchers, or {@code max} uses (the second sheet).
	 */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> export(Long storeId, String status, String number, int max) {
		String view = statusFilter(status);
		String part = numberFilter(number);
		ExportLimit.check(vouchers.countList(storeId, view, part), max);
		ExportLimit.check(vouchers.countListUses(storeId, view, part), max);
		// One more than the limit: vouchers received since the count never cut the file
		List<HoVoucher> found = vouchers.search(storeId, view, part, PageRequest.of(0, max + 1)).getContent();
		ExportLimit.check(found.size(), max);
		List<Map<String, Object>> rows = new ArrayList<>(found.size());
		for (int from = 0; from < found.size(); from += BLOCK) {
			rows.addAll(rows(found.subList(from, Math.min(from + BLOCK, found.size()))));
		}
		return rows;
	}

	/** One query for the uses of these vouchers. */
	private List<Map<String, Object>> rows(List<HoVoucher> list) {
		Map<Long, List<HoVoucherUse>> byVoucher = new HashMap<>();
		if (!list.isEmpty()) {
			for (HoVoucherUse use : uses.findByVoucherIds(list.stream().map(HoVoucher::getId).collect(Collectors.toList()))) {
				byVoucher.computeIfAbsent(use.getVoucher().getId(), key -> new ArrayList<>()).add(use);
			}
		}
		List<Map<String, Object>> rows = new ArrayList<>();
		for (HoVoucher voucher : list) {
			rows.add(row(voucher, byVoucher.getOrDefault(voucher.getId(), new ArrayList<>())));
		}
		return rows;
	}

	private static String statusFilter(String status) {
		return blank(status) ? null : status.trim().toUpperCase(Locale.ROOT);
	}

	private static String numberFilter(String number) {
		return blank(number) ? null : "%" + number.trim().toUpperCase(Locale.ROOT) + "%";
	}

	/** The tiles of the page. */
	Map<String, Object> summary() {
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("openVouchers", vouchers.countByView(OPEN)); // after the step 3 screen test: something left on them
		summary.put("overUsedVouchers", vouchers.countByView(OVER_USED));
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
		double rest = Quantities.roundAmount(HoVoucherRegistry.rest(voucher) - held - confirmed);
		row.put("rest", rest); // after the step 3 screen test: below 0 when over-used, no longer capped
		row.put("overUsedAmount", rest < 0 ? Quantities.roundAmount(-rest) : 0.0);
		row.put("status", voucher.getStatus());
		row.put("displayStatus", displayStatus(voucher.getStatus(), rest));
		row.put("source", voucher.getSource());
		row.put("uses", useRows);
		return row;
	}

	/**
	 * After the step 3 screen test: the voucher's status on the page, from its rest through the head office (the stored
	 * status stays the registry's, read by the stores' checks): OVER_USED below 0 (a use of the issuing store not checked
	 * by the head office came on top of the uses confirmed elsewhere), USED_UP at 0, otherwise the stored OPEN or CLOSED.
	 * The page's filter (HoVoucherRepository.VIEW) applies the same rules.
	 */
	static String displayStatus(String stored, double rest) {
		if (rest < 0) {
			return OVER_USED;
		}
		if (rest == 0) {
			return USED_UP;
		}
		return HoVoucher.CLOSED.equals(stored) ? HoVoucher.CLOSED : OPEN;
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}

}
