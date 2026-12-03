package com.digithink.zsretail.headoffice.controller;

import java.io.IOException;
import java.util.Collections;
import java.util.function.Supplier;

import javax.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.controller.ConventionAPI;
import com.digithink.zsretail.core.convention.service.ConventionCardExcel;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.utils.ExportLabels;
import com.digithink.zsretail.core.utils.ExportLabels.Lang;
import com.digithink.zsretail.headoffice.service.ConventionOverrunExcel;
import com.digithink.zsretail.headoffice.service.HoConventionOverrunService;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, conventions step 6, part R1 (decision 13; docs/modules/conventions.md, "The overruns (part R1, head office)"):
 * the cards over a limit of their convention in the network, read only. A head office with convention.enabled=true
 * (Installation.CONVENTION, in the head office's application only; off: no bean, 404, as the other convention calls).
 * The right read:admin-conventions checked here (403 CONVENTION_FORBIDDEN, as ConventionAPI).
 * <ul>
 * <li>GET /admin/headoffice/conventions/overruns?month=yyyy-MM&amp;conventionId=&amp;storeId=&amp;search=&amp;page=&amp;size=
 * : {month, content: [ConventionOverrunDTO], totalElements, totalPages, number, size}; month: the current month when
 * absent; storeId: the overruns this store took part in; search: in the card number and the holder's name;</li>
 * <li>GET /admin/headoffice/conventions/overruns/count?month= : {month, count} (every convention and store);</li>
 * <li>GET /admin/headoffice/conventions/overruns/export?month=&amp;conventionId=&amp;storeId=&amp;search=&amp;lang= : the
 * overruns' Excel file (step 5, part B4);</li>
 * <li>a month that is not yyyy-MM: 400 CONVENTION_OVERRUN_MONTH_INVALID.</li>
 * </ul>
 * The tickets behind a row: a second call, with step 5's page (docs/roadmap/conventions.md).
 */
@RestController
@RequestMapping("admin/headoffice/conventions")
@ConditionalOnInstallation(Installation.CONVENTION)
@Log4j2
public class HoConventionReportAPI {

	@Autowired
	private HoConventionOverrunService overruns;

	@Autowired
	private CurrentUserProvider currentUserProvider;

	@GetMapping("/overruns")
	public ResponseEntity<?> overruns(@RequestParam(required = false) String month,
			@RequestParam(required = false) Long conventionId, @RequestParam(required = false) Long storeId,
			@RequestParam(required = false) String search, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		return answer(() -> overruns.list(month, conventionId, storeId, search, page, size));
	}

	@GetMapping("/overruns/count")
	public ResponseEntity<?> count(@RequestParam(required = false) String month) {
		return answer(() -> overruns.count(month));
	}

	/**
	 * Part B4: the overruns' Excel file for the filters on screen ({@code lang} fr, en or ar, anything else French), read
	 * right. The refusals in JSON before any byte (a month that is not yyyy-MM: 400); then the file written to the
	 * response as it is made (ConventionOverrunExcel). A failure once the first bytes are sent cuts the download: the
	 * log names the filters and the user.
	 */
	@GetMapping("/overruns/export")
	public ResponseEntity<?> export(@RequestParam(required = false) String month,
			@RequestParam(required = false) Long conventionId, @RequestParam(required = false) Long storeId,
			@RequestParam(required = false) String search, @RequestParam(required = false) String lang,
			HttpServletResponse response) {
		Lang language = ExportLabels.lang(lang);
		ResponseEntity<?> made = answer(() -> {
			ConventionOverrunExcel excel = new ConventionOverrunExcel(language);
			try {
				overruns.export(month, conventionId, storeId, search, excel);
			} catch (RuntimeException refused) {
				closeQuietly(excel);
				throw refused;
			}
			return excel;
		});
		if (!(made.getBody() instanceof ConventionOverrunExcel)) {
			return made;
		}
		String name = ConventionOverrunExcel.fileName(overruns.month(month), language);
		try (ConventionOverrunExcel excel = (ConventionOverrunExcel) made.getBody()) {
			response.setContentType(ConventionCardExcel.CONTENT_TYPE);
			response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"");
			response.setHeader(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.CONTENT_DISPOSITION);
			excel.write(response.getOutputStream());
			response.flushBuffer();
		} catch (IOException | RuntimeException e) {
			log.error("HoConventionReportAPI: the overruns' file " + name + " was cut"
					+ (response.isCommitted() ? " after its first bytes" : " before any byte") + " (filters: month=" + month
					+ " conventionId=" + conventionId + " storeId=" + storeId + " search=" + search + " lang=" + language
					+ "; user " + userForLog() + "): " + e.getMessage(), e);
			if (!response.isCommitted()) {
				response.reset();
				return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
						.body(Collections.singletonMap("error", e.getMessage()));
			}
		}
		return null; // the response is written
	}

	private String userForLog() {
		try {
			return currentUserProvider.getCurrentUserName();
		} catch (RuntimeException none) {
			return "?";
		}
	}

	private static void closeQuietly(ConventionOverrunExcel excel) {
		try {
			excel.close();
		} catch (IOException ignored) {
			// the temporary file only
		}
	}

	private ResponseEntity<?> answer(Supplier<Object> call) {
		if (!currentUserProvider.currentUserHasPermission(ConventionAPI.READ)) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ConventionException(HttpStatus.FORBIDDEN.value(),
					"CONVENTION_FORBIDDEN", "The Conventions page needs the permission " + ConventionAPI.READ,
					"permission", ConventionAPI.READ).body());
		}
		try {
			return ResponseEntity.ok(call.get());
		} catch (ConventionException refused) {
			return ResponseEntity.status(refused.getStatus()).body(refused.body());
		} catch (RuntimeException e) {
			log.error("HoConventionReportAPI: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Collections.singletonMap("error", e.getMessage()));
		}
	}
}
