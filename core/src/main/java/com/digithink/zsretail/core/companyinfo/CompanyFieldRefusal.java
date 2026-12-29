package com.digithink.zsretail.core.companyinfo;

import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;

/** 3.13.0: company information of the head office refused, there when it is typed or at a store when it is received. */
public class CompanyFieldRefusal extends IllegalStateException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	/** Not a field a head office sends, in this version: {field}. */
	public static final String UNKNOWN_FIELD = "UNKNOWN_FIELD";
	/** Empty, where a ticket or an invoice needs it: {field}. */
	public static final String REQUIRED = "REQUIRED";
	/** {field, max}. */
	public static final String TOO_LONG = "TOO_LONG";
	/** {field}. */
	public static final String NOT_AN_IMAGE = "NOT_AN_IMAGE";
	/** {field, characters}. */
	public static final String CHARACTERS_NOT_KEPT = "CHARACTERS_NOT_KEPT";
	/** "Send again" of a field the head office never set: {field}. */
	public static final String NOT_SET = "NOT_SET";

	private final String code;
	private final transient Map<String, Object> params = new LinkedHashMap<>();

	public CompanyFieldRefusal(String code, String message, String param, Object value) {
		super(message);
		this.code = code;
		params.put(param, value);
	}

	CompanyFieldRefusal with(String param, Object value) {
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
