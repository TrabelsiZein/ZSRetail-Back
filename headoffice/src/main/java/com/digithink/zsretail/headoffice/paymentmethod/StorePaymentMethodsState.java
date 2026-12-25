package com.digithink.zsretail.headoffice.paymentmethod;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.headoffice.model.Store;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.Getter;

/** 3.12.0 (ZEN): where a store is with the head office's payment methods, from what its last heartbeat told (the Stores page). */
@Getter
public final class StorePaymentMethodsState {

	public enum State {
		/** The store decides its payment methods itself. */
		NOT_FOLLOWING,
		/** The store waits for them, but nobody validated the list at the head office. */
		NOT_VALIDATED,
		/** The store has the present list. */
		RECEIVED,
		/** The store does not have the present list yet (or just started: it asks again). */
		WAITING,
		/** The store cannot apply the present list and keeps its own: reason, details. */
		REFUSED,
		/**
		 * The store could not write the present list for a technical cause (its database) and tries again at each heartbeat:
		 * reason TECHNICAL_ERROR, details {kind, error}. It keeps its own list meanwhile.
		 */
		ERROR,
		/** The store is older than 3.12.0. */
		TOO_OLD,
		/** The store never called the head office. */
		UNKNOWN
	}

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final int VERSION_LENGTH = 16;

	private final Long storeId;
	private final String code;
	private final State state;
	/** REFUSED and ERROR only, as docs/modules/payment-methods-head-office.md lists them. */
	private final String reason;
	private final Map<String, String> details;

	private StorePaymentMethodsState(Store store, State state, Refusal refusal) {
		this.storeId = store.getId();
		this.code = store.getCode();
		this.state = state;
		this.reason = refusal.reason;
		this.details = refusal.details;
	}

	/** {@code version}: the version the head office announces; null: its list is not validated. */
	public static StorePaymentMethodsState of(Store store, String version) {
		State state = state(store, version);
		Refusal refusal = state == State.REFUSED ? read(store.getPaymentMethodsRefusal()) : new Refusal();
		return new StorePaymentMethodsState(store, HeadOfficeHeartbeatDTO.PaymentMethods.TECHNICAL_ERROR.equals(refusal.reason)
				? State.ERROR : state, refusal);
	}

	private static State state(Store store, String version) {
		if (store.getLastContact() == null) {
			return State.UNKNOWN;
		}
		if (store.getOwnerPaymentMethods() == null) {
			return State.TOO_OLD;
		}
		if (!DataOwner.HEAD_OFFICE.name().equals(store.getOwnerPaymentMethods())) {
			return State.NOT_FOLLOWING;
		}
		if (version == null) {
			return State.NOT_VALIDATED;
		}
		return version.equals(store.getPaymentMethodsVersion()) ? State.RECEIVED
				: version.equals(store.getPaymentMethodsRefused()) ? State.REFUSED : State.WAITING;
	}

	// ─── The columns of ho_store, from a heartbeat; nothing in it refuses the heartbeat ───

	public static String version(HeadOfficeHeartbeatDTO.PaymentMethods report) {
		return report == null ? null : cut(report.getVersion());
	}

	public static String refusedVersion(HeadOfficeHeartbeatDTO.PaymentMethods report) {
		return report == null ? null : cut(report.getRefusedVersion());
	}

	/** {reason, details}; the details left out when they are too long. */
	public static String refusal(HeadOfficeHeartbeatDTO.PaymentMethods report) {
		if (report == null || report.getReason() == null) {
			return null;
		}
		String text = write(report.getReason(), report.getDetails());
		return text.length() <= Store.PAYMENT_METHODS_REFUSAL_LENGTH ? text : write(report.getReason(), null);
	}

	private static String cut(String version) {
		return version == null || version.length() <= VERSION_LENGTH ? version : version.substring(0, VERSION_LENGTH);
	}

	private static String write(String reason, Map<String, String> details) {
		Refusal refusal = new Refusal();
		refusal.reason = reason.length() > 100 ? reason.substring(0, 100) : reason;
		refusal.details = details == null ? new LinkedHashMap<>() : details;
		try {
			return MAPPER.writeValueAsString(refusal);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	private static Refusal read(String text) {
		try {
			return text == null ? new Refusal() : MAPPER.readValue(text, Refusal.class);
		} catch (JsonProcessingException e) {
			return new Refusal();
		}
	}

	/** The column's JSON. */
	static final class Refusal {
		public String reason;
		public Map<String, String> details = Collections.emptyMap();
	}
}
