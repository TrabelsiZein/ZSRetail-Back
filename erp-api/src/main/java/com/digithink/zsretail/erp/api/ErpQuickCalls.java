package com.digithink.zsretail.erp.api;

import java.util.function.Supplier;

/**
 * 3.6.0: a call made while someone waits (the "invoice now" click): the connector in effect may use short timeouts for
 * the calls made inside {@link #run} (ParaFendri: 5 s to connect, 30 s to answer, instead of the job's), on this thread
 * only. A connector that does not read it keeps its timeouts (EMTOP).
 */
public final class ErpQuickCalls {

	private static final ThreadLocal<Boolean> QUICK = new ThreadLocal<>();

	private ErpQuickCalls() {
	}

	/** Runs the call with the quick mark on this thread, removed after (also when the call throws). */
	public static <T> T run(Supplier<T> call) {
		Boolean before = QUICK.get();
		QUICK.set(Boolean.TRUE);
		try {
			return call.get();
		} finally {
			if (before == null) {
				QUICK.remove();
			} else {
				QUICK.set(before);
			}
		}
	}

	/** True inside {@link #run} on this thread. */
	public static boolean active() {
		return Boolean.TRUE.equals(QUICK.get());
	}
}
