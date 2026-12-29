package com.digithink.zsretail.store.holink.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.storesetting.StoreSettingCatalogue;
import com.digithink.zsretail.core.storesetting.StoreSettingRefusal;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.DownRecordRepository;
import com.digithink.zsretail.store.posmachine.DrawerOwner;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.posmachine.repository.PosMachineRepository;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 3.12.0 (ZEN): the store side of the settings a head office sends (docs/modules/store-settings.md). Each setting in its own
 * transaction, by the path of the General setup page ({@link GeneralSetupService#updateFromHeadOffice}): one refused does not stop
 * the others. The rest is {@link SentValuesDownHandler}'s.
 * <p>
 * 3.13.0, the three rules of the drawer (StoreSettingCatalogue.SESSION_RULES): in the order one needs the other; a value refused only
 * because a session is open is kept and tried again at each heartbeat ({@link #retry}) until no session is open. One that needs
 * another which waits, waits with it. The drawer is given to the POS machine only in a store that has one, registered and active:
 * nobody there would be able to open a session.
 * <p>
 * Active only once the head office said, in a heartbeat answer, that it sends settings ({@link #announced}).
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
public class StoreSettingsDownHandler extends SentValuesDownHandler {

	private static final Logger log = LoggerFactory.getLogger(StoreSettingsDownHandler.class);

	/** The refusals of a rule only because a session is open (CashDrawerSettingCheck, CashierChangeSettingCheck). */
	private static final Set<String> SESSION_REFUSALS = new HashSet<>(Arrays.asList("CASH_DRAWER_OWNER_SESSIONS_OPEN",
			"CASHIER_CHANGE_SESSIONS_OPEN", "CASHIER_CHANGE_COUNT_SESSIONS_OPEN"));
	/** The refusals of a rule because of another one, and which. */
	private static final Map<String, String> NEEDS = new HashMap<>();
	static {
		NEEDS.put("CASHIER_CHANGE_NEEDS_POS_MACHINE", AppConfigAPI.CASH_DRAWER_OWNER);
		NEEDS.put("CASH_DRAWER_OWNER_CASHIER_CHANGE_ON", AppConfigAPI.CASHIER_CHANGE);
	}
	/** The drawer to the POS machine where none is registered and active. */
	static final String NO_POS_MACHINE = "CASH_DRAWER_OWNER_NO_POS_MACHINE";

	private final PosMachineRepository posMachines;
	private final GeneralSetupService settings;
	private final GeneralSetupRepository rows;

	public StoreSettingsDownHandler(GeneralSetupService settings, GeneralSetupRepository rows, DownRecordLog records,
			DownRecordRepository recordRows, DownCursorRepository cursors, PlatformTransactionManager transactions,
			PosMachineRepository posMachines) {
		super(records, recordRows, cursors, transactions);
		this.settings = settings;
		this.rows = rows;
		this.posMachines = posMachines;
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.STORE_SETTINGS;
	}

	@Override
	boolean known(String code) {
		return StoreSettingCatalogue.find(code).isPresent();
	}

	@Override
	Map<String, String> values() {
		Map<String, String> values = new TreeMap<>();
		for (GeneralSetup row : rows.findAll()) {
			if (known(row.getCode())) {
				values.put(row.getCode(), row.getValeur() == null ? "" : row.getValeur());
			}
		}
		return values;
	}

	/** Throws at the end when one could not be written (the database): the page is pulled again, the others are not done twice. */
	@Override
	public synchronized DownApplyResult apply(List<JsonNode> page, List<String> removed) {
		DownApplyResult result = DownApplyResult.none();
		List<StoreSettingDTO> received = new ArrayList<>();
		List<StoreSettingDTO> rules = new ArrayList<>();
		for (JsonNode record : page) {
			StoreSettingDTO one = read(record);
			(StoreSettingCatalogue.SESSION_RULES.contains(one.getCode()) ? rules : received).add(one);
		}
		RuntimeException technical = each(received, false, result);
		if (!rules.isEmpty()) {
			RuntimeException ofRules = each(withTheOthers(rules), true, result);
			technical = ofRules == null ? technical : ofRules;
		}
		if (technical != null) {
			throw technical;
		}
		return result;
	}

	/** The rules that wait, once no session is open: after each pull, and at each heartbeat without one. Nothing waits: three rows read. */
	@Override
	public synchronized DownApplyResult retry() {
		DownApplyResult result = DownApplyResult.none();
		List<StoreSettingDTO> waiting = last(StoreSettingCatalogue.SESSION_RULES);
		waiting.removeIf(one -> !waits(one.getCode()));
		if (!waiting.isEmpty()) {
			each(inOrder(waiting), true, result); // a technical failure: told, tried again at the next heartbeat
		}
		return result;
	}

	private boolean waits(String code) {
		return HeadOfficeHeartbeatDTO.StoreSettings.SESSION_OPEN.equals(reasonOf(code));
	}

	/**
	 * The rules received with the ones received before that wait or were refused because of another rule: sent together at the
	 * head office, they may arrive in two heartbeats.
	 */
	private List<StoreSettingDTO> withTheOthers(List<StoreSettingDTO> received) {
		List<StoreSettingDTO> all = new ArrayList<>(received);
		for (StoreSettingDTO before : last(StoreSettingCatalogue.SESSION_RULES)) {
			if (received.stream().noneMatch(one -> one.getCode().equals(before.getCode()))
					&& (waits(before.getCode()) || NEEDS.containsKey(String.valueOf(reasonOf(before.getCode()))))) {
				all.add(before);
			}
		}
		return inOrder(all);
	}

	/** The drawer, then the change of cashier that needs it, then its count; to the cashier: the change of cashier off first. */
	private static List<StoreSettingDTO> inOrder(List<StoreSettingDTO> rules) {
		boolean backToCashier = rules.stream().anyMatch(one -> AppConfigAPI.CASH_DRAWER_OWNER.equals(one.getCode())
				&& DrawerOwner.of(one.getValue()) == DrawerOwner.CASHIER);
		List<String> order = backToCashier ? Arrays.asList(AppConfigAPI.CASHIER_CHANGE, AppConfigAPI.CASH_DRAWER_OWNER,
				AppConfigAPI.CASHIER_CHANGE_COUNT) : StoreSettingCatalogue.SESSION_RULES;
		List<StoreSettingDTO> sorted = new ArrayList<>(rules);
		sorted.sort(java.util.Comparator.comparingInt(one -> order.indexOf(one.getCode())));
		return sorted;
	}

	/** Each one in its transaction; the last technical failure, null without one. */
	private RuntimeException each(List<StoreSettingDTO> received, boolean rules, DownApplyResult result) {
		RuntimeException technical = null;
		for (StoreSettingDTO one : received) {
			String code = one.getCode();
			try {
				one(one, rules, result);
				failed.remove(code);
			} catch (RuntimeException e) {
				if (failed(code)) { // once while it stays
					log.error("Head office link: the setting {} of the head office could not be written; tried again at each"
							+ " heartbeat", code, e);
				}
				technical = e;
			}
		}
		return technical;
	}

	private void one(StoreSettingDTO received, boolean rule, DownApplyResult result) {
		String code = received.getCode();
		try {
			Boolean changed = transactions.execute(status -> applied(received, rule));
			if (Boolean.TRUE.equals(changed)) {
				log.info("Head office link: the setting {} is now '{}', sent by the head office", code, received.getValue());
				result.addApplied();
			} else {
				result.addUnchanged();
			}
		} catch (Refused e) {
			if (rule && waitsFor(e.cause)) {
				if (!waits(code) || !handled(received)) { // written and said once, not at each heartbeat
					transactions.executeWithoutResult(status -> trackWaiting(received, told(received)));
					log.info("Head office link: the setting {} = '{}' of the head office waits until no session is open ({})", code,
							received.getValue(), e.getMessage());
				}
				result.addWaiting(code, e.getMessage());
				return;
			}
			transactions.executeWithoutResult(status -> track(received, told(received), e.cause));
			log.warn("Head office link: the setting {} = '{}' of the head office refused, the store keeps its own ({})", code,
					received.getValue(), e.getMessage());
			result.addError(code, e.getMessage());
		}
	}

	/** Only an open session refuses it, or a rule that waits itself. */
	private boolean waitsFor(IllegalStateException refusal) {
		String reason = refusal instanceof CodedRefusal ? ((CodedRefusal) refusal).getCode() : "";
		return SESSION_REFUSALS.contains(reason) || (NEEDS.containsKey(reason) && waits(NEEDS.get(reason)));
	}

	private static String told(StoreSettingDTO received) {
		return received.getValue() == null ? "" : received.getValue().trim();
	}

	/** Whether the store's value changed. {@link Refused}: nothing written. */
	private boolean applied(StoreSettingDTO received, boolean rule) {
		String code = received.getCode();
		if (handled(received) && !(rule && (waits(code) || NEEDS.containsKey(String.valueOf(reasonOf(code)))))) {
			return false;
		}
		try {
			String value = StoreSettingCatalogue.checked(code, received.getValue());
			GeneralSetup row = settings.findByCode(code);
			if (row == null) {
				throw new StoreSettingRefusal(StoreSettingRefusal.SETTING_ABSENT, "This store has no setting " + code
						+ " (its function is off in the store's file).", "setting", code);
			}
			track(received, told(received), null);
			if (StoreSettingCatalogue.same(code, row.getValeur(), value)) {
				return false;
			}
			if (AppConfigAPI.CASH_DRAWER_OWNER.equals(code) && DrawerOwner.of(value) == DrawerOwner.POS_MACHINE
					&& !posMachines.existsByActiveTrue()) {
				throw new DrawerRuleException(NO_POS_MACHINE, "The cash drawer cannot be given to the POS machine: this store has no"
						+ " registered, active POS machine, no session could open.");
			}
			settings.updateFromHeadOffice(code, value);
			return true;
		} catch (IllegalStateException e) { // the refusal of a check, as the General setup page answers it
			throw new Refused(e);
		} catch (RuntimeException e) {
			throw e;
		} catch (Exception e) {
			throw new IllegalArgumentException(e);
		}
	}

	/** Undoes the setting's transaction. */
	private static final class Refused extends RuntimeException {
		private static final long serialVersionUID = 1L;

		private final IllegalStateException cause;

		Refused(IllegalStateException cause) {
			super(cause.getMessage(), cause);
			this.cause = cause;
		}
	}
}
