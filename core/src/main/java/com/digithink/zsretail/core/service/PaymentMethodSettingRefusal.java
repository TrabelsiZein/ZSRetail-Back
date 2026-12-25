package com.digithink.zsretail.core.service;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;

/**
 * 3.12.0 (ZEN): General setup refuses a change of one of the four settings of the payment methods' cards: an
 * IllegalStateException with its code, answered 400 {error, code, params: {setting}}.
 * <ul>
 * <li>PAYMENT_METHODS_HEAD_OFFICE: on a store whose payment methods are the head office's, the setting comes with the list;</li>
 * <li>PAYMENT_METHODS_SETTING_ROW: on a head office, the row is never created, written over nor deleted (POST, DELETE): its
 * value changes on the method's card or by General setup's PUT, which give the list a new version and a line of history.</li>
 * </ul>
 */
public class PaymentMethodSettingRefusal extends IllegalStateException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String AT_STORE = "PAYMENT_METHODS_HEAD_OFFICE";
	public static final String ROW_AT_HEAD_OFFICE = "PAYMENT_METHODS_SETTING_ROW";

	private final String code;
	private final String setting;

	private PaymentMethodSettingRefusal(String code, String message, String setting) {
		super(message);
		this.code = code;
		this.setting = setting;
	}

	public static PaymentMethodSettingRefusal atStore(String setting) {
		return new PaymentMethodSettingRefusal(AT_STORE, "The setting " + setting
				+ " comes from the head office with the payment methods: it cannot be changed on this store.", setting);
	}

	public static PaymentMethodSettingRefusal rowAtHeadOffice(String setting) {
		return new PaymentMethodSettingRefusal(ROW_AT_HEAD_OFFICE, "The setting " + setting + " goes to the stores with the"
				+ " payment methods: its row is never created nor deleted here. Change its value on the payment method's card.",
				setting);
	}

	/**
	 * The setting of the cards a POST or a DELETE of General setup would touch: the code sent, or the row of the id given (a
	 * POST that carries the id of a row writes over it); empty: another row.
	 */
	public static Optional<String> settingOfRow(GeneralSetupRepository settings, Long id, String code) {
		if (PaymentMethodService.settingCodes().contains(code)) {
			return Optional.of(code);
		}
		return id == null ? Optional.empty()
				: settings.findById(id).map(GeneralSetup::getCode).filter(PaymentMethodService.settingCodes()::contains);
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return Collections.singletonMap("setting", setting);
	}
}
