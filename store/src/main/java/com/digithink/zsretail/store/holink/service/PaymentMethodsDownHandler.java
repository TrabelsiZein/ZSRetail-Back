package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLTimeoutException;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.utils.ErrorTexts;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0 (ZEN): the store side of the copies down PAYMENT_METHODS, where the payment methods are the head office's: one record,
 * the whole list, written by {@link PaymentMethodListWriter} or refused whole. The store never gives up its own methods before it
 * holds the list: a head office that does not answer changes nothing.
 * <p>
 * Pulled when the head office tells, in a heartbeat answer, a version other than the one applied since the start (another, not a
 * higher one: a list put back by a backup counts). Nothing is remembered across a restart, so each start asks for the list once:
 * a store that decided itself for a while gets the head office's list back. A refused version is asked again with the 30 minutes
 * of the copies down or "Run now", not at each heartbeat.
 * <p>
 * A list that could not be written for a technical cause (the store's database: a deadlock, a timeout, a constraint) is not a
 * refusal: asked again at each heartbeat. Meanwhile the store's page and the head office say ERROR with a short reason
 * (TECHNICAL_ERROR, {kind, error}), and the log has one line for the error, not one per heartbeat. Kept in memory only: gone at
 * the next list applied or refused, and at a restart.
 */
@Log4j2
@Component
@ConditionalOnInstallation(Installation.PAYMENT_METHODS_FROM_HEAD_OFFICE)
public class PaymentMethodsDownHandler implements DownHandler {

	/** What the store's page and the head office show. */
	public enum State {
		RECEIVED, WAITING, REFUSED, ERROR, HEAD_OFFICE_NOT_READY,
		/** The head office does not manage the payment methods (paymentmethod.enabled is not true there). */
		HEAD_OFFICE_OFF
	}

	/** The reason told for a list not written for a technical cause. */
	public static final String TECHNICAL_ERROR = HeadOfficeHeartbeatDTO.PaymentMethods.TECHNICAL_ERROR;

	/** What kind of technical cause, for the screens' words. */
	public enum ErrorKind {
		DEADLOCK, TIMEOUT, CONSTRAINT, OTHER
	}

	static final int ERROR_TEXT_LENGTH = 200;

	/** The tracking row's payload: the list last applied, and why the last one was refused (reason null: it was not). */
	@Data
	@NoArgsConstructor
	public static class Outcome {
		private String version;
		private LocalDateTime receivedAt;
		private String refusedVersion;
		private String reason;
		private Map<String, String> details;
	}

	private static final int TIMEOUT_SECONDS = 60;
	private static final ObjectMapper MAPPER = new ObjectMapper()
			.registerModule(new JavaTimeModule());

	private final PaymentMethodListWriter writer;
	/** The "Journal des événements": what a list replaced (one event). */
	private final ObjectProvider<AdminEvents> events;
	private final DownRecordLog records;
	private final TransactionTemplate transactions;

	/** The version last told by the head office, and whether it answered since the start. */
	private volatile String announced;
	private volatile boolean heard;
	/** The head office's last answer: it does not manage the payment methods. */
	private volatile boolean off;

	/** Since the start: the version told when a list was applied, or refused. */
	private volatile String handled;
	private volatile String refused;

	/** The last outcome since the start, for the heartbeat; null: none yet. */
	private volatile Outcome last;

	/**
	 * The list could not be written for a technical cause: the version tried (refusedVersion), TECHNICAL_ERROR, {kind, error}.
	 * null: no such error since the last list applied or refused.
	 */
	private volatile Outcome failure;
	private volatile int failedTries;
	private volatile int failuresLogged;

	/** Without the "Journal des événements": the tests of what the handler does with a list. */
	public PaymentMethodsDownHandler(PaymentMethodListWriter writer, DownRecordLog records,
			PlatformTransactionManager transactions) {
		this(writer, records, transactions, null);
	}

	@Autowired
	public PaymentMethodsDownHandler(PaymentMethodListWriter writer, DownRecordLog records,
			PlatformTransactionManager transactions, ObjectProvider<AdminEvents> events) {
		this.events = events;
		this.writer = writer;
		this.records = records;
		this.transactions = new TransactionTemplate(transactions);
		this.transactions.setTimeout(TIMEOUT_SECONDS);
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.PAYMENT_METHODS;
	}

	/** The paymentMethodsVersion of a heartbeat answer; null: the list is not validated, or the head office is older. */
	public void announced(String version) {
		announced(version, false);
	}

	/**
	 * The same, with "this head office does not manage the payment methods" ({@code headOfficeOff}, no version then): nothing is
	 * asked, the store keeps the methods it has and sells with them; its page says why it is read only.
	 */
	public void announced(String version, boolean headOfficeOff) {
		if (headOfficeOff && !off) {
			log.warn("Head office link: this store has ownership.payment-methods=HEAD_OFFICE but its head office does not manage the"
					+ " payment methods (paymentmethod.enabled is not true there). The store keeps its own and sells with them; they"
					+ " cannot be changed here until one of the two lines is.");
		}
		off = headOfficeOff;
		announced = version;
		heard = true;
	}

	@Override
	public boolean active() {
		return announced != null && !announced.equals(handled);
	}

	/** To pull at this heartbeat: a version neither applied nor refused. */
	public boolean isBehind() {
		return active() && !announced.equals(refused);
	}

	/** One record: its place in the changes is of no use, the version says it. */
	@Override
	public boolean fromTheStart() {
		return true;
	}

	/**
	 * Throws when the store cannot write (the database): the list is asked again at the next heartbeat, and the error is kept
	 * for the store's page and the head office ({@link #failed}).
	 */
	@Override
	public DownApplyResult apply(List<JsonNode> page, List<String> removed) {
		DownApplyResult result = DownApplyResult.none();
		String told = announced;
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

	/** One list, applied or refused; a technical error is thrown as it is, and then nothing here says the list was applied. */
	private void applyOne(JsonNode record, String version, String told, DownApplyResult result) {
		try {
			Outcome applied = new Outcome();
			PaymentMethodListTrace trace = transactions.execute(status -> {
				PaymentMethodListTrace written = writer.apply(read(record));
				traced(version, written);
				Outcome before = outcome().orElse(new Outcome());
				applied.setVersion(version);
				applied.setReceivedAt(version != null && version.equals(before.getVersion()) && before.getReceivedAt() != null
						? before.getReceivedAt() : LocalDateTime.now().withNano(0));
				track(DownRecordStatus.APPLIED, null, applied);
				return written;
			});
			last = applied; // after the commit: a list whose transaction failed was not applied
			handled = told;
			refused = null;
			worksAgain(version);
			boolean changed = trace != null;
			if (changed) { // one line, with everything it replaced; nothing when the list changed nothing
				log.info("Head office link: the head office's list of payment methods (version {}) applied, {} change(s): {}",
						version, trace.english().size(), String.join("; ", trace.english()));
			}
			if (changed) {
				result.addApplied();
			} else {
				result.addUnchanged();
			}
		} catch (PaymentMethodListRefused refusal) {
			Outcome outcome = transactions.execute(status -> {
				Outcome kept = outcome().orElse(new Outcome());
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
			worksAgain(version);
			result.addError(PaymentMethodListDTO.CODE, refusal.getMessage());
		}
	}

	/** One event for a list that changed something, written after the list's commit (EventLog); never stops the list. */
	private void traced(String version, PaymentMethodListTrace trace) {
		AdminEvents journal = events == null || trace == null ? null : events.getIfAvailable();
		if (journal != null) {
			journal.paymentMethodsReceived(version, trace.french());
		}
	}

	// ─── A technical error ───────────────────────────────────────────

	/** Kept for the store's page and the next heartbeat; in the log once while the error stays of the same kind and cause. */
	private void failed(String version, RuntimeException e) {
		Map<String, String> details = new LinkedHashMap<>();
		details.put("kind", kind(e).name());
		details.put("cause", NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
		Outcome before = failure;
		boolean same = before != null && details.equals(sameError(before.getDetails()));
		details.put("error", cut(ErrorTexts.cause(e)));
		Outcome outcome = new Outcome();
		outcome.setRefusedVersion(version);
		outcome.setReason(TECHNICAL_ERROR);
		outcome.setDetails(details);
		failedTries++;
		if (same) {
			log.debug("Head office link: the list of payment methods {} still not written ({})", version, details.get("error"));
		} else {
			failuresLogged++;
			log.error("Head office link: the head office's list of payment methods (version {}) could not be written. The store"
					+ " keeps its own payment methods and tries again at each heartbeat; this line is written once while the error"
					+ " stays the same.", version, e);
		}
		failure = outcome;
	}

	/** A list applied or refused after technical errors: one line, and nothing more is told of them. */
	private void worksAgain(String version) {
		if (failure != null) {
			log.info("Head office link: the list of payment methods {} handled after {} failed tries", version, failedTries);
		}
		failure = null;
		failedTries = 0;
	}

	/** The kind and the cause's class: the text changes with each deadlock (its process number). */
	private static Map<String, String> sameError(Map<String, String> details) {
		Map<String, String> same = new LinkedHashMap<>();
		same.put("kind", details.get("kind"));
		same.put("cause", details.get("cause"));
		return same;
	}

	static ErrorKind kind(Throwable e) {
		ErrorKind found = ErrorKind.OTHER;
		for (Throwable cause = e; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
			String text = String.valueOf(cause.getMessage()).toLowerCase(java.util.Locale.ROOT);
			if (cause instanceof PessimisticLockingFailureException || text.contains("deadlock")
					|| cause instanceof SQLException && ((SQLException) cause).getErrorCode() == SQL_SERVER_DEADLOCK) {
				return ErrorKind.DEADLOCK;
			}
			if (cause instanceof TransactionTimedOutException || cause instanceof QueryTimeoutException
					|| cause instanceof SQLTimeoutException || text.contains("timed out") || text.contains("timeout")) {
				found = ErrorKind.TIMEOUT;
			} else if (found == ErrorKind.OTHER && (cause instanceof DataIntegrityViolationException
					|| cause instanceof SQLIntegrityConstraintViolationException
					|| cause instanceof org.hibernate.exception.ConstraintViolationException)) {
				found = ErrorKind.CONSTRAINT;
			}
		}
		return found;
	}

	private static final int SQL_SERVER_DEADLOCK = 1205;

	private static String cut(String text) {
		String oneLine = String.valueOf(text).replaceAll("\\s+", " ").trim();
		return oneLine.length() <= ERROR_TEXT_LENGTH ? oneLine : oneLine.substring(0, ERROR_TEXT_LENGTH - 1) + "…";
	}

	/** Tests: how many technical errors were written in the log since the start (the others were the same again). */
	int failuresLogged() {
		return failuresLogged;
	}

	private static PaymentMethodListDTO read(JsonNode record) {
		try {
			return MAPPER.treeToValue(record, PaymentMethodListDTO.class);
		} catch (JsonProcessingException e) {
			throw PaymentMethodListWriter.unreadable(SalesCopyFinder.cause(e));
		}
	}

	private void track(DownRecordStatus status, String reason, Outcome outcome) {
		try {
			records.track(DataDomain.PAYMENT_METHODS, PaymentMethodListDTO.CODE, null, status, reason, null,
					MAPPER.writeValueAsString(outcome));
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	private Optional<Outcome> outcome() {
		return records.find(DataDomain.PAYMENT_METHODS, PaymentMethodListDTO.CODE).map(DownRecord::getPayload).map(payload -> {
			try {
				return MAPPER.readValue(payload, Outcome.class);
			} catch (JsonProcessingException e) {
				return new Outcome();
			}
		});
	}

	/** What the next heartbeat tells the head office; empty until this start applied or refused a list. No query. */
	public HeadOfficeHeartbeatDTO.PaymentMethods report() {
		HeadOfficeHeartbeatDTO.PaymentMethods report = new HeadOfficeHeartbeatDTO.PaymentMethods();
		Outcome outcome = last;
		if (outcome != null) {
			report.setVersion(outcome.getVersion());
			report.setRefusedVersion(outcome.getRefusedVersion());
			report.setReason(outcome.getReason());
			report.setDetails(outcome.getDetails());
		}
		Outcome failed = failure;
		if (failed != null) { // the last thing that happened: the version it tried, and why it is not written
			report.setRefusedVersion(failed.getRefusedVersion());
			report.setReason(failed.getReason());
			report.setDetails(failed.getDetails());
		}
		try {
			report.setCodes(writer.fixedCodes());
		} catch (RuntimeException e) { // the heartbeat leaves without them: the head office keeps what it knew
			log.debug("Head office link: the codes of the fixed payment methods could not be read: {}", e.toString());
		}
		return report;
	}

	/**
	 * For the store's page: {state, version, receivedAt} of the list applied, {reason, details} when REFUSED or ERROR (the
	 * present list not written for a technical cause: TECHNICAL_ERROR, {kind, error}). A head office that did not answer since the
	 * start: what the last start left.
	 */
	public Map<String, Object> state() {
		Outcome outcome = outcome().orElse(new Outcome());
		Outcome failed = failure;
		if (failed != null && announced != null && announced.equals(failed.getRefusedVersion()) && !announced.equals(handled)) {
			Map<String, Object> answer = new LinkedHashMap<>();
			answer.put("state", State.ERROR);
			answer.put("version", outcome.getVersion());
			answer.put("receivedAt", outcome.getReceivedAt());
			answer.put("reason", failed.getReason());
			answer.put("details", failed.getDetails());
			return answer;
		}
		State state;
		if (off) {
			state = State.HEAD_OFFICE_OFF;
		} else if (!heard || announced == null) {
			state = outcome.getReason() != null ? State.REFUSED : outcome.getVersion() != null ? State.RECEIVED
					: heard ? State.HEAD_OFFICE_NOT_READY : State.WAITING;
		} else {
			state = announced.equals(handled) ? State.RECEIVED : announced.equals(refused) ? State.REFUSED : State.WAITING;
		}
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("state", state);
		answer.put("version", outcome.getVersion());
		answer.put("receivedAt", outcome.getReceivedAt());
		if (state == State.REFUSED) {
			answer.put("reason", outcome.getReason());
			answer.put("details", outcome.getDetails());
		}
		return answer;
	}
}
