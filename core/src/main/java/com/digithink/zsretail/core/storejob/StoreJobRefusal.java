package com.digithink.zsretail.core.storejob;

import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.exception.CodedRefusal;

/** 3.14.0: an order for an ERP job of a store refused, with {job, value}; told to the head office with its code. */
public class StoreJobRefusal extends IllegalStateException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	/** Not a job of this version (a store older than its head office). */
	public static final String UNKNOWN_JOB = "UNKNOWN_JOB";
	/** Neither true nor false. */
	public static final String WRONG_VALUE = "WRONG_VALUE";
	/** A schedule that cannot be read, or that never comes. */
	public static final String WRONG_SCHEDULE = "WRONG_SCHEDULE";
	/** The store has no ERP. */
	public static final String NO_ERP = "NO_ERP";
	/** The store has an ERP, not this job. */
	public static final String JOB_ABSENT = "JOB_ABSENT";
	/**
	 * The order was made before the job existed in the store's database: a database made again asks for every order of before, and
	 * none of them may start an export by itself. "Send again" makes a new one.
	 */
	public static final String NEW_DATABASE = "NEW_DATABASE";
	/** One run asked for: the job is off in the store when the order arrives. */
	public static final String JOB_OFF = "JOB_OFF";
	/** One run asked for: the job is already running in the store. */
	public static final String ALREADY_RUNNING = "ALREADY_RUNNING";

	private final String code;
	private final transient Map<String, Object> params = new LinkedHashMap<>();

	public StoreJobRefusal(String code, String message, String job, String value) {
		super(message);
		this.code = code;
		params.put("job", job);
		params.put("value", value);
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
