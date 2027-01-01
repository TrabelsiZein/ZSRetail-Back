package com.digithink.zsretail.headoffice.controller;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.security.ApiRightsGuard;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.headoffice.service.ConsolidatedSalesService;
import com.digithink.zsretail.headoffice.service.ConsolidatedSalesService.HistoryQuery;
import com.digithink.zsretail.headoffice.service.HoNetworkVouchers;
import com.digithink.zsretail.headoffice.service.HoReturnsExport;
import com.digithink.zsretail.headoffice.service.HoTicketsExport;

/**
 * 3.14.0, the Excel files of the head office's lists (docs/modules/list-exports.md): GET /admin/headoffice/{list}/export
 * and /{list}/lines/export, the list's filters without its page, answered {@code {rows}}. The right of the page: 403 without it (checked here too, the
 * guard's default mode refuses nothing); 409 {@value ExportLimit#TOO_MANY_ROWS} above the limit; 400 for a filter that
 * cannot be read.
 */
@RestController
@RequestMapping("admin/headoffice")
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoListExportAPI {

	static final String TICKETS = "read:admin-headoffice-tickets";
	static final String RETURNS = "read:admin-headoffice-returns";
	static final String SESSIONS = "read:admin-headoffice-sessions";

	private final HoTicketsExport tickets;
	private final HoReturnsExport returns;
	private final HoNetworkVouchers vouchers;
	private final ConsolidatedSalesService sales;
	private final CurrentUserProvider users;

	public HoListExportAPI(HoTicketsExport tickets, HoReturnsExport returns, HoNetworkVouchers vouchers,
			ConsolidatedSalesService sales, CurrentUserProvider users) {
		this.tickets = tickets;
		this.returns = returns;
		this.vouchers = vouchers;
		this.sales = sales;
		this.users = users;
	}

	/** {rows, paymentMethods [{code, name}]}: a row's payments by method code. */
	@GetMapping("/tickets/export")
	public ResponseEntity<?> tickets(@RequestParam(required = false) Long storeId,
			@RequestParam(required = false) String dateFrom, @RequestParam(required = false) String dateTo,
			@RequestParam(required = false) String salesNumber, @RequestParam(required = false) String status,
			@RequestParam(required = false) String sessionNumber,
			@RequestParam(required = false) String conventionCode) {
		return file(TICKETS, () -> tickets.tickets(
				HistoryQuery.of(null, null, storeId, dateFrom, dateTo, salesNumber, status, sessionNumber)
						.withConvention(conventionCode),
				ExportLimit.MAX_ROWS));
	}

	/** One row per item line; the limit counts the lines. */
	@GetMapping("/tickets/lines/export")
	public ResponseEntity<?> ticketLines(@RequestParam(required = false) Long storeId,
			@RequestParam(required = false) String dateFrom, @RequestParam(required = false) String dateTo,
			@RequestParam(required = false) String salesNumber, @RequestParam(required = false) String status,
			@RequestParam(required = false) String sessionNumber,
			@RequestParam(required = false) String conventionCode) {
		return file(TICKETS, () -> rows(tickets.lines(
				HistoryQuery.of(null, null, storeId, dateFrom, dateTo, salesNumber, status, sessionNumber)
						.withConvention(conventionCode),
				ExportLimit.MAX_ROWS)));
	}

	@GetMapping("/returns/export")
	public ResponseEntity<?> returns(@RequestParam(required = false) Long storeId,
			@RequestParam(required = false) String dateFrom, @RequestParam(required = false) String dateTo,
			@RequestParam(required = false) String returnNumber, @RequestParam(required = false) String status,
			@RequestParam(required = false) String sessionNumber) {
		return file(RETURNS, () -> rows(returns.rows(
				HistoryQuery.of(null, null, storeId, dateFrom, dateTo, returnNumber, status, sessionNumber),
				ExportLimit.MAX_ROWS)));
	}

	/** One row per item line; the limit counts the lines. */
	@GetMapping("/returns/lines/export")
	public ResponseEntity<?> returnLines(@RequestParam(required = false) Long storeId,
			@RequestParam(required = false) String dateFrom, @RequestParam(required = false) String dateTo,
			@RequestParam(required = false) String returnNumber, @RequestParam(required = false) String status,
			@RequestParam(required = false) String sessionNumber) {
		return file(RETURNS, () -> rows(returns.lines(
				HistoryQuery.of(null, null, storeId, dateFrom, dateTo, returnNumber, status, sessionNumber),
				ExportLimit.MAX_ROWS)));
	}

	/** The page's rows, each with its {@code uses}: the two sheets of the file; the limit counts each sheet. */
	@GetMapping("/vouchers/export")
	public ResponseEntity<?> vouchers(@RequestParam(required = false) Long storeId,
			@RequestParam(required = false) String status, @RequestParam(required = false) String number) {
		return file(HoVoucherHoldsAPI.READ, () -> rows(vouchers.export(storeId, status, number, ExportLimit.MAX_ROWS)));
	}

	/** The list's rows. */
	@GetMapping("/sessions/export")
	public ResponseEntity<?> sessions(@RequestParam(required = false) Long storeId,
			@RequestParam(required = false) String dateFrom, @RequestParam(required = false) String dateTo,
			@RequestParam(required = false) String sessionNumber, @RequestParam(required = false) String status) {
		return file(SESSIONS, () -> rows(sales.sessionsExport(
				HistoryQuery.of(null, null, storeId, dateFrom, dateTo, sessionNumber, status, null), ExportLimit.MAX_ROWS)));
	}

	private static Map<String, List<?>> rows(List<?> rows) {
		return Collections.singletonMap("rows", rows);
	}

	private ResponseEntity<?> file(String right, Supplier<?> answer) {
		if (!users.currentUserHasPermission(right)) {
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("error", "Missing right " + right);
			body.put("code", ApiRightsGuard.RIGHT_MISSING);
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
		}
		try {
			return ResponseEntity.ok(answer.get());
		} catch (ExportLimit.TooManyRows e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.body());
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Collections.singletonMap("error", e.getMessage()));
		}
	}
}
