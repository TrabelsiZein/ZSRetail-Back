package com.digithink.zsretail.store.rfid;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * RFID: a refusal with its message for the user, and its reason, which gives the HTTP answer (RFID step 7). The
 * message never holds a password or a key. 3.13.0: a refusal about the POS machine of a request has a code and its
 * values too, which the front shows in the language of the screen; the English message stays, for a front that does
 * not know the code.
 */
public class RfidException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	/** No POS machine has the request's address: {address}. */
	public static final String MACHINE_UNKNOWN = "RFID_MACHINE_UNKNOWN";
	/** The POS machine of the request is inactive: {machine}. */
	public static final String MACHINE_INACTIVE = "RFID_MACHINE_INACTIVE";
	/** The POS machine of the request has no reader, which is normal for a machine that reads no tag: {machine}. */
	public static final String MACHINE_NO_READER = "RFID_MACHINE_NO_READER";
	/** The reader of the POS machine of the request is inactive: {reader, machine}. */
	public static final String MACHINE_READER_INACTIVE = "RFID_MACHINE_READER_INACTIVE";
	/** A reader read by its id is inactive: {reader}. */
	public static final String READER_INACTIVE = "RFID_READER_INACTIVE";
	/** A read asked for the cart from a PC that is no POS machine, or one without a reader: {address}. */
	public static final String NO_READER_HERE = "RFID_NO_READER_HERE";

	/** Why the request was refused. */
	public enum Reason {
		/** A value breaks a rule (a name taken, a port out of range...). */
		INVALID,
		/** No reader, or no POS machine, of that id or that address. */
		NOT_FOUND,
		/** The machine, or its reader, cannot read: inactive, or no reader linked. */
		NOT_READY,
		/** The reader is already reading for another request. */
		BUSY,
		/** The reader does not answer at its address. */
		UNREACHABLE,
		/** The reader answered with an error. */
		READER_ERROR
	}

	private final Reason reason;
	private final String code;
	private final Map<String, String> params;

	public RfidException(Reason reason, String message) {
		this(reason, null, null, message);
	}

	public RfidException(Reason reason, String message, Throwable cause) {
		super(message, cause);
		this.reason = reason;
		this.code = null;
		this.params = Collections.emptyMap();
	}

	/** A refusal with its code and its values, by pairs (name, value). */
	public RfidException(Reason reason, String code, String[] pairs, String message) {
		super(message);
		this.reason = reason;
		this.code = code;
		Map<String, String> values = new LinkedHashMap<>();
		for (int i = 0; pairs != null && i + 1 < pairs.length; i += 2) {
			values.put(pairs[i], pairs[i + 1]);
		}
		this.params = Collections.unmodifiableMap(values);
	}

	public Reason getReason() {
		return reason;
	}

	/** The refusal's code; null when it has only its message. */
	public String getCode() {
		return code;
	}

	/** The values of the code's text; empty without a code. */
	public Map<String, String> getParams() {
		return params;
	}
}
