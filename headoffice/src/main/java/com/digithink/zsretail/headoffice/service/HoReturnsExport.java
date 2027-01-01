package com.digithink.zsretail.headoffice.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ConsolidatedSalesService.HistoryQuery;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 3.14.0, the Excel file of the head office's Returns page (docs/modules/list-exports.md): every return of the list's
 * filters, newest first, {@link ExportLimit#MAX_ROWS} at most and nothing above. The count, the returns in one query, then
 * the dates of their original tickets by blocks: never a query per return.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoReturnsExport {

	/** Ticket numbers per IN list (SQL Server takes 2,100 parameters). */
	static final int BLOCK = 1000;

	private final HoReturnRepository returns;
	private final HoTicketRepository tickets;
	private final StoreRepository stores;
	private final ItemRepository items;

	public HoReturnsExport(HoReturnRepository returns, HoTicketRepository tickets, StoreRepository stores,
			ItemRepository items) {
		this.items = items;
		this.returns = returns;
		this.tickets = tickets;
		this.stores = stores;
	}

	/** Throws {@link ExportLimit.TooManyRows} above {@code max}. The query's page is not read. */
	@Transactional(readOnly = true)
	public List<Row> rows(HistoryQuery query, int max) {
		ExportLimit.check(returns.countList(query.getStoreId(), query.getDateFrom(), query.getDateTo(), query.getNumber(),
				query.getStatus(), query.getSessionNumber()), max);
		// One more than the limit: returns received since the count never cut the file
		List<Object[]> found = returns.listRows(query.getStoreId(), query.getDateFrom(), query.getDateTo(),
				query.getNumber(), query.getStatus(), query.getSessionNumber(), PageRequest.of(0, max + 1));
		ExportLimit.check(found.size(), max);
		Map<Long, Store> byId = new HashMap<>();
		Map<String, Store> byCode = new HashMap<>();
		for (Store store : stores.findAll()) {
			byId.put(store.getId(), store);
			byCode.put(store.getCode(), store);
		}
		List<Row> rows = new ArrayList<>(found.size());
		List<String> originals = new ArrayList<>(found.size());
		for (Object[] values : found) {
			Store store = byId.get((Long) values[0]);
			Row row = row(values, store);
			// Sold by another store (exchange between stores): that store's ticket, else the return's own store's
			Store seller = row.getOriginalStoreCode() == null ? store : byCode.get(row.getOriginalStoreCode());
			originals.add(seller == null || row.getOriginalSalesNumber() == null ? null
					: key(seller.getId(), row.getOriginalSalesNumber()));
			rows.add(row);
		}
		for (int from = 0; from < rows.size(); from += BLOCK) {
			dates(rows, originals, from, Math.min(from + BLOCK, rows.size()));
		}
		return rows;
	}

	/**
	 * "Retours avec lignes": one row per item line, its return repeated; a return without lines has one row, its item
	 * empty. {@code max} counts these rows.
	 */
	@Transactional(readOnly = true)
	public List<LineRow> lines(HistoryQuery query, int max) {
		ExportLimit.check(returns.countLineRows(query.getStoreId(), query.getDateFrom(), query.getDateTo(),
				query.getNumber(), query.getStatus(), query.getSessionNumber()), max);
		List<Object[]> found = returns.lineRows(query.getStoreId(), query.getDateFrom(), query.getDateTo(),
				query.getNumber(), query.getStatus(), query.getSessionNumber(), PageRequest.of(0, max + 1));
		ExportLimit.check(found.size(), max);
		Map<Long, Store> byId = new HashMap<>();
		stores.findAll().forEach(store -> byId.put(store.getId(), store));
		List<LineRow> rows = new ArrayList<>(found.size());
		for (Object[] values : found) {
			rows.add(line(values, byId.get((Long) values[0])));
		}
		ExportItemRow.fill(items, rows);
		return rows;
	}

	private static LineRow line(Object[] values, Store store) {
		LineRow row = new LineRow();
		row.setStoreCode(store == null ? null : store.getCode());
		row.setStoreName(store == null ? null : store.getName());
		row.setReturnNumber((String) values[1]);
		row.setReturnDate((LocalDateTime) values[2]);
		row.setReturnType((String) values[3]);
		row.setStatus((String) values[4]);
		row.setOriginalSalesNumber((String) values[5]);
		row.setOriginalStoreCode((String) values[6]);
		row.setCashier(values[7] != null ? (String) values[7] : (String) values[8]);
		row.setSessionNumber((String) values[9]);
		row.setItemCode((String) values[10]);
		row.setItemName((String) values[11]);
		row.setSellerCode((String) values[12]);
		row.setSellerName((String) values[13]);
		row.setQuantity(Quantities.normalize((BigDecimal) values[14]));
		row.setUnitPrice((Double) values[15]);
		row.setUnitPriceIncludingVat((Double) values[16]);
		row.setLineTotal((Double) values[17]);
		row.setLineTotalIncludingVat((Double) values[18]);
		row.setNotes((String) values[19]);
		return row;
	}

	/** The original tickets' dates of these rows; none for a ticket not received yet. */
	private void dates(List<Row> rows, List<String> originals, int from, int to) {
		Set<String> numbers = new HashSet<>();
		for (int k = from; k < to; k++) {
			if (originals.get(k) != null) {
				numbers.add(rows.get(k).getOriginalSalesNumber());
			}
		}
		if (numbers.isEmpty()) {
			return;
		}
		Map<String, LocalDateTime> dates = new HashMap<>();
		for (Object[] ticket : tickets.salesDatesOf(numbers)) { // a number may be in two stores: each with its own
			dates.put(key((Long) ticket[0], (String) ticket[1]), (LocalDateTime) ticket[2]);
		}
		for (int k = from; k < to; k++) {
			rows.get(k).setOriginalSalesDate(originals.get(k) == null ? null : dates.get(originals.get(k)));
		}
	}

	private static String key(Long storeId, String number) {
		return storeId + "|" + number;
	}

	private static Row row(Object[] values, Store store) {
		Row row = new Row();
		row.setStoreCode(store == null ? null : store.getCode());
		row.setStoreName(store == null ? null : store.getName());
		row.setReturnNumber((String) values[1]);
		row.setReturnDate((LocalDateTime) values[2]);
		row.setReturnType((String) values[3]);
		row.setStatus((String) values[4]);
		row.setTotalReturnAmount((Double) values[5]);
		row.setOriginalSalesNumber((String) values[6]);
		row.setOriginalStoreCode((String) values[7]);
		row.setVoucherNumber((String) values[8]);
		row.setVoucherAmount((Double) values[9]);
		row.setVoucherExpiryDate((LocalDate) values[10]);
		row.setCashier(values[11] != null ? (String) values[11] : (String) values[12]);
		row.setSessionNumber((String) values[13]);
		row.setExchangeSalesNumber((String) values[14]);
		row.setForfeitedAmount((Double) values[15]);
		row.setNotes((String) values[16]);
		return row;
	}

	/** One return of the file. */
	@Data
	public static class Row {
		private String storeCode;
		private String storeName;
		private String returnNumber;
		private LocalDateTime returnDate;
		private String returnType;
		private String status;
		private Double totalReturnAmount;
		private String originalSalesNumber;
		/** Only when another store sold the ticket. */
		private String originalStoreCode;
		private LocalDateTime originalSalesDate;
		private String voucherNumber;
		private Double voucherAmount;
		private LocalDate voucherExpiryDate;
		private String cashier;
		private String sessionNumber;
		private String exchangeSalesNumber;
		private Double forfeitedAmount;
		private String notes;
	}

	/** One item line of the file with the lines; the return's amount and voucher are not repeated on it. */
	@Data
	@EqualsAndHashCode(callSuper = true)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static class LineRow extends ExportItemRow {
		private String storeCode;
		private String storeName;
		private String returnNumber;
		private LocalDateTime returnDate;
		private String returnType;
		private String status;
		private String originalSalesNumber;
		private String originalStoreCode;
		private String cashier;
		private String sessionNumber;
		/** The line's own note. */
		private String notes;
	}
}
