package com.digithink.zsretail.headoffice.controller;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Collections;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.HoConventionUsageService;

/**
 * 3.6.0, conventions step 6, part N1 (decision 10): a store's question about a convention card's use in the other
 * stores. Under /ho/**: the store's key authenticates it (the asking store is the principal, never a parameter).
 * <ul>
 * <li>GET /ho/conventions/usage?convention=&amp;card=&amp;day=yyyy-MM-dd : 200 ConventionUsageAnswerDTO, also for an
 * unknown convention or card ({@code found} false); 400 {error} when a parameter is missing or the day is not a
 * date.</li>
 * </ul>
 * C7 will add {@code member=} (a member number in place of a card); not built.
 */
@RestController
@RequestMapping("ho/conventions")
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HeadOfficeConventionAPI {

	private final HoConventionUsageService usage;

	public HeadOfficeConventionAPI(HoConventionUsageService usage) {
		this.usage = usage;
	}

	@GetMapping("/usage")
	public ResponseEntity<?> usage(@AuthenticationPrincipal Store store,
			@RequestParam(name = "convention", required = false) String convention,
			@RequestParam(name = "card", required = false) String card,
			@RequestParam(name = "day", required = false) String day) {
		try {
			return ResponseEntity.ok(usage.usage(store, convention, card, day(day)));
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Collections.singletonMap("error", e.getMessage()));
		}
	}

	private static LocalDate day(String day) {
		if (day == null || day.trim().isEmpty()) {
			return null; // the service says it is required
		}
		try {
			return LocalDate.parse(day.trim());
		} catch (DateTimeParseException e) {
			throw new IllegalArgumentException("day is not a date (yyyy-MM-dd): " + day);
		}
	}
}
