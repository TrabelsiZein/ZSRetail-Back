package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.SellerListDTO;
import com.digithink.zsretail.core.link.dto.StoreUserListDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;
import com.digithink.zsretail.store.storeuser.StoreUserEvents;
import com.digithink.zsretail.store.storeuser.UserListWriter;
import com.digithink.zsretail.store.storeuser.UserSwitchOff;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.log4j.Log4j2;

/**
 * 3.13.0: the store side of the copies down USERS, where the users and the roles are the head office's (docs/modules/store-users.md):
 * one record, this store's roles and users, written by {@link UserListWriter} or refused whole. As the sellers
 * ({@link SellersDownHandler}), with three differences: the store tells its users first (the head office then sends only the first
 * passwords it lacks); a password that did not come is asked again at the next heartbeat; a user or a badge not taken is tried again
 * once the store's users changed; a list that would switch off every user of the head office here is held, nothing applied, until
 * the store's administrator confirms it ({@link #confirmHeld}) or a later list leaves one of them.
 * <p>
 * A record holds passwords' hashes and badges: a failure is said by its kind and its class alone, never by its message, in the log,
 * in the exchange journal and to the head office.
 */
@Log4j2
@Component
@ConditionalOnInstallation(Installation.USERS_FROM_HEAD_OFFICE)
public class UsersDownHandler implements DownHandler {

	/** What the store's pages show. */
	public enum State {
		RECEIVED, WAITING, REFUSED, ERROR,
		/** The list would switch off every user of the head office here: nothing applied, the administrator confirms or leaves it. */
		HELD,
		/** The list is not validated at the head office, or the head office is older. */
		HEAD_OFFICE_NOT_READY,
		/** The head office does not manage the users of its stores (user.enabled is not true there). */
		HEAD_OFFICE_OFF
	}

	/** The tracking row's payload: the list last applied, and why the last one was refused (reason null: it was not). */
	@Data
	@NoArgsConstructor
	public static class Outcome {
		private String version;
		private LocalDateTime receivedAt;
		private List<UserListWriter.Conflict> conflicts = new ArrayList<>();
		private List<String> unknownRights = new ArrayList<>();
		private String refusedVersion;
		private String reason;
		private Map<String, String> details;
		/** The held list the store's administrator confirmed: applied at the next exchange, whatever it switches off. */
		private String confirmedVersion;

		/** Held, and not confirmed. */
		boolean held() {
			return UserListWriter.Held.REASON.equals(reason) && refusedVersion != null && !refusedVersion.equals(confirmedVersion);
		}

		/** Held, confirmed, not applied yet. */
		boolean confirmed() {
			return UserListWriter.Held.REASON.equals(reason) && refusedVersion != null && refusedVersion.equals(confirmedVersion);
		}
	}

	private static final int TIMEOUT_SECONDS = 60;
	private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

	private final UserListWriter writer;
	private final UserSwitchOff switchOff;
	private final StoreUserEvents events;
	private final DownRecordLog records;
	private final TransactionTemplate transactions;

	/** The users' part of the last heartbeat answer, and whether one came since the start. */
	private volatile HeadOfficeHeartbeatAnswerDTO.Users answer;
	private volatile boolean heard;

	/** Since the start: the version told when a list was applied, or refused. */
	private volatile String handled;
	private volatile String refused;
	/** The list applied left somebody, or a badge, out: the store's users then (their mark); null: nothing left out. */
	private volatile String leftOut;

	/** The last outcome since the start, for the heartbeat; null: none yet. */
	private volatile Outcome last;
	/** The list could not be written for a technical cause; null: no such error since the last list applied or refused. */
	private volatile Outcome failure;
	/** The mark a heartbeat was already hurried for. */
	private volatile String hurried;
	/** Somebody switched off just closed their session. */
	private volatile boolean closing;

	public UsersDownHandler(UserListWriter writer, UserSwitchOff switchOff, StoreUserEvents events, DownRecordLog records,
			PlatformTransactionManager transactions) {
		this.writer = writer;
		this.switchOff = switchOff;
		this.events = events;
		this.records = records;
		this.transactions = new TransactionTemplate(transactions);
		this.transactions.setTimeout(TIMEOUT_SECONDS);
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.USERS;
	}

	/** At each heartbeat, answered or not: the users switched off whose session is closed since. */
	public void switchOffWaiting() {
		closing = Boolean.TRUE.equals(transactions.execute(status -> switchOff.sweep()));
	}

	/** The users of a heartbeat answer; null: an older head office. */
	public void announced(HeadOfficeHeartbeatAnswerDTO.Users told) {
		if (told != null && told.isOff() && (answer == null || !answer.isOff())) {
			log.warn("Head office link: this store has ownership.users=HEAD_OFFICE but its head office does not manage the users of its"
					+ " stores (user.enabled is not true there). The store keeps its own and they sign in as before; no user can be"
					+ " created here until one of the two lines is changed.");
		}
		answer = told;
		heard = true;
		if (leftOut != null && !leftOut.equals(present())) { // a login or a badge may be free now
			handled = null;
			leftOut = null;
		}
	}

	private String present() {
		return SellerListDTO.mark(write(writer.present()));
	}

	private String version() {
		HeadOfficeHeartbeatAnswerDTO.Users told = answer;
		return told == null ? null : told.getVersion();
	}

	@Override
	public boolean active() {
		String version = version();
		return version != null && !version.equals(handled);
	}

	/** To pull at this heartbeat: a version neither applied nor refused. */
	public boolean isBehind() {
		return active() && !version().equals(refused);
	}

	/** One record: its place in the changes is of no use, the version says it. */
	@Override
	public boolean fromTheStart() {
		return true;
	}

	/** Throws when the store cannot write (the database): the list is asked again at the next heartbeat. */
	@Override
	public DownApplyResult apply(List<JsonNode> page, List<String> removed) {
		DownApplyResult result = DownApplyResult.none();
		String told = version();
		for (JsonNode record : page) {
			String version = record.path("version").asText(null);
			try {
				applyOne(record, version, told, result);
			} catch (RuntimeException e) {
				Map<String, String> details = failed(told != null ? told : version, e);
				// without its cause: the message of a database may name a badge, and this one goes to the exchange journal
				throw new IllegalStateException("the users could not be written: " + details.get("kind") + ", " + details.get("cause"));
			}
		}
		return result;
	}

	private void applyOne(JsonNode record, String version, String told, DownApplyResult result) {
		try {
			Outcome applied = new Outcome();
			UserListWriter.Done done = transactions.execute(status -> {
				Outcome before = outcome().orElse(new Outcome());
				UserListWriter.Done written = writer.apply(read(record), version != null && version.equals(before.getConfirmedVersion()));
				if (written.changed()) {
					events.received(version, written.getFrench(), written.getConflicts().size());
				}
				written.getOffNow().forEach(events::switchedOffNow);
				applied.setVersion(version);
				applied.setReceivedAt(version != null && version.equals(before.getVersion()) && before.getReceivedAt() != null
						? before.getReceivedAt() : LocalDateTime.now().withNano(0));
				applied.setConflicts(written.getConflicts());
				applied.setUnknownRights(new ArrayList<>(written.getUnknownRights()));
				track(DownRecordStatus.APPLIED, null, applied);
				return written;
			});
			last = applied; // after the commit
			refused = null;
			failure = null;
			leftOut = done.getConflicts().isEmpty() ? null : present();
			// a password that did not come: the same list is pulled again once the head office knows what this store has
			handled = done.getWithoutPassword().isEmpty() ? told : null;
			if (!done.getWithoutPassword().isEmpty()) {
				log.info("Head office link: the first password of {} did not come with the list, asked again at the next heartbeat",
						String.join(", ", done.getWithoutPassword()));
			}
			for (UserListWriter.Conflict conflict : done.getConflicts()) {
				if (UserListWriter.BADGE_TAKEN.equals(conflict.getReason())) {
					log.warn("Head office link: the badge of {} ({}) not applied, it is the one of {} in this store", conflict.getLogin(),
							conflict.getHeadOfficeName(), conflict.getHolder());
				} else {
					log.warn("Head office link: the user {} ({}) of the head office not applied, this store has the login for {}",
							conflict.getLogin(), conflict.getHeadOfficeName(), conflict.getStoreName());
				}
			}
			if (!done.getUnknownRights().isEmpty()) {
				log.warn("Head office link: this store does not know these rights of the head office's roles, left out: {}",
						String.join(", ", done.getUnknownRights()));
			}
			if (done.changed()) {
				log.info("Head office link: the head office's users and roles (version {}) applied, {} change(s): {}", version,
						done.getEnglish().size(), String.join("; ", done.getEnglish()));
				result.addApplied();
			} else {
				result.addUnchanged();
			}
		} catch (UserListWriter.Held kept) {
			Outcome outcome = transactions.execute(status -> {
				Outcome before = outcome().orElse(new Outcome());
				if (version == null || !version.equals(before.getRefusedVersion())
						|| !UserListWriter.Held.REASON.equals(before.getReason())) {
					events.held(version, kept.getCount());
				}
				Map<String, String> details = new LinkedHashMap<>();
				details.put("count", String.valueOf(kept.getCount()));
				before.setRefusedVersion(version);
				before.setReason(UserListWriter.Held.REASON);
				before.setDetails(details);
				before.setConfirmedVersion(null);
				track(DownRecordStatus.ERROR, kept.getMessage(), before);
				return before;
			});
			if (handled == null) { // what this start applied, never what an earlier one did
				outcome.setVersion(null);
			}
			last = outcome;
			refused = told;
			failure = null;
			log.warn("Head office link: the head office's users and roles (version {}) held, nothing applied: the list would switch off"
					+ " the {} active users of the head office this store has. The store's administrator confirms it on the Users page, or"
					+ " leaves it: a later list that keeps one of them is applied as usual.", version, kept.getCount());
			result.addError(StoreUserListDTO.CODE, kept.getMessage());
		} catch (UserListWriter.Refused refusal) {
			Outcome outcome = transactions.execute(status -> {
				Outcome kept = outcome().orElse(new Outcome());
				if (version == null || !version.equals(kept.getRefusedVersion())) {
					events.refused(version, refusal.getReason());
				}
				kept.setRefusedVersion(version);
				kept.setReason(refusal.getReason());
				kept.setDetails(null);
				track(DownRecordStatus.ERROR, refusal.getMessage(), kept);
				return kept;
			});
			if (handled == null) { // what this start applied, never what an earlier one did
				outcome.setVersion(null);
			}
			last = outcome;
			refused = told;
			failure = null;
			log.warn("Head office link: the head office's users and roles (version {}) refused, the store keeps its own: {}", version,
					refusal.getMessage());
			result.addError(StoreUserListDTO.CODE, refusal.getMessage());
		}
	}

	/**
	 * The store's administrator confirms the list held: it is pulled again and applied, whatever it switches off. False: no list is
	 * held. The confirmation is kept with the tracking row, so a restart before the next exchange does not lose it.
	 */
	public boolean confirmHeld(String by) {
		Outcome confirmed = transactions.execute(status -> {
			Outcome kept = outcome().orElse(null);
			if (kept == null || !kept.held()) {
				return null;
			}
			kept.setConfirmedVersion(kept.getRefusedVersion());
			track(DownRecordStatus.ERROR, "held, then confirmed by the store's administrator: applied at the next exchange", kept);
			events.heldConfirmed(kept.getRefusedVersion(), by);
			return kept;
		});
		if (confirmed == null) {
			return false;
		}
		Outcome told = last;
		if (told != null && confirmed.getRefusedVersion().equals(told.getRefusedVersion())) {
			told.setConfirmedVersion(confirmed.getConfirmedVersion());
		}
		refused = null; // asked again at the next heartbeat, or at once by who confirmed
		log.warn("Head office link: the held list of users (version {}) confirmed by {}: applied at the next exchange with the head"
				+ " office", confirmed.getRefusedVersion(), by);
		return true;
	}

	/** Kept for the store's page and the next heartbeat; in the log once while the error stays of the same kind and cause. */
	private Map<String, String> failed(String version, RuntimeException e) {
		Map<String, String> details = new LinkedHashMap<>();
		details.put("kind", PaymentMethodsDownHandler.kind(e).name());
		details.put("cause", NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
		Outcome before = failure;
		if (before == null || !details.equals(before.getDetails())) {
			log.error("Head office link: the head office's users and roles (version {}) could not be written ({}, {}). The store keeps its"
					+ " own and tries again at each heartbeat; this line is written once while the error stays the same.", version,
					details.get("kind"), details.get("cause"));
		}
		Outcome outcome = new Outcome();
		outcome.setRefusedVersion(version);
		outcome.setReason(HeadOfficeHeartbeatDTO.Users.TECHNICAL_ERROR);
		outcome.setDetails(details);
		failure = outcome;
		return details;
	}

	private static StoreUserListDTO read(JsonNode record) {
		try {
			return MAPPER.treeToValue(record, StoreUserListDTO.class);
		} catch (JsonProcessingException e) {
			throw new UserListWriter.Refused(e.getClass().getSimpleName()); // its message quotes the record
		}
	}

	private void track(DownRecordStatus status, String reason, Outcome outcome) {
		records.track(DataDomain.USERS, StoreUserListDTO.CODE, null, status, reason, null, write(outcome));
	}

	private Optional<Outcome> outcome() {
		return records.find(DataDomain.USERS, StoreUserListDTO.CODE).map(DownRecord::getPayload).map(payload -> {
			try {
				return MAPPER.readValue(payload, Outcome.class);
			} catch (JsonProcessingException e) {
				return new Outcome();
			}
		});
	}

	private static String write(Object value) {
		try {
			return MAPPER.writeValueAsString(value);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	// ─── What is told ────────────────────────────────────────────────

	/**
	 * For the heartbeat: the roles and the users of this store and the last outcome, never a password nor a badge's code; null when
	 * the head office has them (the mark it told), does not want them, or when they cannot be read.
	 */
	public HeadOfficeHeartbeatDTO.Users report() {
		HeadOfficeHeartbeatAnswerDTO.Users told = answer;
		if (told == null || told.isOff()) {
			return null;
		}
		try {
			HeadOfficeHeartbeatDTO.Users report = new HeadOfficeHeartbeatDTO.Users();
			Outcome outcome = last;
			if (outcome != null) {
				report.setVersion(handled == null && refused == null ? null : outcome.getVersion());
				report.setUnknownRights(outcome.getUnknownRights().isEmpty() ? null : outcome.getUnknownRights());
			}
			Outcome why = failure != null ? failure : outcome;
			if (why != null && !why.confirmed()) {
				report.setRefusedVersion(why.getRefusedVersion());
				report.setReason(why.getReason());
				report.setDetails(why.getDetails());
			}
			report.setRoles(writer.roleRows());
			report.setRows(writer.userRows());
			report.setMark(SellerListDTO.mark(write(report)));
			return report.getMark().equals(told.getMark()) ? null : report;
		} catch (RuntimeException e) {
			log.debug("Head office link: the users could not be read for the heartbeat: {}", e.getClass().getSimpleName());
			return null;
		}
	}

	/** After a heartbeat: the head office does not know the present users and no heartbeat was asked for them yet, or a switch-off waits a few seconds. */
	public boolean tellSoon() {
		HeadOfficeHeartbeatDTO.Users report = report();
		if (report == null || report.getMark().equals(hurried)) {
			return closing;
		}
		hurried = report.getMark();
		return true;
	}

	/**
	 * For the store's pages: {state, version, receivedAt, conflicts, unknownRights} of the list applied; {reason, details} when REFUSED,
	 * HELD (details.count: how many users the list would switch off) or ERROR. A head office that did not answer since the start:
	 * what the last start left.
	 */
	public Map<String, Object> state() {
		Outcome outcome = outcome().orElse(new Outcome());
		Outcome failed = failure;
		HeadOfficeHeartbeatAnswerDTO.Users told = answer;
		String version = version();
		State state;
		if (heard && told != null && told.isOff()) {
			state = State.HEAD_OFFICE_OFF;
		} else if (version == null) {
			state = outcome.held() ? State.HELD : outcome.confirmed() ? State.WAITING : outcome.getReason() != null ? State.REFUSED
					: outcome.getVersion() != null ? State.RECEIVED
					: heard && (told == null || told.getMark() != null) ? State.HEAD_OFFICE_NOT_READY : State.WAITING;
		} else if (version.equals(handled)) {
			state = State.RECEIVED;
		} else if (failed != null && version.equals(failed.getRefusedVersion())) {
			state = State.ERROR;
		} else {
			state = !version.equals(refused) ? State.WAITING : outcome.held() ? State.HELD : State.REFUSED;
		}
		Map<String, Object> view = new LinkedHashMap<>();
		view.put("state", state);
		view.put("version", outcome.getVersion());
		view.put("receivedAt", outcome.getReceivedAt());
		view.put("conflicts", outcome.getConflicts());
		view.put("unknownRights", outcome.getUnknownRights());
		Outcome why = state == State.ERROR ? failed : state == State.REFUSED || state == State.HELD ? outcome : null;
		if (why != null) {
			view.put("reason", why.getReason());
			view.put("details", why.getDetails());
		}
		return view;
	}
}
