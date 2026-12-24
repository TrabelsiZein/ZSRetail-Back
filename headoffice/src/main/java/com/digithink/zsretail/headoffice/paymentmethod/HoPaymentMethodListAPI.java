package com.digithink.zsretail.headoffice.paymentmethod;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.controller.AcceptedTicketAPI;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.service.PaymentMethodService.Refusal;

/**
 * 3.12.0 (ZEN): the list of payment methods a head office sends to its stores (the methods themselves: PaymentMethodAPI).
 * Reading: read:admin-headoffice-payment-methods; validating: write:admin-payment-methods. 403 {error, reason} without it.
 */
@RestController
@RequestMapping("admin/headoffice/payment-methods")
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoPaymentMethodListAPI {

	private final HoPaymentMethodLists lists;
	private final HoReceivedPaymentCodes received;
	private final CurrentUserProvider users;

	public HoPaymentMethodListAPI(HoPaymentMethodLists lists, HoReceivedPaymentCodes received, CurrentUserProvider users) {
		this.lists = lists;
		this.received = received;
		this.users = users;
	}

	/**
	 * {validated, validatedAt, validatedBy, version, changedAt, settings: {code: value}, missingCodes: [{code, name, payments,
	 * lastDate}]}: the codes of the tickets received that the list does not have.
	 */
	@GetMapping("/state")
	public ResponseEntity<?> state() {
		if (!users.currentUserHasPermission(AcceptedTicketAPI.HEAD_OFFICE_READ_PERMISSION) && !canWrite()) {
			return refused(HttpStatus.FORBIDDEN, new Refusal("FORBIDDEN", "The payment methods of the stores need the right "
					+ AcceptedTicketAPI.HEAD_OFFICE_READ_PERMISSION + "."));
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
				.map(PaymentMethodListDTO.Method::getCode).collect(Collectors.toList())));
		return ResponseEntity.ok(state);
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
