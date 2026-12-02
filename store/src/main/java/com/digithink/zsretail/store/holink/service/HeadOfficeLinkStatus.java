package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.ToString;

/**
 * State of the link to the head office (task 1.4), in memory only: it starts as PENDING at each start. Written by
 * the heartbeat thread, read through {@link #get()} (task 1.5 exposes it).
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
public class HeadOfficeLinkStatus {

	static final String NO_HEARTBEAT_YET = "no heartbeat yet";

	private volatile Snapshot snapshot = new Snapshot(HeadOfficeLinkState.PENDING, null, null, NO_HEARTBEAT_YET, null,
			null, null, null, null);

	public Snapshot get() {
		return snapshot;
	}

	/** 3.6.0, L1: the two loyalty switches, saved (they hold across a restart); absent in the tests by hand. */
	@Autowired(required = false)
	private LoyaltySwitches loyaltySwitches;

	/** The tests: the saved switches set by hand. */
	void setLoyaltySwitches(LoyaltySwitches loyaltySwitches) {
		this.loyaltySwitches = loyaltySwitches;
	}

	/**
	 * L1: spending needs a fresh balance: the saved value (hol_link_right, every answer overwrites it), else the last
	 * answer in memory; null when never received (not required, as before L1). Every reader asks here.
	 */
	public Boolean redeemRequiresOnline() {
		Boolean saved = loyaltySwitches == null ? null : loyaltySwitches.redeemRequiresOnline();
		return saved != null ? saved : snapshot.getRedeemRequiresOnline();
	}

	/** L1: enrolling needs the head office's answer: as {@link #redeemRequiresOnline()}. */
	public Boolean enrolRequiresOnline() {
		Boolean saved = loyaltySwitches == null ? null : loyaltySwitches.enrolRequiresOnline();
		return saved != null ? saved : snapshot.getEnrolRequiresOnline();
	}

	/**
	 * Records the result of a call made at {@code at} (store clock) and returns the previous state. A failure keeps
	 * the last success and its head office time. Step 4: the loyalty rights of the last answer that carried them are kept.
	 */
	public synchronized HeadOfficeLinkState record(HeadOfficeCallResult result, LocalDateTime at) {
		Snapshot previous = snapshot;
		boolean online = result.getState() == HeadOfficeLinkState.ONLINE;
		boolean rights = online && (result.getCanEditMembers() != null || result.getCanAdjustPoints() != null
				|| result.getRedeemRequiresOnline() != null || result.getEnrolRequiresOnline() != null);
		snapshot = new Snapshot(result.getState(), at, online ? at : previous.getLastSuccess(), result.getMessage(),
				online ? result.getServerTime() : previous.getServerTime(),
				rights ? result.getCanEditMembers() : previous.getCanEditMembers(),
				rights ? result.getCanAdjustPoints() : previous.getCanAdjustPoints(),
				rights ? result.getRedeemRequiresOnline() : previous.getRedeemRequiresOnline(),
				rights ? result.getEnrolRequiresOnline() : previous.getEnrolRequiresOnline());
		return previous.getState();
	}

	/** Immutable view of the link. */
	@Getter
	@ToString
	@AllArgsConstructor(access = AccessLevel.PRIVATE)
	public static final class Snapshot {

		private final HeadOfficeLinkState state;

		/** Store clock; null before the first heartbeat. */
		private final LocalDateTime lastAttempt;

		/** Store clock of the last ONLINE answer; null until then. */
		private final LocalDateTime lastSuccess;

		/** Message of the last call; null when it was ONLINE. */
		private final String lastMessage;

		/** Head office time sent with the last ONLINE answer (ISO-8601 with offset); null until then. */
		private final String serverTime;

		/** Step 4: the store's loyalty rights from the last heartbeat answer that carried them; null until then. */
		private final Boolean canEditMembers;
		private final Boolean canAdjustPoints;

		/** Step 5: spending needs a fresh balance (null until the first heartbeat answer: not required). */
		private final Boolean redeemRequiresOnline;

		/** Enrol switch: an enrol needs the head office answer (null until the first heartbeat answer: not required). */
		private final Boolean enrolRequiresOnline;
	}
}
