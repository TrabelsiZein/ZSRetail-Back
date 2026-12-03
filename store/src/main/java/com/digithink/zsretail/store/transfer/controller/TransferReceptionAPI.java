package com.digithink.zsretail.store.transfer.controller;

import java.time.LocalDate;
import java.util.Collections;
import java.util.function.Supplier;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.store.transfer.TransferReceptionException;
import com.digithink.zsretail.store.transfer.service.TransferReceptionService;
import com.digithink.zsretail.store.transfer.service.TransferReceptionValidation;

import lombok.Data;
import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, Réception transfert (docs/modules/transfer-reception.md): the transfers the ERP shipped to this store, counted by
 * scan and received in the ERP. Only with transferreception.enabled=true: otherwise every URL answers 404 {error}. The
 * reads need read:admin-transfer-receptions, the changes write:admin-transfer-receptions (else 403
 * TRANSFER_RECEPTION_FORBIDDEN). A refusal: {error, code, params} (TransferReceptionException).
 * <ul>
 * <li>GET /?status=&from=&to=&page=&size=: the history, the receptions of this store newest first (no ERP call);</li>
 * <li>GET /transfers: the transfers in transit, read now from the ERP, each with the reception open on it here;</li>
 * <li>POST / {transferNo}: opens a reception (409 RECEPTION_ALREADY_OPEN {id});</li>
 * <li>GET /{id}: a reception with its lines;</li>
 * <li>POST /{id}/scan {code}: +1 on the item's line (no quantity is read: one scan, one piece);</li>
 * <li>POST /{id}/lines/{lineId}/reset: a line back to 0;</li>
 * <li>POST /{id}/cancel: the reception cancelled (nothing sent to the ERP);</li>
 * <li>POST /{id}/validate (no body: the posting date is the store's date of today): the counts received in the ERP
 * (TransferReceptionValidation);</li>
 * <li>POST /{id}/verify: a reception TO_VERIFY compared with the ERP.</li>
 * </ul>
 */
@RestController
@RequestMapping("transfer-receptions")
@Log4j2
public class TransferReceptionAPI {

	/** The answer of a store without transferreception.enabled=true. */
	static final String OFF = "Réception transfert is off on this store (transferreception.enabled=true turns it on).";

	private final TransferReceptionService service;
	private final TransferReceptionValidation validation;
	private final CurrentUserProvider currentUser;
	private final ApplicationModeService mode;

	public TransferReceptionAPI(TransferReceptionService service, TransferReceptionValidation validation,
			CurrentUserProvider currentUser, ApplicationModeService mode) {
		this.service = service;
		this.validation = validation;
		this.currentUser = currentUser;
		this.mode = mode;
	}

	/**
	 * The history: status (one of the four, any case), from and to (yyyy-MM-dd, the day opened, both included), each
	 * optional; page from 0, size 20 (at most 100). Each reception without its lines (lineCount and totals).
	 */
	@GetMapping
	public ResponseEntity<?> history(@RequestParam(required = false) String status,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
		return read(() -> ResponseEntity.ok(service.history(status, from, to, page, size)));
	}

	@GetMapping("/transfers")
	public ResponseEntity<?> transfers() {
		return read(() -> ResponseEntity.ok(service.transfersInTransit()));
	}

	@PostMapping
	public ResponseEntity<?> open(@RequestBody(required = false) OpenRequest body) {
		return write(() -> ResponseEntity.status(HttpStatus.CREATED)
				.body(service.open(body == null ? null : body.getTransferNo(), userName())));
	}

	@GetMapping("/{id}")
	public ResponseEntity<?> get(@PathVariable("id") Long id) {
		return read(() -> ResponseEntity.ok(service.get(id)));
	}

	/** The body's code only: any other field (a quantity) is not read. */
	@PostMapping("/{id}/scan")
	public ResponseEntity<?> scan(@PathVariable("id") Long id, @RequestBody(required = false) ScanRequest body) {
		return write(() -> ResponseEntity.ok(service.scan(id, body == null ? null : body.getCode(), userName())));
	}

	@PostMapping("/{id}/lines/{lineId}/reset")
	public ResponseEntity<?> reset(@PathVariable("id") Long id, @PathVariable("lineId") Long lineId) {
		return write(() -> ResponseEntity.ok(service.reset(id, lineId, userName())));
	}

	@PostMapping("/{id}/cancel")
	public ResponseEntity<?> cancel(@PathVariable("id") Long id) {
		return write(() -> ResponseEntity.ok(service.cancel(id, userName())));
	}

	/** No body: nothing of the client is read (the posting date is the store's date of today, set here). */
	@PostMapping("/{id}/validate")
	public ResponseEntity<?> validate(@PathVariable("id") Long id) {
		return write(() -> ResponseEntity.ok(validation.validate(id, userName())));
	}

	@PostMapping("/{id}/verify")
	public ResponseEntity<?> verify(@PathVariable("id") Long id) {
		return write(() -> ResponseEntity.ok(validation.verify(id, userName())));
	}

	// --- the module, the rights, the refusals ------------------------------------------------------------------------

	ResponseEntity<?> read(Supplier<ResponseEntity<?>> call) {
		return answer(ZZDataInitializer.TRANSFER_RECEPTIONS_READ_PERMISSION, call);
	}

	ResponseEntity<?> write(Supplier<ResponseEntity<?>> call) {
		return answer(ZZDataInitializer.TRANSFER_RECEPTIONS_WRITE_PERMISSION, call);
	}

	private ResponseEntity<?> answer(String permission, Supplier<ResponseEntity<?>> call) {
		if (!mode.isTransferReceptionEnabled()) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Collections.singletonMap("error", OFF));
		}
		if (!currentUser.currentUserHasPermission(permission)) {
			return refused(new TransferReceptionException(HttpStatus.FORBIDDEN, TransferReceptionException.FORBIDDEN,
					"Réception transfert needs the permission " + permission, "permission", permission));
		}
		try {
			return call.get();
		} catch (TransferReceptionException refusal) {
			return refused(refusal);
		} catch (RuntimeException e) {
			log.error("TransferReceptionAPI: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Collections.singletonMap("error", String.valueOf(e.getMessage())));
		}
	}

	private static ResponseEntity<?> refused(TransferReceptionException refusal) {
		return ResponseEntity.status(refusal.getStatus()).body(refusal.body());
	}

	private String userName() {
		String name = currentUser.getCurrentUserName();
		return name == null || name.trim().isEmpty() ? "System" : name;
	}

	/** POST / body. */
	@Data
	public static class OpenRequest {
		private String transferNo;
	}

	/** POST /{id}/scan body: the scanned code, nothing else. */
	@Data
	public static class ScanRequest {
		private String code;
	}
}
