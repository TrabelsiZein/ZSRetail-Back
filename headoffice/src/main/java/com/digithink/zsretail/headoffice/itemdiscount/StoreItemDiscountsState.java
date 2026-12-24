package com.digithink.zsretail.headoffice.itemdiscount;

import java.time.LocalDateTime;

import com.digithink.zsretail.headoffice.model.Store;
import com.fasterxml.jackson.annotation.JsonFormat;

import lombok.Getter;

/** 3.12.0 (ZEN): whether a store has the latest discounts per item, from what its heartbeats told (the Stores page). */
@Getter
final class StoreItemDiscountsState {

	enum State {
		/** The store has the last change: receivedAt. */
		RECEIVED,
		/** Not yet: it asks at its next heartbeat. */
		WAITING,
		/** Older than 3.12.0: it never receives them. */
		TOO_OLD,
		/** The store decides its promotions itself. */
		NOT_FOLLOWING,
		/** The store never called the head office. */
		UNKNOWN
	}

	private final Long storeId;
	private final String code;
	private final State state;
	/** RECEIVED only. */
	@JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
	private final LocalDateTime receivedAt;

	/** last: the last change told to the stores. */
	StoreItemDiscountsState(Store store, long last) {
		this.storeId = store.getId();
		this.code = store.getCode();
		this.state = state(store, last);
		this.receivedAt = state == State.RECEIVED ? store.getItemDiscountsReceivedAt() : null;
	}

	private static State state(Store store, long last) {
		String reason = ItemDiscountAPI.reason(store);
		if (reason != null) {
			return "VERSION_UNKNOWN".equals(reason) ? State.UNKNOWN : "VERSION_TOO_OLD".equals(reason) ? State.TOO_OLD : State.NOT_FOLLOWING;
		}
		return Long.valueOf(last).equals(store.getItemDiscountsVersion()) ? State.RECEIVED : State.WAITING;
	}
}
