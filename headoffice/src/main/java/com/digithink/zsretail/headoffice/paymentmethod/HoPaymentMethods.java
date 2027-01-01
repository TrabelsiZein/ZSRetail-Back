package com.digithink.zsretail.headoffice.paymentmethod;

import java.util.ArrayList;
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
import com.digithink.zsretail.core.service.PaymentMethodHeadOffice;
import com.digithink.zsretail.core.service.PaymentMethodOldCodes;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.service.PaymentMethodService.Refusal;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 3.12.0 (ZEN): the payment methods of a head office, the same for all its stores (docs/modules/payment-methods-head-office
 * .md). The API and the rules are core's (PaymentMethodAPI, AcceptedTicketAPI); here, what a head office adds:
 * <ul>
 * <li>the cash and the return voucher are always active: a store cannot sell nor give a voucher without them;</li>
 * <li>once the list was validated, a method without a fixed type keeps its behaviour and is never deleted (a store may have sold
 * with it: the same code created again with another behaviour would be refused there). Switch it off, and create another.
 * Before the first validation no store received anything: they can be corrected and deleted;</li>
 * <li>a code changes once the user confirmed it: the ERP receives it, and the conventions follow in the same transaction;</li>
 * <li>3.14.0: the stores know a method without a fixed type by its code only, so the codes it had are kept ({@link
 * PaymentMethodOldCodes}) and travel with the list. Once the list was validated an old code is never another method's
 * (OLD_CODE); before, another method may take it and the first one loses it. The method itself may take it back;</li>
 * <li>the four settings of the cards travel with the list: General setup never creates, writes over nor deletes their rows (POST,
 * DELETE), their value changes on the card or by its PUT, which make a version and a line of history.</li>
 * </ul>
 * One order of locks for every change: the domain's sequence row first ({@link #write}, {@link #changing}), then the rows.
 */
@Service
@ConditionalOnInstallation(Installation.PAYMENT_METHOD)
public class HoPaymentMethods implements PaymentMethodHeadOffice, GeneralSetupChangeListener {

	private final PaymentMethodRepository methods;
	private final GeneralSetupRepository settings;
	private final HoPaymentMethodLists lists;
	private final HoPaymentMethodHistory history;
	private final ConventionMethodCodes conventions;
	private final CurrentUserProvider users;
	private final EntityManager entities;
	private final ObjectMapper mapper;
	private final StoreRepository stores;
	private final TransactionTemplate transaction;

	public HoPaymentMethods(PaymentMethodRepository methods, GeneralSetupRepository settings, HoPaymentMethodLists lists,
			HoPaymentMethodHistory history, ConventionMethodCodes conventions, CurrentUserProvider users, EntityManager entities,
			ObjectMapper mapper, StoreRepository stores, PlatformTransactionManager transactions) {
		this.stores = stores;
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
			checkNotAnOldCode(method);
			return;
		}
		// What the request read may be older than the lock: the code and the old codes are the row's as it is now
		PaymentMethod now = methods.findById(method.getId()).orElse(before);
		method.setOldCodes(now.getOldCodes());
		String code = now.getCode();
		if (method.getType() == null && addedMethodsLocked()
				&& PaymentMethodService.behaviour(before) != PaymentMethodService.behaviour(method)) {
			throw new Refusal("BEHAVIOUR_LOCKED", "The behaviour of the payment method " + code
					+ " cannot change at the head office. Create another payment method.");
		}
		if (code.equals(method.getCode())) {
			return;
		}
		checkNotAnOldCode(method);
		if (!codeChangeConfirmed) {
			throw new Refusal(CODE_CHANGE_UNCONFIRMED, "The code " + code + " becomes " + method.getCode()
					+ " in every store and for the ERP: confirm it.", codeChange(method, code));
		}
	}

	/**
	 * 3.14.0: once the list was validated, a code another method without a type had stays its own: a store may still know it by this
	 * code. The one a fixed method had is free: the stores find that method by its type.
	 */
	private void checkNotAnOldCode(PaymentMethod method) {
		if (!addedMethodsLocked()) {
			return;
		}
		methods.findAll().stream().filter(other -> other.getType() == null && !other.getId().equals(method.getId()))
				.filter(other -> PaymentMethodOldCodes.has(other, method.getCode())).findFirst().ifPresent(other -> {
					Map<String, String> details = new LinkedHashMap<>();
					details.put("code", method.getCode());
					details.put("name", other.getName());
					throw new Refusal("OLD_CODE", "The code " + method.getCode() + " was the one of the payment method "
							+ other.getName() + ": a store may still know it by this code.", details);
				});
	}

	/**
	 * What the user confirms: {oldCode, newCode, conventions: how many name the old code}; 3.14.0, only when there are some,
	 * olderStores: the stores that follow and do not know old codes (a method without a type: they make a second one), and
	 * ownStores: when a convention follows, the stores that manage their own methods: they keep the old code, so the conventions
	 * keep it beside the new one ({@link #write}).
	 */
	private Map<String, String> codeChange(PaymentMethod method, String code) {
		Map<String, String> details = new LinkedHashMap<>();
		int naming = conventions.naming(Collections.singletonList(code));
		details.put("oldCode", code);
		details.put("newCode", method.getCode());
		details.put("conventions", String.valueOf(naming));
		if (PaymentMethodOldCodes.same(code, method.getCode())) {
			return details; // another writing of the same code: every store finds it
		}
		List<Store> all = stores.findAll();
		String older = method.getType() != null ? "" : PaymentMethodStores.names(all, PaymentMethodStores::ignoresOldCodes);
		String own = naming == 0 ? "" : PaymentMethodStores.names(all, PaymentMethodStores::managesItsOwn);
		if (!older.isEmpty()) {
			details.put("olderStores", older);
		}
		if (!own.isEmpty()) {
			details.put("ownStores", own);
		}
		return details;
	}

	@Override
	public boolean addedMethodsLocked() {
		return lists.validated().isPresent();
	}

	@Override
	public Optional<Refusal> deletionRefusal(PaymentMethod method) {
		if (method.getType() == null && addedMethodsLocked()) {
			return Optional.of(new Refusal("DELETE_LOCKED", "The payment method " + method.getCode() + " cannot be deleted any"
					+ " more: the list was validated and the stores may have it. Switch it off instead."));
		}
		return Optional.empty();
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
			Map<String, String> followedCodes = new LinkedHashMap<>(keepOldCodes(before, after));
			followedCodes.putAll(renamed);
			String user = users.getCurrentUserName();
			// The stores that manage their own methods keep the old code: a convention accepts the method there by it only
			boolean oldKept = !followedCodes.isEmpty() && stores.findAll().stream().anyMatch(PaymentMethodStores::managesItsOwn);
			int followed = conventions.follow(followedCodes, after.values(), user, oldKept);
			history.compared(user, listBefore, lists.content(), renamed);
			lists.publish();
			return renamed.isEmpty() ? answer : withConventions(answer, followed);
		});
	}

	/**
	 * 3.14.0: a method whose code changed keeps the one it had, the last one; the code it takes back is no old code any more, nor
	 * one that another method took (the one of a method without a type before the validation only: after it,
	 * {@link #checkNotAnOldCode}). A fixed method's are for this head office only, never sent. Returns the old codes another method
	 * took, each with the present code of the method that had it: a convention that kept one meant that method.
	 */
	private Map<String, String> keepOldCodes(Map<Long, String> before, Map<Long, String> after) {
		Map<String, String> taken = new LinkedHashMap<>();
		if (before.equals(after)) {
			return taken;
		}
		for (PaymentMethod method : methods.findAll()) {
			List<String> stored = PaymentMethodOldCodes.of(method);
			List<String> kept = new ArrayList<>(stored);
			String was = before.get(method.getId());
			if (was != null && !was.equals(method.getCode())) {
				kept.removeIf(old -> PaymentMethodOldCodes.same(old, was));
				kept.add(was);
			}
			for (String old : new ArrayList<>(kept)) {
				if (after.values().stream().anyMatch(code -> PaymentMethodOldCodes.same(old, code))) {
					kept.remove(old);
					if (!PaymentMethodOldCodes.same(old, method.getCode())) {
						taken.put(old, method.getCode());
					}
				}
			}
			if (!kept.equals(stored)) {
				PaymentMethodOldCodes.set(method, kept);
				methods.save(method);
			}
		}
		entities.flush();
		return taken;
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
