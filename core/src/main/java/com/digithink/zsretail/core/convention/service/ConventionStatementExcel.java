package com.digithink.zsretail.core.convention.service;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;

import com.digithink.zsretail.core.convention.dto.ConventionStatementRowDTO;
import com.digithink.zsretail.core.convention.dto.ConventionStatementTicketDTO;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.utils.ExcelSheets;
import com.digithink.zsretail.core.utils.ExportLabels;
import com.digithink.zsretail.core.utils.ExportLabels.Lang;

/**
 * 3.6.0, conventions step 5, part B4 (docs/modules/conventions.md, "The Relevé's Excel file (part B4)"): the Relevé's
 * file for the filters on screen, written as the source gives it ({@link ConventionStatementSource.ExportSink}) into a
 * streaming workbook (100 rows in memory, the rest in a temporary file), then to the response
 * ({@link #write}). Sheet 1: a header block (the convention, the period, the view, the store, the search, the export's
 * date and time, the sentence that a past period can still change), the rows of the view and their total row (the
 * statement's totals: the page's). Sheet 2 "Tickets": one row per ticket behind those rows, with its returns and its
 * net; a total row when nothing is cut. At most {@link #LIMIT} rows a sheet; more: the line under the title says so.
 * Amounts as numbers to the millime, dates as dates, card numbers as text. The labels in the user's language
 * ({@link ExportLabels}); Arabic right to left. Always {@link #close} it (the temporary files).
 */
public final class ConventionStatementExcel implements ConventionStatementSource.ExportSink, Closeable {

	/** Rows a sheet (decision 8 of step 5). */
	public static final int LIMIT = 20000;

	private final ExcelSheets x;
	private final Convention convention;
	private final ConventionStatementPeriod period;
	private final ConventionStatementQuery query;
	private final LocalDateTime exportedAt;
	private final int limit;
	private final boolean byStore;

	private boolean headOffice;
	private Map<String, Object> totals;
	private long rowsTotal;
	private long ticketsTotal;
	private Sheet rows;
	private Sheet tickets;
	private int r1;
	private int r2;
	private boolean rowsClosed;
	private int ticketColumns;
	/** The tickets sheet's sums: uses, then public, discount, paid, returned public, returned paid, net x3. */
	private long uses;
	private final BigDecimal[] sums = new BigDecimal[8];

	public ConventionStatementExcel(Convention convention, ConventionStatementPeriod period,
			ConventionStatementQuery query, Lang lang, LocalDateTime exportedAt) {
		this(convention, period, query, lang, exportedAt, LIMIT);
	}

	/** A smaller limit (the tests). */
	public ConventionStatementExcel(Convention convention, ConventionStatementPeriod period, ConventionStatementQuery query,
			Lang lang, LocalDateTime exportedAt, int limit) {
		this.x = new ExcelSheets(lang);
		this.convention = convention;
		this.period = period;
		this.query = query;
		this.exportedAt = exportedAt;
		this.limit = limit;
		this.byStore = query.getView() == ConventionStatementQuery.View.STORE;
		for (int i = 0; i < sums.length; i++) {
			sums[i] = BigDecimal.ZERO;
		}
	}

	public static String fileName(Convention convention, ConventionStatementPeriod period, Lang lang) {
		return ExportLabels.get(lang, "statement.file") + "-" + ExcelSheets.safe(convention.getCode()) + "-"
				+ period.getFrom() + "-" + period.getTo() + ".xlsx";
	}

	public int getLimit() {
		return limit;
	}

	// ─── The sink ────────────────────────────────────────────────────

	@Override
	public void begin(boolean headOffice, String storeFilter, Map<String, Object> totals, long rows, long tickets) {
		this.headOffice = headOffice;
		this.totals = totals;
		this.rowsTotal = rows;
		this.ticketsTotal = tickets;
		String title = x.format("statement.title", convention.getCode(), convention.getName());
		// Sheet 1: the header block, then the view's header
		this.rows = x.sheet(x.label("statement.sheet"), byStore ? new int[] { 14, 30, 14, 16, 16, 16, 20 }
				: new int[] { 22, 30, 14, 16, 16, 16, 20 });
		r1 = x.title(this.rows, 0, title, rows, limit);
		r1 = x.pair(this.rows, r1, x.label("common.from"), period.getFrom());
		r1 = x.pair(this.rows, r1, x.label("common.to"), period.getTo());
		r1 = x.pair(this.rows, r1, x.label("statement.view"), x.label(byStore ? "statement.byStore" : "statement.byCard"));
		if (headOffice) {
			// A store's file holds its own sales only: no store line there ("every store" would be wrong)
			r1 = x.pair(this.rows, r1, x.label("common.store"), storeFilter == null ? x.label("common.allStores") : storeFilter);
		}
		r1 = x.pair(this.rows, r1, x.label("common.search"), query.getSearch() == null ? x.label("common.none")
				: query.getSearch());
		r1 = x.pair(this.rows, r1, x.label("common.exportedAt"), exportedAt);
		x.text(this.rows.createRow(r1++), 0, x.label("statement.mayChange"), x.italic);
		r1++;
		List<String> header = new ArrayList<>();
		header.add(x.label(byStore ? "common.storeCode" : "convention.card"));
		header.add(x.label(byStore ? "common.store" : "convention.holder"));
		header.add(x.label("convention.uses"));
		header.add(x.label("convention.public"));
		header.add(x.label("convention.discount"));
		header.add(x.label("convention.paid"));
		if (headOffice) {
			header.add(x.label("convention.withoutFigures"));
		}
		r1 = x.header(this.rows, r1, header);
		// Sheet 2: the tickets' title and header
		List<String> columns = ticketHeader();
		ticketColumns = columns.size();
		int[] widths = new int[ticketColumns];
		for (int c = 0; c < ticketColumns; c++) {
			widths[c] = c == 0 ? 22 : c == 1 ? 26 : 15;
		}
		this.tickets = x.sheet(x.label("statement.ticketsSheet"), widths);
		r2 = x.title(this.tickets, 0, title, tickets, limit);
		r2 = x.pair(this.tickets, r2, x.label("common.from"), period.getFrom());
		r2 = x.pair(this.tickets, r2, x.label("common.to"), period.getTo());
		r2++;
		r2 = x.header(this.tickets, r2, columns);
	}

	private List<String> ticketHeader() {
		List<String> h = new ArrayList<>();
		h.add(x.label("convention.card"));
		h.add(x.label("convention.holder"));
		if (headOffice) {
			h.add(x.label("common.store"));
		}
		h.add(x.label("statement.date"));
		h.add(x.label("statement.number"));
		h.add(x.label("statement.cashier"));
		h.add(x.label("statement.use"));
		h.add(x.label("convention.public"));
		h.add(x.label("convention.discount"));
		h.add(x.label("convention.paid"));
		h.add(x.label("statement.returns"));
		h.add(x.label("statement.returnedPublic"));
		h.add(x.label("statement.returnedPaid"));
		h.add(x.label("statement.returnedInFull"));
		h.add(x.label("statement.netPublic"));
		h.add(x.label("statement.netDiscount"));
		h.add(x.label("statement.netPaid"));
		if (headOffice) {
			h.add(x.label("statement.figuresMissing"));
		}
		return h;
	}

	@Override
	public void row(ConventionStatementRowDTO row) {
		Row line = rows.createRow(r1++);
		if (byStore) {
			x.text(line, 0, row.getStoreCode(), x.textCell);
			x.text(line, 1, row.getStoreName(), null);
		} else {
			x.text(line, 0, row.getCardNumber(), x.textCell);
			x.text(line, 1, row.getHolderName(), null);
		}
		x.count(line, 2, row.getTickets(), null);
		x.money(line, 3, row.getPublicAmount(), x.amount);
		x.money(line, 4, row.getDiscountAmount(), x.amount);
		x.money(line, 5, row.getPaidAmount(), x.amount);
		if (headOffice && row.getTicketsWithoutFigures() != null) {
			x.count(line, 6, row.getTicketsWithoutFigures(), null);
		}
	}

	@Override
	public void ticket(ConventionStatementTicketDTO t) {
		closeRows();
		Row line = tickets.createRow(r2++);
		int c = 0;
		x.text(line, c++, t.getCardNumber(), x.textCell);
		x.text(line, c++, t.getHolderName(), null);
		if (headOffice) {
			x.text(line, c++, t.getStoreCode() == null ? null : t.getStoreName() == null ? t.getStoreCode()
					: t.getStoreCode() + " — " + t.getStoreName(), null);
		}
		x.dateTime(line, c++, t.getCompletedDate());
		x.text(line, c++, t.getSalesNumber(), x.textCell);
		x.text(line, c++, t.getCashier(), null);
		x.text(line, c++, t.getUse() == null ? null : x.label(t.getUse() ? "common.yes" : "common.no"), null);
		BigDecimal returnedPublic = BigDecimal.ZERO;
		BigDecimal returnedPaid = BigDecimal.ZERO;
		for (ConventionStatementTicketDTO.Returned r : t.getReturns()) {
			returnedPublic = returnedPublic.add(r.getPublicAmount());
			returnedPaid = returnedPaid.add(r.getPaidAmount());
		}
		BigDecimal[] values = { t.getPublicAmount(), t.getDiscountAmount(), t.getPaidAmount(), returnedPublic,
				returnedPaid, t.getNetPublicAmount(), t.getNetDiscountAmount(), t.getNetPaidAmount() };
		x.money(line, c++, values[0], x.amount);
		x.money(line, c++, values[1], x.amount);
		x.money(line, c++, values[2], x.amount);
		x.text(line, c++, t.getReturns().isEmpty() ? null
				: t.getReturns().stream().map(ConventionStatementTicketDTO.Returned::getReturnNumber)
						.collect(Collectors.joining(", ")), null);
		x.money(line, c++, t.getReturns().isEmpty() ? null : returnedPublic, x.amount);
		x.money(line, c++, t.getReturns().isEmpty() ? null : returnedPaid, x.amount);
		x.text(line, c++, t.isReturnedInFull() ? x.label("common.yes") : null, null);
		x.money(line, c++, values[5], x.amount);
		x.money(line, c++, values[6], x.amount);
		x.money(line, c++, values[7], x.amount);
		if (headOffice && Boolean.TRUE.equals(t.getFiguresMissing())) {
			x.text(line, c, x.label("common.yes"), null);
		}
		if (Boolean.TRUE.equals(t.getUse())) {
			uses++;
		}
		for (int i = 0; i < sums.length; i++) {
			sums[i] = sums[i].add(values[i]);
		}
	}

	/** Sheet 1's total row: the statement's totals (every row the filters keep, as the page's). */
	private void closeRows() {
		if (rowsClosed) {
			return;
		}
		rowsClosed = true;
		Row line = rows.createRow(r1 + 1);
		x.text(line, 0, x.label("common.total"), x.bold);
		long cards = number(totals.get("cards"));
		x.text(line, 1, byStore ? x.format("convention.stores", number(totals.get("stores"))) + " · "
				+ x.format("convention.cards", cards) : x.format("convention.cards", cards), x.bold);
		x.count(line, 2, number(totals.get("tickets")), x.bold);
		x.money(line, 3, (BigDecimal) totals.get("publicAmount"), x.boldAmount);
		x.money(line, 4, (BigDecimal) totals.get("discountAmount"), x.boldAmount);
		x.money(line, 5, (BigDecimal) totals.get("paidAmount"), x.boldAmount);
		if (headOffice && totals.get("ticketsWithoutFigures") != null) {
			x.count(line, 6, number(totals.get("ticketsWithoutFigures")), x.bold);
		}
	}

	/** Sheet 2's total row, only when no ticket was left out (it then equals sheet 1's). */
	private void closeTickets() {
		if (ticketsTotal > limit) {
			return;
		}
		Row line = tickets.createRow(r2 + 1);
		x.text(line, 0, x.label("common.total"), x.bold);
		int c = headOffice ? 6 : 5;
		x.count(line, c++, uses, x.bold);
		x.money(line, c++, sums[0], x.boldAmount);
		x.money(line, c++, sums[1], x.boldAmount);
		x.money(line, c++, sums[2], x.boldAmount);
		c++;
		x.money(line, c++, sums[3], x.boldAmount);
		x.money(line, c++, sums[4], x.boldAmount);
		c++;
		x.money(line, c++, sums[5], x.boldAmount);
		x.money(line, c++, sums[6], x.boldAmount);
		x.money(line, c, sums[7], x.boldAmount);
	}

	/** The file to the stream (the response): the last rows, then the workbook. */
	public void write(OutputStream out) throws IOException {
		if (rows == null) {
			throw new IllegalStateException("begin was never called");
		}
		closeRows();
		closeTickets();
		x.write(out);
	}

	@Override
	public void close() throws IOException {
		x.close();
	}

	private static long number(Object value) {
		return value == null ? 0L : ((Number) value).longValue();
	}
}
