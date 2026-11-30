package com.digithink.zsretail.erp.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 3.6.0: the HTTP calls made to the ERP on this thread between {@link #start()} and {@link #stop(List)}, recorded by
 * {@link ErpCallRecorder} (the interceptor of every connector's RestTemplates). Core starts a trace around each
 * operation and each job run, then writes one row of the communications log per call. Outside a trace nothing is
 * recorded (the connection check at startup, the tests of a connector). A trace started inside another (an operation
 * inside a job run) takes the calls until it stops; the outer one gets the calls made outside it.
 */
public final class ErpCallTrace {

	private static final ThreadLocal<List<ErpHttpCall>> CALLS = new ThreadLocal<>();

	private ErpCallTrace() {
	}

	/** Starts a trace on this thread; returns the trace it hides (null: none), to give back to {@link #stop(List)}. */
	public static List<ErpHttpCall> start() {
		List<ErpHttpCall> outer = CALLS.get();
		CALLS.set(new ArrayList<>());
		return outer;
	}

	/** Stops this thread's trace, gives back the outer one, and returns the calls recorded, in order (never null). */
	public static List<ErpHttpCall> stop(List<ErpHttpCall> outer) {
		List<ErpHttpCall> calls = CALLS.get();
		if (outer == null) {
			CALLS.remove();
		} else {
			CALLS.set(outer);
		}
		return calls == null ? Collections.emptyList() : calls;
	}

	/** True while a trace is started on this thread. */
	public static boolean active() {
		return CALLS.get() != null;
	}

	static void record(ErpHttpCall call) {
		List<ErpHttpCall> calls = CALLS.get();
		if (calls != null) {
			calls.add(call);
		}
	}
}
