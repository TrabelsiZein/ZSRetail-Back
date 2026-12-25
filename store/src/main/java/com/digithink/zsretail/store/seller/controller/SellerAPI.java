package com.digithink.zsretail.store.seller.controller;

import java.time.LocalDate;
import java.util.Collections;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.core.seller.SellerRefusal;
import com.digithink.zsretail.store.seller.service.SellerReport;
import com.digithink.zsretail.store.seller.service.SellerService;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, sellers B3 (docs/modules/sellers.md): the Sellers page and the till's list. Only with seller.enabled=true on a
 * store (Installation.SELLER; off, a head office: no bean, 404). Hand-written, not _BaseController: the card is the
 * server's, a used seller is never deleted.
 * <ul>
 * <li>GET /sellers, GET /sellers/{id} (read:admin-sellers): {id, code, name, cardNumber, active, used};</li>
 * <li>POST /sellers {code, name}, PUT /sellers/{id} {code, name}, PUT /sellers/{id}/active {active},
 * POST /sellers/{id}/new-card, DELETE /sellers/{id} (write:admin-sellers);</li>
 * <li>GET /sellers/till (any logged user: the till): the active sellers {id, code, name, cardNumber}, by name;</li>
 * <li>GET /sellers/report?dateFrom&amp;dateTo&amp;sellerId (read:admin-report-sellers, B7): the report per seller
 * (SellerReport).</li>
 * </ul>
 * A refusal is {error, code, params} with its status (SellerRefusal); 403 SELLER_FORBIDDEN without the right; 3.12.0: 409
 * SELLER_HEAD_OFFICE_DECIDES on every change of a store whose sellers are the head office's (ownership.sellers).
 */
@RestController
@RequestMapping("sellers")
@ConditionalOnInstallation(Installation.SELLER)
@Log4j2
public class SellerAPI {

	public static final class ActiveForm {
		public Boolean active;
	}

	@Autowired
	private SellerService service;

	@Autowired
	private SellerReport report;

	@Autowired
	private CurrentUserProvider currentUserProvider;

	@Autowired
	private ApplicationModeService modes;

	@GetMapping
	public ResponseEntity<?> list() {
		return answer(SellerSettings.READ, service::list);
	}

	@GetMapping("/report")
	public ResponseEntity<?> report(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
			@RequestParam(required = false) Long sellerId) {
		return answer(SellerSettings.REPORT, () -> report.report(dateFrom, dateTo, sellerId));
	}

	@GetMapping("/till")
	public ResponseEntity<?> till() {
		return answer(null, service::till);
	}

	@GetMapping("/{id}")
	public ResponseEntity<?> get(@PathVariable long id) {
		return answer(SellerSettings.READ, () -> service.get(id));
	}

	@PostMapping
	public ResponseEntity<?> create(@RequestBody(required = false) SellerService.Form form) {
		return answer(SellerSettings.WRITE, () -> service.create(form, user()));
	}

	@PutMapping("/{id}")
	public ResponseEntity<?> update(@PathVariable long id, @RequestBody(required = false) SellerService.Form form) {
		return answer(SellerSettings.WRITE, () -> service.update(id, form, user()));
	}

	@PutMapping("/{id}/active")
	public ResponseEntity<?> active(@PathVariable long id, @RequestBody(required = false) ActiveForm form) {
		return answer(SellerSettings.WRITE, () -> service.setActive(id, form == null || !Boolean.FALSE.equals(form.active),
				user()));
	}

	@PostMapping("/{id}/new-card")
	public ResponseEntity<?> newCard(@PathVariable long id) {
		return answer(SellerSettings.WRITE, () -> service.newCard(id, user()));
	}

	@DeleteMapping("/{id}")
	public ResponseEntity<?> delete(@PathVariable long id) {
		return answer(SellerSettings.WRITE, () -> {
			service.delete(id);
			return Collections.singletonMap("deleted", id);
		});
	}

	private String user() {
		return currentUserProvider.getCurrentUserName();
	}

	/** permission null: any logged user. */
	private ResponseEntity<?> answer(String permission, Supplier<Object> call) {
		if (permission != null && !currentUserProvider.currentUserHasPermission(permission)) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(SellerRefusal.forbidden(permission).body());
		}
		if (SellerSettings.WRITE.equals(permission) && modes.isSellersOwnedByHeadOffice()) { // 3.12.0
			return ResponseEntity.status(HttpStatus.CONFLICT).body(SellerRefusal.conflict(SellerRefusal.HEAD_OFFICE_DECIDES,
					"The sellers of this store are managed at the head office: they are only consulted here.").body());
		}
		try {
			return ResponseEntity.ok(call.get());
		} catch (SellerRefusal refused) {
			return ResponseEntity.status(refused.getStatus()).body(refused.body());
		} catch (RuntimeException e) {
			log.error("SellerAPI: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Collections.singletonMap("error", e.getMessage()));
		}
	}
}
