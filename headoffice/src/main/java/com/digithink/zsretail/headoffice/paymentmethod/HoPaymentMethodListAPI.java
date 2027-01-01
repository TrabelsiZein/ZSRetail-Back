package com.digithink.zsretail.headoffice.paymentmethod;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.controller.AcceptedTicketAPI;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.service.PaymentMethodService.Refusal;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.ChangeFilter;

/**
 * 3.12.0 (ZEN): the list of payment methods a head office sends to its stores (the methods themselves: PaymentMethodAPI).
 * Reading: read:admin-headoffice-payment-methods; validating: write:admin-payment-methods. 403 {error, reason} without it.
 */
@RestController
@RequestMapping("admin/headoffice/payment-methods")
@ConditionalOnInstallation(Installation.PAYMENT_METHOD)
public class HoPaymentMethodListAPI {

	/** The Stores page's right. */
	static final String STORES_PERMISSION = "read:admin-headoffice-stores";

	private final HoPaymentMethodLists lists;
	private final HoReceivedPaymentCodes received;
	private final CurrentUserProvider users;
	private final StoreRepository stores;
	private final HoPaymentMethodHistory history;

	public HoPaymentMethodListAPI(HoPaymentMethodLists lists, HoReceivedPaymentCodes received, CurrentUserProvider users,
			StoreRepository stores, HoPaymentMethodHistory history) {
		this.history = history;
		this.stores = stores;
		this.lists = lists;
		this.received = received;
		this.users = users;
	}

	/**
	 * {validated, validatedAt, validatedBy, version, changedAt, settings: {code: value}, missingCodes: [{code, name, payments,
	 * lastDate}]}: the codes of the tickets received that the list does not have (3.14.0: an old code of a method is in the list).
	 * 3.14.0, {@code switchedOff}, the same rows, before the validation only: the methods the list has switched off and the stores
	 * use; their stores will switch them off as well. After the review, {@code storeCodes}: [{storeId,
	 * store, storeName, type, name, storeCode, headOfficeCode, state, changedAt, active}], the fixed methods (cash, card, cheque...) whose
	 * code a store that follows will take from the list (WILL_CHANGE) or took (CHANGED): the code that store sends to the ERP at
	 * each closing; and {@code storesNotTelling}: the stores that follow and did not tell their codes yet. A missing code that is
	 * a {@code storeCode} is not switched off at that store: its row is renamed.
	 */
	@GetMapping("/state")
	public ResponseEntity<?> state() {
		if (!canRead()) {
			return noRead();
		}
		PaymentMethodListDTO content = lists.content();
		Map<String, Object> state = new LinkedHashMap<>();
		state.put("validated", false);
		lists.validated().ifPresent(row -> {
			state.put("validated", true);
			state.put("validatedAt", row.getValidatedAt());
			state.put("validatedBy", row.getValidatedBy());
			state.put("version", row.getVersion());
			state.put("changedAt", row.getChangedAt());
		});
		state.put("settings", content.getSettings());
		state.put("missingCodes", received.missingFrom(content.getMethods().stream()
				.flatMap(HoReceivedPaymentCodes::codesOf).collect(Collectors.toList())));
		state.put("switchedOff", Boolean.TRUE.equals(state.get("validated")) ? Collections.emptyList()
				: received.usedAmong(content.getMethods().stream().filter(method -> !method.isActive()).collect(Collectors.toList())));
		StorePaymentMethodCodes.View codes = StorePaymentMethodCodes.view(stores.findAll(), content);
		state.put("storeCodes", codes.getRows());
		state.put("storesNotTelling", codes.getNotTelling());
		return ResponseEntity.ok(state);
	}

	/**
	 * For the Stores page: [{storeId, code, state, reason, details}], every store. No question to the stores: what their
	 * heartbeats told.
	 */
	@GetMapping("/stores")
	public ResponseEntity<?> stores() {
		if (!users.currentUserHasPermission(STORES_PERMISSION) && !canRead()) {
			return refused(HttpStatus.FORBIDDEN, new Refusal("FORBIDDEN", "The state of the stores needs the right "
					+ STORES_PERMISSION + "."));
		}
		String version = lists.version();
		return ResponseEntity.ok(stores.findAll().stream().sorted(Comparator.comparing(Store::getCode))
				.map(store -> StorePaymentMethodsState.of(store, version)).collect(Collectors.toList()));
	}

	/** Who changed what and when, the last change first; the address's from, to, action, by, text filter it (ChangeFilter;
	 * HoPaymentMethodHistory#page). */
	@GetMapping("/history")
	public ResponseEntity<?> history(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size, ChangeFilter filter) {
		return canRead() ? ResponseEntity.ok(history.page(filter, page, size)) : noRead();
	}

	/** The same without a filter. */
	public ResponseEntity<?> history(int page, int size) {
		return history(page, size, new ChangeFilter());
	}

	/** The list is ready: the stores may receive it. 409 REQUIRED_METHOD without an active cash and return voucher. */
	@PostMapping("/validate")
	public ResponseEntity<?> validate() {
		if (!canWrite()) {
			return refused(HttpStatus.FORBIDDEN, new Refusal("FORBIDDEN", "Validating the payment methods needs the right "
					+ PaymentMethodService.WRITE_PERMISSION + "."));
		}
		try {
			lists.validate(users.getCurrentUserName());
		} catch (Refusal refusal) {
			return refused(HttpStatus.CONFLICT, refusal);
		}
		return state();
	}

	private boolean canRead() {
		return users.currentUserHasPermission(AcceptedTicketAPI.HEAD_OFFICE_READ_PERMISSION) || canWrite();
	}

	private static ResponseEntity<?> noRead() {
		return refused(HttpStatus.FORBIDDEN, new Refusal("FORBIDDEN", "The payment methods of the stores need the right "
				+ AcceptedTicketAPI.HEAD_OFFICE_READ_PERMISSION + "."));
	}

	private boolean canWrite() {
		return users.currentUserHasPermission(PaymentMethodService.WRITE_PERMISSION);
	}

	private static ResponseEntity<?> refused(HttpStatus status, Refusal refusal) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", refusal.getMessage());
		body.put("reason", refusal.getReason());
		if (!refusal.getDetails().isEmpty()) {
			body.put("details", refusal.getDetails());
		}
		return ResponseEntity.status(status).body(body);
	}
}
