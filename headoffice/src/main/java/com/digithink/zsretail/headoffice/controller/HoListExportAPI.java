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
import com.digithink.zsretail.headoffice.service.ConsolidatedSalesService.HistoryQuery;
import com.digithink.zsretail.headoffice.service.HoReturnsExport;

/**
 * 3.14.0, the Excel files of the head office's lists (docs/modules/list-exports.md): GET /admin/headoffice/{list}/export,
 * the list's filters without its page, answered {@code {rows}}. The right of the page: 403 without it (checked here too, the
 * guard's default mode refuses nothing); 409 {@value ExportLimit#TOO_MANY_ROWS} above the limit; 400 for a filter that
 * cannot be read.
 */
@RestController
@RequestMapping("admin/headoffice")
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoListExportAPI {

	static final String RETURNS = "read:admin-headoffice-returns";

	private final HoReturnsExport returns;
	private final CurrentUserProvider users;

	public HoListExportAPI(HoReturnsExport returns, CurrentUserProvider users) {
		this.returns = returns;
		this.users = users;
	}

	@GetMapping("/returns/export")
	public ResponseEntity<?> returns(@RequestParam(required = false) Long storeId,
			@RequestParam(required = false) String dateFrom, @RequestParam(required = false) String dateTo,
			@RequestParam(required = false) String returnNumber, @RequestParam(required = false) String status,
			@RequestParam(required = false) String sessionNumber) {
		return file(RETURNS, () -> returns.rows(
				HistoryQuery.of(null, null, storeId, dateFrom, dateTo, returnNumber, status, sessionNumber),
				ExportLimit.MAX_ROWS));
	}

	private ResponseEntity<?> file(String right, Supplier<List<?>> rows) {
		if (!users.currentUserHasPermission(right)) {
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("error", "Missing right " + right);
			body.put("code", ApiRightsGuard.RIGHT_MISSING);
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
		}
		try {
			return ResponseEntity.ok(Collections.singletonMap("rows", rows.get()));
		} catch (ExportLimit.TooManyRows e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.body());
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Collections.singletonMap("error", e.getMessage()));
		}
	}
}
