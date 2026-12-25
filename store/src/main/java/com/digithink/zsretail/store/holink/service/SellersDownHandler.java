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
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.seller.SellerListPlan;
import com.digithink.zsretail.core.utils.ErrorTexts;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;
import com.digithink.zsretail.store.seller.service.SellerEvents;
import com.digithink.zsretail.store.seller.service.SellerListWriter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0 (ZEN): the store side of the copies down SELLERS, where the sellers are the head office's (docs/modules/sellers.md, "Sellers
 * from the headoffice"): one record, this store's whole list, written by {@link SellerListWriter} or refused whole. As the payment
 * methods ({@link PaymentMethodsDownHandler}): pulled when a heartbeat answer tells another version than the one applied since the
 * start; each start asks once, so a store that decided itself for a while gets the list back; a head office that does not answer
 * changes nothing; a technical error is tried again at each heartbeat, a refused version with the copies down's own rhythm.
 * <p>
 * A list refused because it left no active seller (a seller is mandatory here) is asked again as soon as one is not mandatory any
 * more. What the store tells: its sellers and the outcome, only while the head office does not have them (the mark it tells back).
 */
@Log4j2
@Component
@ConditionalOnInstallation(Installation.SELLERS_FROM_HEAD_OFFICE)
public class SellersDownHandler implements DownHandler {

	/** What the store's page shows. */
	public enum State {
		RECEIVED, WAITING, REFUSED, ERROR,
		/** The list is not validated at the head office, or the head office is older. */
		HEAD_OFFICE_NOT_READY,
		/** The head office does not manage the sellers (seller.enabled is not true there). */
		HEAD_OFFICE_OFF
	}

	/** The tracking row's payload: the list last applied, and why the last one was refused (reason null: it was not). */
	@Data
	@NoArgsConstructor
	public static class Outcome {
		private String version;
		private LocalDateTime receivedAt;
		private List<SellerListWriter.Conflict> conflicts = new ArrayList<>();
		private String refusedVersion;
		private String reason;
		private Map<String, String> details;
	}

	private static final int TIMEOUT_SECONDS = 60;
	private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

	private final SellerListWriter writer;
	private final SellerEvents events;
	private final DownRecordLog records;
	private final TransactionTemplate transactions;

	/** The sellers' part of the last heartbeat answer, and whether one came since the start. */
	private volatile HeadOfficeHeartbeatAnswerDTO.Sellers answer;
	private volatile boolean heard;

	/** Since the start: the version told when a list was applied, or refused (and whether for want of an active seller). */
	private volatile String handled;
	private volatile String refused;
	private volatile boolean refusedForNoSeller;

	/** The last outcome since the start, for the heartbeat; null: none yet. */
	private volatile Outcome last;
	/** The list could not be written for a technical cause; null: no such error since the last list applied or refused. */
	private volatile Outcome failure;
	/** The mark a heartbeat was already hurried for. */
	private volatile String hurried;

	public SellersDownHandler(SellerListWriter writer, SellerEvents events, DownRecordLog records,
			PlatformTransactionManager transactions) {
		this.writer = writer;
		this.events = events;
		this.records = records;
		this.transactions = new TransactionTemplate(transactions);
		this.transactions.setTimeout(TIMEOUT_SECONDS);
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.SELLERS;
	}

	/** The sellers of a heartbeat answer; null: an older head office. */
	public void announced(HeadOfficeHeartbeatAnswerDTO.Sellers told) {
		if (told != null && told.isOff() && (answer == null || !answer.isOff())) {
			log.warn("Head office link: this store has ownership.sellers=HEAD_OFFICE but its head office does not manage the sellers"
					+ " (seller.enabled is not true there). The store keeps its own and sells with them; they cannot be changed here"
					+ " until one of the two lines is.");
		}
		answer = told;
		heard = true;
	}

	private String version() {
		HeadOfficeHeartbeatAnswerDTO.Sellers told = answer;
		return told == null ? null : told.getVersion();
	}

	@Override
	public boolean active() {
		String version = version();
		return version != null && !version.equals(handled);
	}

	/** To pull at this heartbeat: a version neither applied nor refused; or refused, and a seller is not mandatory any more. */
	public boolean isBehind() {
		return active() && (!version().equals(refused) || refusedForNoSeller && !writer.mandatory());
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
				failed(told != null ? told : version, e);
				throw e;
			}
		}
		return result;
	}

	private void applyOne(JsonNode record, String version, String told, DownApplyResult result) {
		try {
			Outcome applied = new Outcome();
			SellerListWriter.Done done = transactions.execute(status -> {
				SellerListWriter.Done written = writer.apply(read(record));
				if (written.changed()) {
					events.received(version, written.getFrench(), written.getConflicts().size());
				}
				Outcome before = outcome().orElse(new Outcome());
				applied.setVersion(version);
				applied.setReceivedAt(version != null && version.equals(before.getVersion()) && before.getReceivedAt() != null
						? before.getReceivedAt() : LocalDateTime.now().withNano(0));
				applied.setConflicts(written.getConflicts());
				track(DownRecordStatus.APPLIED, null, applied);
				return written;
			});
			last = applied; // after the commit
			handled = told;
			refused = null;
			failure = null;
			for (SellerListWriter.Conflict conflict : done.getConflicts()) {
				log.warn("Head office link: the seller {} ({}) of the head office not applied, this store has the code for {}",
						conflict.getCode(), conflict.getHeadOfficeName(), conflict.getStoreName());
			}
			if (done.changed()) {
				log.info("Head office link: the head office's list of sellers (version {}) applied, {} change(s): {}", version,
						done.getEnglish().size(), String.join("; ", done.getEnglish()));
				result.addApplied();
			} else {
				result.addUnchanged();
			}
		} catch (SellerListWriter.Refused refusal) {
			Outcome outcome = transactions.execute(status -> {
				Outcome kept = outcome().orElse(new Outcome());
				if (version == null || !version.equals(kept.getRefusedVersion()) || !refusal.getReason().equals(kept.getReason())) {
					events.refused(version, refusal.getReason());
				}
				kept.setRefusedVersion(version);
				kept.setReason(refusal.getReason());
				kept.setDetails(new LinkedHashMap<>(refusal.getDetails()));
				track(DownRecordStatus.ERROR, refusal.getMessage(), kept);
				return kept;
			});
			if (handled == null) { // what this start applied, never what an earlier one did
				outcome.setVersion(null);
			}
			last = outcome;
			refused = told;
			refusedForNoSeller = SellerListPlan.NO_ACTIVE_SELLER.equals(refusal.getReason());
			failure = null;
			log.warn("Head office link: the head office's list of sellers (version {}) refused, the store keeps its own: {}", version,
					refusal.getMessage());
			result.addError(SellerListDTO.CODE, refusal.getMessage());
		}
	}

	/** Kept for the store's page and the next heartbeat; in the log once while the error stays of the same kind and cause. */
	private void failed(String version, RuntimeException e) {
		Map<String, String> details = new LinkedHashMap<>();
		details.put("kind", PaymentMethodsDownHandler.kind(e).name());
		details.put("cause", NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
		Outcome before = failure;
		if (before == null || !details.equals(before.getDetails())) {
			log.error("Head office link: the head office's list of sellers (version {}) could not be written. The store keeps its own"
					+ " sellers and tries again at each heartbeat; this line is written once while the error stays the same ({}).",
					version, ErrorTexts.cause(e), e);
		}
		Outcome outcome = new Outcome();
		outcome.setRefusedVersion(version);
		outcome.setReason(HeadOfficeHeartbeatDTO.Sellers.TECHNICAL_ERROR);
		outcome.setDetails(details);
		failure = outcome;
	}

	private static SellerListDTO read(JsonNode record) {
		try {
			return MAPPER.treeToValue(record, SellerListDTO.class);
		} catch (JsonProcessingException e) {
			throw SellerListWriter.unreadable(SalesCopyFinder.cause(e));
		}
	}

	private void track(DownRecordStatus status, String reason, Outcome outcome) {
		records.track(DataDomain.SELLERS, SellerListDTO.CODE, null, status, reason, null, write(outcome));
	}

	private Optional<Outcome> outcome() {
		return records.find(DataDomain.SELLERS, SellerListDTO.CODE).map(DownRecord::getPayload).map(payload -> {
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
	 * For the heartbeat: the sellers of this store and the last outcome; null when the head office has them (the mark it told), does
	 * not want them, or when they cannot be read.
	 */
	public HeadOfficeHeartbeatDTO.Sellers report() {
		HeadOfficeHeartbeatAnswerDTO.Sellers told = answer;
		if (told == null || told.isOff()) {
			return null;
		}
		try {
			HeadOfficeHeartbeatDTO.Sellers report = new HeadOfficeHeartbeatDTO.Sellers();
			Outcome outcome = last;
			if (outcome != null) {
				report.setVersion(outcome.getVersion());
			}
			Outcome why = failure != null ? failure : outcome;
			if (why != null) {
				report.setRefusedVersion(why.getRefusedVersion());
				report.setReason(why.getReason());
				report.setDetails(why.getDetails());
			}
			report.setMandatory(writer.mandatory());
			report.setRows(writer.rows());
			report.setMark(SellerListDTO.mark(write(report)));
			return report.getMark().equals(told.getMark()) ? null : report;
		} catch (RuntimeException e) {
			log.debug("Head office link: the sellers could not be read for the heartbeat: {}", e.toString());
			return null;
		}
	}

	/** After a heartbeat: the head office does not know the present sellers, and no heartbeat was asked for them yet. */
	public boolean tellSoon() {
		HeadOfficeHeartbeatDTO.Sellers report = report();
		if (report == null || report.getMark().equals(hurried)) {
			return false;
		}
		hurried = report.getMark();
		return true;
	}

	/**
	 * For the store's page: {state, version, receivedAt, conflicts} of the list applied; {reason, details} when REFUSED or ERROR. A
	 * head office that did not answer since the start: what the last start left.
	 */
	public Map<String, Object> state() {
		Outcome outcome = outcome().orElse(new Outcome());
		Outcome failed = failure;
		String version = version();
		State state;
		if (heard && answer != null && answer.isOff()) {
			state = State.HEAD_OFFICE_OFF;
		} else if (version == null) {
			state = outcome.getReason() != null ? State.REFUSED : outcome.getVersion() != null ? State.RECEIVED
					: heard ? State.HEAD_OFFICE_NOT_READY : State.WAITING;
		} else if (version.equals(handled)) {
			state = State.RECEIVED;
		} else if (failed != null && version.equals(failed.getRefusedVersion())) {
			state = State.ERROR;
		} else {
			state = version.equals(refused) ? State.REFUSED : State.WAITING;
		}
		Map<String, Object> view = new LinkedHashMap<>();
		view.put("state", state);
		view.put("version", outcome.getVersion());
		view.put("receivedAt", outcome.getReceivedAt());
		view.put("conflicts", outcome.getConflicts());
		Outcome why = state == State.ERROR ? failed : state == State.REFUSED ? outcome : null;
		if (why != null) {
			view.put("reason", why.getReason());
			view.put("details", why.getDetails());
		}
		return view;
	}
}
