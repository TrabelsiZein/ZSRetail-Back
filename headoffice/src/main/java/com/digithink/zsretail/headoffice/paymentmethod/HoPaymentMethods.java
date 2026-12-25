package com.digithink.zsretail.headoffice.paymentmethod;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import javax.persistence.EntityManager;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.service.ConventionMethodCodes;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.GeneralSetupChangeListener;
import com.digithink.zsretail.core.service.GeneralSetupRowCheck;
import com.digithink.zsretail.core.service.PaymentMethodHeadOffice;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.service.PaymentMethodSettingRefusal;
import com.digithink.zsretail.core.service.PaymentMethodService.Refusal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 3.12.0 (ZEN): the payment methods of a head office, the same for all its stores (docs/modules/payment-methods-head-office
 * .md). The API and the rules are core's (PaymentMethodAPI, AcceptedTicketAPI); here, what a head office adds:
 * <ul>
 * <li>the cash and the return voucher are always active: a store cannot sell nor give a voucher without them;</li>
 * <li>once the list was validated, a method without a fixed type is known by its code in the stores: its code and its
 * behaviour never change and it is never deleted (a store may have sold with it: the same code created again with another
 * behaviour would be refused there). Switch it off, and create another. Before the first validation no store received
 * anything: they can be corrected and deleted;</li>
 * <li>a code that may change changes once the user confirmed it: the ERP receives it, and the conventions follow in the same
 * transaction;</li>
 * <li>the four settings of the cards travel with the list: General setup never creates, writes over nor deletes their rows (POST,
 * DELETE), their value changes on the card or by its PUT, which make a version and a line of history.</li>
 * </ul>
 * One order of locks for every change: the domain's sequence row first ({@link #write}, {@link #changing}), then the rows.
 */
@Service
@ConditionalOnInstallation(Installation.PAYMENT_METHOD)
public class HoPaymentMethods implements PaymentMethodHeadOffice, GeneralSetupChangeListener, GeneralSetupRowCheck {

	private final PaymentMethodRepository methods;
	private final GeneralSetupRepository settings;
	private final HoPaymentMethodLists lists;
	private final HoPaymentMethodHistory history;
	private final ConventionMethodCodes conventions;
	private final CurrentUserProvider users;
	private final EntityManager entities;
	private final ObjectMapper mapper;
	private final TransactionTemplate transaction;

	public HoPaymentMethods(PaymentMethodRepository methods, GeneralSetupRepository settings, HoPaymentMethodLists lists,
			HoPaymentMethodHistory history, ConventionMethodCodes conventions, CurrentUserProvider users, EntityManager entities,
			ObjectMapper mapper, PlatformTransactionManager transactions) {
		this.history = history;
		this.methods = methods;
		this.settings = settings;
		this.lists = lists;
		this.conventions = conventions;
		this.users = users;
		this.entities = entities;
		this.mapper = mapper;
		this.transaction = new TransactionTemplate(transactions);
	}

	// ─── The rules ───────────────────────────────────────────────────

	@Override
	public void check(PaymentMethod method, PaymentMethod before, boolean codeChangeConfirmed) {
		if (alwaysActive(method.getType()) && !Boolean.TRUE.equals(method.getActive())) {
			throw new Refusal("ALWAYS_ACTIVE", "The payment method " + method.getCode() + " cannot be switched off at the head"
					+ " office: every store needs the cash and the return voucher.");
		}
		if (before == null) {
			return;
		}
		boolean codeChanged = !before.getCode().equals(method.getCode());
		if (method.getType() == null && addedMethodsLocked()) {
			if (codeChanged) {
				throw new Refusal("CODE_LOCKED", "The code " + before.getCode() + " cannot change: the stores know the payment"
						+ " method by it. Create another payment method.");
			}
			if (PaymentMethodService.behaviour(before) != PaymentMethodService.behaviour(method)) {
				throw new Refusal("BEHAVIOUR_LOCKED", "The behaviour of the payment method " + before.getCode()
						+ " cannot change at the head office. Create another payment method.");
			}
		}
		if (codeChanged && !codeChangeConfirmed) {
			Map<String, String> details = new LinkedHashMap<>();
			details.put("oldCode", before.getCode());
			details.put("newCode", method.getCode());
			details.put("conventions", String.valueOf(conventions.naming(Collections.singletonList(before.getCode()))));
			throw new Refusal(CODE_CHANGE_UNCONFIRMED, "The code " + before.getCode() + " becomes " + method.getCode()
					+ " in every store and for the ERP: confirm it.", details);
		}
	}

	@Override
	public boolean addedMethodsLocked() {
		return lists.validated().isPresent();
	}

	@Override
	public Optional<Refusal> deletionRefusal(PaymentMethod method) {
		if (method.getType() == null && addedMethodsLocked()) {
			return Optional.of(new Refusal("DELETE_LOCKED", "The payment method " + method.getCode() + " cannot be deleted any"
					+ " more: the list was validated and the stores know it by its code. Switch it off instead."));
		}
		return Optional.empty();
	}

	/** POST and DELETE /general-setup: the rows of the four settings stay as they are, whatever the user. */
	@Override
	public void checkRow(Long id, String code) {
		PaymentMethodSettingRefusal.settingOfRow(settings, id, code).ifPresent(setting -> {
			throw PaymentMethodSettingRefusal.rowAtHeadOffice(setting);
		});
	}

	static boolean alwaysActive(PaymentMethodType type) {
		return type == PaymentMethodType.CLIENT_ESPECES || type == PaymentMethodType.RETURN_VOUCHER;
	}

	// ─── The writes ──────────────────────────────────────────────────

	/** One change at a time: the domain's sequence row is locked first, so what is read after it is the last list. */
	@Override
	public ResponseEntity<?> write(Supplier<ResponseEntity<?>> change) {
		return transaction.execute(status -> {
			entities.clear(); // what the request read before (the method it changes included) is not the list as stored
			lists.lock();
			Map<Long, String> before = codes();
			PaymentMethodListDTO listBefore = lists.content();
			ResponseEntity<?> answer = change.get();
			if (!answer.getStatusCode().is2xxSuccessful()) {
				status.setRollbackOnly();
				return answer;
			}
			entities.flush();
			Map<Long, String> after = codes();
			Map<String, String> renamed = new LinkedHashMap<>();
			before.forEach((id, code) -> {
				if (after.containsKey(id) && !after.get(id).equals(code)) {
					renamed.put(code, after.get(id));
				}
			});
			String user = users.getCurrentUserName();
			int followed = conventions.follow(renamed, after.values(), user);
			history.compared(user, listBefore, lists.content(), renamed);
			lists.publish();
			return renamed.isEmpty() ? answer : withConventions(answer, followed);
		});
	}

	/**
	 * A setting of the cards is about to be saved by General setup: the same lock as {@link #write}, and before the row is
	 * written as there. Otherwise this save (the row, then the lock) and a save of a method (the lock, then the settings read)
	 * could wait for each other.
	 */
	@Override
	public void changing(String code) {
		if (PaymentMethodService.settingCodes().contains(code)) {
			lists.lock();
		}
	}

	/** A setting of the cards changed, on its card or in General setup: in the same transaction, the list has a new version. */
	@Override
	public void changed(String code, String oldValue, String newValue) {
		if (PaymentMethodService.settingCodes().contains(code)) {
			lists.lock();
			entities.flush();
			history.setting(users.getCurrentUserName(), code, oldValue, newValue);
			lists.publish();
		}
	}

	private Map<Long, String> codes() {
		List<PaymentMethod> all = methods.findAll();
		Map<Long, String> codes = new LinkedHashMap<>();
		all.forEach(method -> codes.put(method.getId(), method.getCode()));
		return codes;
	}

	/** The saved method with "conventionsChanged": how many conventions followed its new code. */
	private ResponseEntity<?> withConventions(ResponseEntity<?> answer, int followed) {
		ObjectNode body = mapper.valueToTree(answer.getBody());
		body.put("conventionsChanged", followed);
		return ResponseEntity.status(answer.getStatusCode()).body(body);
	}
}
