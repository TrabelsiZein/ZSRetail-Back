package com.digithink.zsretail.store.cashmovement.service;

import java.util.Arrays;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.erp.api.GeneralSetupValueCheck;
import com.digithink.zsretail.store.cashmovement.CashMovementException;
import com.digithink.zsretail.store.cashmovement.model.CashMovementType;

/**
 * 3.9.1: what a store asks of a PRELEVEMENT recorded at the till, from two General setup rows read at each use: a note
 * (WITHDRAWAL_NOTE_REQUIRED, off by default) and an authorisation number (WITHDRAWAL_AUTHORISATION_NUMBER, NOT_ASKED by
 * default). Never of a DEPENSE or an APPORT, nor of the withdrawal of the clôture (ClosingWithdrawal). The number is a
 * trace: checked against nothing. docs/modules/cash-sessions.md, "The prélèvement's rules".
 */
@Component
public class WithdrawalRules implements GeneralSetupValueCheck {

	/** The longest authorisation number (cash_movement.authorisation_number). */
	public static final int MAX_NUMBER_LENGTH = 50;

	private final GeneralSetupRepository setups;

	public WithdrawalRules(GeneralSetupRepository setups) {
		this.setups = setups;
	}

	/** Refuses (CASH_MOVEMENT_WITHDRAWAL_NOTE_REQUIRED) a prélèvement without a note where the store asks one. */
	void checkNote(CashMovementType type, String note) {
		if (type == CashMovementType.PRELEVEMENT && note == null
				&& AppConfigAPI.withdrawalNoteRequired(value(AppConfigAPI.WITHDRAWAL_NOTE_REQUIRED))) {
			throw new CashMovementException("CASH_MOVEMENT_WITHDRAWAL_NOTE_REQUIRED",
					"A cash movement of type PRELEVEMENT needs a note in this store: its reason.");
		}
	}

	/**
	 * The number to keep, trimmed; null when blank, and whatever was sent when it is not asked (another type, NOT_ASKED).
	 * Refused: none where it is mandatory (CASH_MOVEMENT_AUTHORISATION_REQUIRED), too long
	 * (CASH_MOVEMENT_AUTHORISATION_TOO_LONG, {max}).
	 */
	String number(CashMovementType type, String raw) {
		String asked = type != CashMovementType.PRELEVEMENT ? "NOT_ASKED"
				: AppConfigAPI.withdrawalAuthorisationNumber(value(AppConfigAPI.WITHDRAWAL_AUTHORISATION_NUMBER));
		if ("NOT_ASKED".equals(asked)) {
			return null;
		}
		String number = raw == null || raw.trim().isEmpty() ? null : raw.trim();
		if (number == null && "MANDATORY".equals(asked)) {
			throw new CashMovementException("CASH_MOVEMENT_AUTHORISATION_REQUIRED",
					"A cash movement of type PRELEVEMENT needs its authorisation number in this store.");
		}
		if (number != null && number.length() > MAX_NUMBER_LENGTH) {
			throw new CashMovementException("CASH_MOVEMENT_AUTHORISATION_TOO_LONG",
					"The authorisation number of a cash movement has at most " + MAX_NUMBER_LENGTH + " characters.", "max",
					MAX_NUMBER_LENGTH);
		}
		return number;
	}

	/** General setup: the number's choice is one of the three (400 WITHDRAWAL_AUTHORISATION_NUMBER_INVALID). */
	@Override
	public void check(String code, String value) {
		if (!AppConfigAPI.WITHDRAWAL_AUTHORISATION_NUMBER.equals(code)) {
			return;
		}
		String shown = value == null ? "" : value.trim();
		if (!Arrays.asList(AppConfigAPI.WITHDRAWAL_AUTHORISATION_OPTIONS.split(",")).contains(shown.toUpperCase(Locale.ROOT))) {
			throw new CashMovementException("WITHDRAWAL_AUTHORISATION_NUMBER_INVALID", "'" + shown + "' is not a choice: "
					+ AppConfigAPI.WITHDRAWAL_AUTHORISATION_OPTIONS.replace(",", ", ") + ".", "value", shown);
		}
	}

	private String value(String code) {
		return setups.findByCode(code).map(GeneralSetup::getValeur).orElse(null);
	}
}
