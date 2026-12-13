package com.digithink.zsretail.store.holink.dto;

import java.util.Collections;
import java.util.Map;

import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.ToString;

/**
 * Head office plan, step 4: outcome of a live question to the head office (a request of a user waits for it, with a
 * short timeout). Answered: the head office gave a 200 (body) or a refusal with its status and error text (e.g. 403,
 * 409). Not answered: unreachable, key refused (401), no license (402), or an answer that cannot be read.
 */
@Getter
@ToString
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class LiveAnswer<T> {

	/** ONLINE when the head office answered (200 or a refusal of the question); otherwise as for the heartbeat. */
	private final HeadOfficeLinkState state;

	/** Why there is no answer; null when answered. */
	private final String message;

	/** HTTP status of the answer: 200, or the refusal (400, 403, 404, 409...); 0 when not answered. */
	private final int status;

	/** The {"error"} text of a refusal; null otherwise. */
	private final String error;

	/** The body of a 200. */
	private final T body;

	/** 3.7.0, exchange 2c: the {"code"} of a coded refusal (FOREIGN_TICKET_UNKNOWN...); null otherwise. */
	private final String code;

	/** 3.7.0, exchange 2c: the {"params"} of a coded refusal; empty otherwise, never null. */
	private final Map<String, Object> params;

	public static <T> LiveAnswer<T> ok(T body) {
		return new LiveAnswer<>(HeadOfficeLinkState.ONLINE, null, 200, null, body, null, Collections.emptyMap());
	}

	public static <T> LiveAnswer<T> refused(int status, String error) {
		return refused(status, error, null, null);
	}

	/** 3.7.0, exchange 2c: a refusal with its code and params ({error, code, params}). */
	public static <T> LiveAnswer<T> refused(int status, String error, String code, Map<String, Object> params) {
		return new LiveAnswer<>(HeadOfficeLinkState.ONLINE, null, status, error, null, code,
				params == null ? Collections.emptyMap() : params);
	}

	public static <T> LiveAnswer<T> notAnswered(HeadOfficeCallResult failure) {
		return new LiveAnswer<>(failure.getState(), failure.getMessage(), 0, null, null, null, Collections.emptyMap());
	}

	public boolean isAnswered() {
		return state == HeadOfficeLinkState.ONLINE;
	}

	public boolean isOk() {
		return status == 200 && body != null;
	}
}
