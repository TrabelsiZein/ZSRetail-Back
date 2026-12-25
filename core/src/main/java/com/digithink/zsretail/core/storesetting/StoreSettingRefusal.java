package com.digithink.zsretail.core.storesetting;

import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;

/** 3.12.0 (ZEN): a setting of the head office refused, at the head office when it is typed or at a store when it is received. */
public class StoreSettingRefusal extends IllegalStateException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	/** Not in the catalogue of this version: {setting}. */
	public static final String UNKNOWN_SETTING = "UNKNOWN_SETTING";
	/** {setting, value}. */
	public static final String INVALID_VALUE = "INVALID_VALUE";
	/** The store has no such row: the setting of a function its file leaves off (SELLER_MODE without seller.enabled): {setting}. */
	public static final String SETTING_ABSENT = "SETTING_ABSENT";
	/** "Send again" of a setting the head office never set: {setting}. */
	public static final String NOT_SET = "NOT_SET";

	private final String code;
	private final transient Map<String, Object> params = new LinkedHashMap<>();

	public StoreSettingRefusal(String code, String message, String param, Object value) {
		super(message);
		this.code = code;
		params.put(param, value);
	}

	StoreSettingRefusal with(String param, Object value) {
		params.put(param, value);
		return this;
	}

	@Override
	public String getCode() {
		return code;
	}

	@Override
	public Map<String, Object> getParams() {
		return params;
	}
}
