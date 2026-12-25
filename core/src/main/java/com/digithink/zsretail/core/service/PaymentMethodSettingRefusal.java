package com.digithink.zsretail.core.service;

import java.util.Collections;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;

/**
 * 3.12.0 (ZEN): General setup refuses a change of one of the four settings of the payment methods' cards on a store whose
 * payment methods are the head office's (the setting comes with the list): an IllegalStateException with its code,
 * PAYMENT_METHODS_HEAD_OFFICE, answered 400 {error, code, params: {setting}}.
 */
public class PaymentMethodSettingRefusal extends IllegalStateException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	public static final String AT_STORE = "PAYMENT_METHODS_HEAD_OFFICE";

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

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return Collections.singletonMap("setting", setting);
	}
}
