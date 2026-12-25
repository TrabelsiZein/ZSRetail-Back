package com.digithink.zsretail.core.controller;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;

import javax.servlet.http.HttpServletRequest;

import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.PaymentMethodHeadOffice;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.service.PaymentMethodService.Refusal;

import lombok.SneakyThrows;

/**
 * The payment methods: the generic CRUD. Reading stays open to a logged user (the till, the closing, the payment change
 * read the list). 3.2.0, step 2: POST, PUT and DELETE need the right write:admin-payment-methods (403), and go through
 * PaymentMethodService's rules: a refused method answers 400 (a refused deletion 409) with {error, reason}, before
 * anything is written. 3.12.0: 409 HEAD_OFFICE_DECIDES for every write on a store whose payment methods are the head
 * office's; on a head office the rules and the transaction of PaymentMethodHeadOffice (409 CODE_CHANGE_UNCONFIRMED until
 * ?confirmCodeChange=true; 409 DELETE_LOCKED for a method without a fixed type once the list was validated).
 * A head office without paymentmethod.enabled=true has no such API (404).
 */
@RestController
@ConditionalOnInstallation(Installation.PAYMENT_METHOD_PAGES)
@RequestMapping("payment-method")
public class PaymentMethodAPI extends _CrudController<PaymentMethod, Long, PaymentMethodService> {

	@Autowired
	private CurrentUserProvider currentUserProvider;

	@Autowired
	private ApplicationModeService modes;

	/** 3.12.0: the rules and the transaction of a head office; null on a store. */
	@Autowired(required = false)
	private PaymentMethodHeadOffice headOffice;

	@Autowired(required = false)
	private HttpServletRequest request;

	/** 3.4.0, event log step 9: a payment method created, changed (before → after) or deleted. */
	@Autowired(required = false)
	private com.digithink.zsretail.core.eventlog.service.AdminEvents adminEvents;

	@Override
	@PostMapping
	public ResponseEntity<?> create(@RequestBody PaymentMethod entity) {
		if (!canWrite()) {
			return forbidden();
		}
		if (modes.isPaymentMethodsOwnedByHeadOffice()) {
			return headOfficeDecides();
		}
		try {
			service.prepareCreate(entity);
		} catch (Refusal refusal) {
			return refused(HttpStatus.BAD_REQUEST, refusal);
		}
		ResponseEntity<?> answer = write(headOffice, () -> {
			Optional<ResponseEntity<?>> refusal = headOfficeRefusal(entity, null);
			return refusal.isPresent() ? refusal.get() : super.create(entity);
		});
		if (adminEvents != null && answer.getStatusCode().is2xxSuccessful() && answer.getBody() instanceof PaymentMethod) {
			adminEvents.paymentMethodSaved(null, (PaymentMethod) answer.getBody());
		}
		return answer;
	}

	@Override
	@PutMapping("/{id}")
	public ResponseEntity<?> update(@PathVariable Long id, @RequestBody PaymentMethod entity) {
		if (!canWrite()) {
			return forbidden();
		}
		if (modes.isPaymentMethodsOwnedByHeadOffice()) {
			return headOfficeDecides();
		}
		Optional<PaymentMethod> stored = service.findById(id);
		if (!stored.isPresent()) {
			return ResponseEntity.notFound().build();
		}
		java.util.Map<String, String> before = com.digithink.zsretail.core.eventlog.service.AdminEvents.describe(stored.get()); // 3.4.0: before prepareUpdate copies onto it
		PaymentMethod asItWas = new PaymentMethod();
		BeanUtils.copyProperties(stored.get(), asItWas);
		try {
			service.prepareUpdate(stored.get(), entity);
		} catch (Refusal refusal) {
			return refused(HttpStatus.BAD_REQUEST, refusal);
		}
		ResponseEntity<?> answer = write(headOffice, () -> {
			Optional<ResponseEntity<?>> refusal = headOfficeRefusal(stored.get(), asItWas);
			return refusal.isPresent() ? refusal.get() : super.update(id, stored.get());
		});
		if (adminEvents != null && answer.getStatusCode().is2xxSuccessful() && answer.getBody() instanceof PaymentMethod) {
			adminEvents.paymentMethodSaved(before, (PaymentMethod) answer.getBody());
		}
		return answer;
	}

	@Override
	@DeleteMapping("/{id}")
	public ResponseEntity<?> deleteById(@PathVariable Long id) {
		if (!canWrite()) {
			return forbidden();
		}
		if (modes.isPaymentMethodsOwnedByHeadOffice()) {
			return headOfficeDecides();
		}
		Optional<PaymentMethod> stored = service.findById(id);
		if (!stored.isPresent()) {
			return ResponseEntity.notFound().build();
		}
		// 3.12.0: a head office's own reason first (DELETE_LOCKED: nothing the user deletes before would help), in its transaction
		ResponseEntity<?> answer = write(headOffice, () -> {
			Optional<Refusal> refusal = headOffice == null ? Optional.empty() : headOffice.deletionRefusal(stored.get());
			if (!refusal.isPresent()) {
				refusal = service.deletionRefusal(stored.get());
			}
			return refusal.isPresent() ? refused(HttpStatus.CONFLICT, refusal.get()) : super.deleteById(id);
		});
		if (adminEvents != null && answer.getStatusCode().is2xxSuccessful()) {
			adminEvents.paymentMethodDeleted(stored.get());
		}
		return answer;
	}

	/** Step 3: the behaviour of this method cannot change (the dialog greys its choice); a logged user. */
	@GetMapping("/{id}/behaviour-locked")
	public ResponseEntity<?> behaviourLocked(@PathVariable Long id) {
		Optional<PaymentMethod> stored = service.findById(id);
		if (!stored.isPresent()) {
			return ResponseEntity.notFound().build();
		}
		// 3.12.0: always at a head office whose list was validated, the stores know the method as it was then
		return ResponseEntity.ok(Collections.singletonMap("locked",
				(headOffice != null && headOffice.addedMethodsLocked()) || service.behaviourLocked(stored.get())));
	}

	/** Step 3b: the General setup rows shown on the method's card (empty for most methods); a logged user. */
	@GetMapping("/{id}/settings")
	public ResponseEntity<?> settings(@PathVariable Long id) {
		Optional<PaymentMethod> stored = service.findById(id);
		if (!stored.isPresent()) {
			return ResponseEntity.notFound().build();
		}
		return ResponseEntity.ok(service.settingsOf(stored.get()));
	}

	/**
	 * Step 3b: the card's settings saved, {code: value}: the right write:admin-payment-methods (not General setup's), the
	 * keys of the method's type only, the rules of General setup (PaymentMethodService.saveSettings); 400 when refused.
	 */
	@PutMapping("/{id}/settings")
	public ResponseEntity<?> saveSettings(@PathVariable Long id, @RequestBody Map<String, String> values)
			throws Exception {
		if (!canWrite()) {
			return forbidden();
		}
		if (modes.isPaymentMethodsOwnedByHeadOffice()) {
			return headOfficeDecides();
		}
		Optional<PaymentMethod> stored = service.findById(id);
		if (!stored.isPresent()) {
			return ResponseEntity.notFound().build();
		}
		return write(headOffice, () -> {
			try {
				service.saveSettings(stored.get(), values);
			} catch (Refusal refusal) {
				return refused(HttpStatus.BAD_REQUEST, refusal);
			} catch (IllegalStateException readOnlyOrChecked) {
				return refused(HttpStatus.BAD_REQUEST, new Refusal("SETTING_INVALID", readOnlyOrChecked.getMessage()));
			}
			return ResponseEntity.ok(service.settingsOf(stored.get()));
		});
	}

	/** 3.12.0: the head office's rules on a method before it is saved, inside its transaction; empty on a store. */
	private Optional<ResponseEntity<?>> headOfficeRefusal(PaymentMethod method, PaymentMethod before) {
		if (headOffice == null) {
			return Optional.empty();
		}
		try {
			headOffice.check(method, before, codeChangeConfirmed());
			return Optional.empty();
		} catch (Refusal refusal) {
			return Optional.of(refused(PaymentMethodHeadOffice.CODE_CHANGE_UNCONFIRMED.equals(refusal.getReason())
					? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST, refusal));
		}
	}

	/** 3.12.0, a head office: ?confirmCodeChange=true, the user confirmed the new code of a method. */
	private boolean codeChangeConfirmed() {
		return request != null && "true".equalsIgnoreCase(request.getParameter("confirmCodeChange"));
	}

	/** 3.12.0: a write as before on a store; on a head office in its transaction, with what follows from it. */
	static ResponseEntity<?> write(PaymentMethodHeadOffice headOffice, Callable<ResponseEntity<?>> change) {
		if (headOffice == null) {
			return call(change);
		}
		return headOffice.write(() -> call(change));
	}

	/** The checked exceptions of the services thrown as they are, as before. */
	@SneakyThrows
	private static ResponseEntity<?> call(Callable<ResponseEntity<?>> change) {
		return change.call();
	}

	private boolean canWrite() {
		return currentUserProvider.currentUserHasPermission(PaymentMethodService.WRITE_PERMISSION);
	}

	private static ResponseEntity<?> forbidden() {
		return refused(HttpStatus.FORBIDDEN, new Refusal("FORBIDDEN",
				"Changing the payment methods needs the right " + PaymentMethodService.WRITE_PERMISSION + "."));
	}

	/** 3.12.0: a store whose payment methods are its head office's, whatever the user's rights. */
	static ResponseEntity<?> headOfficeDecides() {
		return refused(HttpStatus.CONFLICT, new Refusal("HEAD_OFFICE_DECIDES",
				"The payment methods are managed by the head office: on this store they can only be consulted."));
	}

	static ResponseEntity<?> refused(HttpStatus status, Refusal refusal) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", refusal.getMessage());
		body.put("reason", refusal.getReason());
		if (!refusal.getDetails().isEmpty()) {
			body.put("details", refusal.getDetails());
		}
		return ResponseEntity.status(status).body(body);
	}
}
