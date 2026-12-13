package com.digithink.zsretail.store.controller;

import java.util.Map;

import com.digithink.zsretail.core.model.ReturnHeader;

/** Tests of other packages: ReturnHeaderAPI's own row builders (package-private), to compare other readers with them. */
public final class ReturnHeaderAPITestAccess {

	private ReturnHeaderAPITestAccess() {
	}

	public static Map<String, Object> cashierOf(ReturnHeader h) {
		return ReturnHeaderAPI.cashierOf(h);
	}

	public static Map<String, Object> originalInfo(ReturnHeader h) {
		return ReturnHeaderAPI.originalInfo(h);
	}
}
