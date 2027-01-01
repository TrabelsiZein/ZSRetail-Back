package com.digithink.zsretail.headoffice.storejob;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;

import com.digithink.zsretail.core.exception.CodedRefusal;

/** 3.14.0: an action on the ERP jobs of the stores refused, nothing sent (docs/modules/store-jobs.md, "Refusals"). */
public class HoStoreJobRefusal extends IllegalStateException implements CodedRefusal {

	private static final long serialVersionUID = 1L;

	/** 409: an export would be turned on and the request does not say {confirmed: true}: {job, documents, stores}. */
	public static final String CONFIRM_EXPORT = "CONFIRM_EXPORT";
	/** 400: neither one store nor every store, or both. */
	public static final String TARGET_REQUIRED = "TARGET_REQUIRED";
	/** 404: {storeId}. */
	public static final String UNKNOWN_STORE = "UNKNOWN_STORE";
	/** 404: {job}. */
	public static final String UNKNOWN_JOB = "UNKNOWN_JOB";
	/** 400: neither true nor false: {job}. */
	public static final String WRONG_VALUE = "WRONG_VALUE";
	/** 400: {gapMinutes, max}. */
	public static final String WRONG_GAP = "WRONG_GAP";
	/** 400: the stores do not all fit before midnight, or in one day: {gapMinutes, stores, max}. */
	public static final String GAP_TOO_LARGE = "GAP_TOO_LARGE";
	/** 409: every store was asked for and none can be sent it: {job, skipped}. */
	public static final String NO_STORE = "NO_STORE";
	/** 409: the stores are not those of the preview any more ({@code shownStoreIds}). */
	public static final String STORES_CHANGED = "STORES_CHANGED";
	/** 409: nothing to send again: {store, job}. */
	public static final String NEVER_SENT = "NEVER_SENT";
	/** 400: a store copied on itself. */
	public static final String SAME_STORE = "SAME_STORE";
	/** 409: the two stores have no job in common but exports: {from, store}. */
	public static final String NOTHING_TO_COPY = "NOTHING_TO_COPY";

	/** Why one store cannot be sent an order, 409 {store, job}; the first ones are StoreJobsState.State's names. */
	public static final String STORE_INACTIVE = "STORE_INACTIVE";
	public static final String JOB_ABSENT = "JOB_ABSENT";

	/** Why one job cannot be run now in one store, 409 {store, job} (StoreJobsState.Job.cannotRun); STORE_INACTIVE too. */
	public static final String OFFLINE = "OFFLINE";
	/** Off in the store, or an order to turn it off is on its way. */
	public static final String JOB_OFF = "JOB_OFF";
	/** The run asked for before is not over: waiting, or running. */
	public static final String RUN_ASKED = "RUN_ASKED";

	private final HttpStatus status;
	private final String code;
	private final transient Map<String, Object> params = new LinkedHashMap<>();

	HoStoreJobRefusal(HttpStatus status, String code, String message) {
		super(message);
		this.status = status;
		this.code = code;
	}

	HoStoreJobRefusal with(String param, Object value) {
		params.put(param, value);
		return this;
	}

	public HttpStatus getStatus() {
		return status;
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
