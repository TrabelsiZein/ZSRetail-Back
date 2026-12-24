package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): the store side of the copies down PAYMENT_METHODS, where the payment methods are the head office's: one record,
 * the whole list, written by {@link PaymentMethodListWriter} or refused whole. The store never gives up its own methods before it
 * holds the list: a head office that does not answer changes nothing.
 * <p>
 * Pulled when the head office tells, in a heartbeat answer, a version other than the one applied since the start (another, not a
 * higher one: a list put back by a backup counts). Nothing is remembered across a restart, so each start asks for the list once:
 * a store that decided itself for a while gets the head office's list back. A refused version is asked again with the 30 minutes
 * of the copies down or "Run now", not at each heartbeat.
 */
@Component
@ConditionalOnInstallation(Installation.PAYMENT_METHODS_FROM_HEAD_OFFICE)
public class PaymentMethodsDownHandler implements DownHandler {

	/** What the store's page and the head office show. */
	public enum State {
		RECEIVED, WAITING, REFUSED, HEAD_OFFICE_NOT_READY
	}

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
	private final DownRecordLog records;
	private final TransactionTemplate transactions;

	/** The version last told by the head office, and whether it answered since the start. */
	private volatile String announced;
	private volatile boolean heard;

	/** Since the start: the version told when a list was applied, or refused. */
	private volatile String handled;
	private volatile String refused;

	/** The last outcome since the start, for the heartbeat; null: none yet. */
	private volatile Outcome last;

	public PaymentMethodsDownHandler(PaymentMethodListWriter writer, DownRecordLog records,
			PlatformTransactionManager transactions) {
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

	/** Throws when the store cannot write (the database): the list is asked again at the next heartbeat. */
	@Override
	public DownApplyResult apply(List<JsonNode> page, List<String> removed) {
		DownApplyResult result = DownApplyResult.none();
		String told = announced;
		for (JsonNode record : page) {
			String version = record.path("version").asText(null);
			try {
				boolean changed = transactions.execute(status -> {
					boolean written = writer.write(read(record));
					Outcome applied = new Outcome();
					Outcome before = outcome().orElse(new Outcome());
					applied.setVersion(version);
					applied.setReceivedAt(version != null && version.equals(before.getVersion()) && before.getReceivedAt() != null
							? before.getReceivedAt() : LocalDateTime.now().withNano(0));
					track(DownRecordStatus.APPLIED, null, applied);
					last = applied;
					return written;
				});
				handled = told;
				refused = null;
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
				result.addError(PaymentMethodListDTO.CODE, refusal.getMessage());
			}
		}
		return result;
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
		return report;
	}

	/**
	 * For the store's page: {state, version, receivedAt} of the list applied, {reason, details} when REFUSED. A head office that
	 * did not answer since the start: what the last start left.
	 */
	public Map<String, Object> state() {
		Outcome outcome = outcome().orElse(new Outcome());
		State state;
		if (!heard || announced == null) {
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
