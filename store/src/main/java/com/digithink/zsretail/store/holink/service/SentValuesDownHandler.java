package com.digithink.zsretail.store.holink.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.companyinfo.CompanyField;
import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownCursor;
import com.digithink.zsretail.store.holink.model.DownRecord;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.DownRecordRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Values the head office sends and the store may change again: the settings ({@link StoreSettingsDownHandler}, 3.12.0) and the
 * company information ({@link CompanyInfoDownHandler}, 3.13.0), its ERP jobs ({@link StoreJobsDownHandler}, 3.14.0). What they
 * share: what the heartbeat's answer announced, the revision handled kept with each code (hol_down_record: handled once, so nothing received again takes back what the store changed
 * since), and what the store tells of them. A refused revision is not tried again until the head office changes it or sends it again.
 */
public abstract class SentValuesDownHandler implements DownHandler {

	private static final Logger log = LoggerFactory.getLogger(SentValuesDownHandler.class);
	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final int TIMEOUT_SECONDS = 60;
	/** The reason of a refusal without a code. */
	static final String REFUSED = "REFUSED";

	/** The tracking row's payload: the last revision handled, its value, and why it was refused (reason null: it was not). */
	@Data
	@NoArgsConstructor
	public static class Outcome {
		private long revision;
		private String value;
		private String reason;
		private Map<String, Object> params;
		/** 3.14.0, an order to run an ERP job ({@link StoreJobsDownHandler}) the store started: where it is. */
		private HeadOfficeHeartbeatDTO.OrderedRun run;
	}

	private final DownRecordLog records;
	private final DownRecordRepository recordRows;
	private final DownCursorRepository cursors;
	final TransactionTemplate transactions;

	/** This domain's part of the last heartbeat answer; null: this head office sends none, or is not heard since the start. */
	private volatile HeadOfficeHeartbeatAnswerDTO.StoreSettings announced;
	/** The last answer heard had none: this head office no longer sends them, or is older. */
	private volatile boolean off;
	/** The codes not written for a technical cause at the last try: tried again at the next heartbeat. */
	final Map<String, HeadOfficeHeartbeatDTO.Refusal> failed = new ConcurrentHashMap<>();
	/** The mark a heartbeat was asked for at once: once each, whatever the head office does with it. */
	private volatile String hurried;

	SentValuesDownHandler(DownRecordLog records, DownRecordRepository recordRows, DownCursorRepository cursors,
			PlatformTransactionManager transactions) {
		this.records = records;
		this.recordRows = recordRows;
		this.cursors = cursors;
		this.transactions = new TransactionTemplate(transactions);
		this.transactions.setTimeout(TIMEOUT_SECONDS);
	}

	/** Whether this version of the store knows the code. */
	abstract boolean known(String code);

	/** What the store has now, by code, as it is told to the head office. */
	abstract Map<String, String> values();

	/** What the store tells, before what became of the values received and the mark; 3.14.0: a domain may add to it. */
	HeadOfficeHeartbeatDTO.StoreSettings describe() {
		return new HeadOfficeHeartbeatDTO.StoreSettings(null, values(), null, null);
	}

	/** The last answer heard had this domain's part: the head office sends values and wants to know the store's. */
	boolean asked() {
		return announced != null;
	}

	/** This domain's part of a heartbeat answer; null: the head office sends none, or is older. */
	public void announced(HeadOfficeHeartbeatAnswerDTO.StoreSettings answer) {
		announced = answer;
		off = answer == null;
	}

	/**
	 * The last value received from the head office of each code, applied or refused; for the store's own page. Kept in the database,
	 * so the same after a start and while the head office is not reachable. Empty when it no longer sends any.
	 */
	public Map<String, String> lastReceived() {
		Map<String, String> values = new TreeMap<>();
		if (!off) {
			for (DownRecord row : records()) {
				String value = outcome(row).getValue();
				if (value != null && known(row.getRecordCode())) {
					values.put(row.getRecordCode(), value);
				}
			}
		}
		return values;
	}

	private List<DownRecord> records() {
		return recordRows.findByDomainAndStatusIn(getDomain(), Arrays.asList(DownRecordStatus.values()));
	}

	/** Once a value was set at the head office. */
	@Override
	public boolean active() {
		HeadOfficeHeartbeatAnswerDTO.StoreSettings last = announced;
		return last != null && last.getVersion() != null;
	}

	/** The head office has a change this store does not have (or its database was restored: the cursor is after its last one). */
	public boolean isBehind() {
		HeadOfficeHeartbeatAnswerDTO.StoreSettings last = announced;
		return last != null && last.getVersion() != null && !String.valueOf(last.getVersion())
				.equals(cursors.findByDomain(getDomain()).map(DownCursor::getCursorValue).orElse("").trim());
	}

	/** The head office's page shows them, value by value, with the reason in words. */
	@Override
	public boolean tracked() {
		return false;
	}

	// ─── What is received ────────────────────────────────────────────

	static StoreSettingDTO read(JsonNode record) {
		try {
			return MAPPER.treeToValue(record, StoreSettingDTO.class);
		} catch (JsonProcessingException e) {
			throw new IllegalArgumentException("unreadable value " + record.path("code"), e);
		}
	}

	/** Handled already: what the store changed since stays. */
	boolean handled(StoreSettingDTO received) {
		Outcome before = records.find(getDomain(), received.getCode()).map(SentValuesDownHandler::outcome).orElse(null);
		return before != null && before.getRevision() >= received.getRevision();
	}

	/** The reason kept with the last revision of a code; null: applied, or none received. */
	String reasonOf(String code) {
		return records.find(getDomain(), code).map(SentValuesDownHandler::outcome).map(Outcome::getReason).orElse(null);
	}

	/** The last value received of these codes, as it came; none: never received. */
	List<StoreSettingDTO> last(List<String> codes) {
		List<StoreSettingDTO> kept = new ArrayList<>();
		for (String code : codes) {
			records.find(getDomain(), code).map(SentValuesDownHandler::outcome).filter(outcome -> outcome.getValue() != null)
					.ifPresent(outcome -> kept.add(new StoreSettingDTO(code, outcome.getValue(), outcome.getRevision())));
		}
		return kept;
	}

	/** Received and kept for later: tried again by {@link #retry}, told with the reason SESSION_OPEN. In the caller's transaction. */
	void trackWaiting(StoreSettingDTO received, String value) {
		Outcome outcome = new Outcome();
		outcome.setRevision(received.getRevision());
		outcome.setValue(value);
		outcome.setReason(HeadOfficeHeartbeatDTO.StoreSettings.SESSION_OPEN);
		records.track(getDomain(), received.getCode(), null, DownRecordStatus.WAITING, "waiting: a session is open", null, write(outcome));
	}

	/** The revision handled, in the caller's transaction: {@code value} as it is told; {@code refusal} null: applied. */
	void track(StoreSettingDTO received, String value, IllegalStateException refusal) {
		Outcome outcome = new Outcome();
		outcome.setRevision(received.getRevision());
		outcome.setValue(value);
		if (refusal != null) {
			CodedRefusal coded = refusal instanceof CodedRefusal ? (CodedRefusal) refusal : null;
			outcome.setReason(coded == null ? REFUSED : coded.getCode());
			outcome.setParams(coded == null ? null : coded.getParams());
		}
		records.track(getDomain(), received.getCode(), null, refusal == null ? DownRecordStatus.APPLIED : DownRecordStatus.ERROR,
				refusal == null ? null : refusal.getMessage(), null, write(outcome));
	}

	/** 3.14.0: a run asked for and started, where it is now; in the caller's transaction. */
	void trackRun(StoreSettingDTO received, HeadOfficeHeartbeatDTO.OrderedRun run) {
		Outcome outcome = new Outcome();
		outcome.setRevision(received.getRevision());
		outcome.setValue(received.getValue());
		outcome.setRun(run);
		records.track(getDomain(), received.getCode(), null, DownRecordStatus.APPLIED, null, null, write(outcome));
	}

	/** 3.14.0: code to the last run asked for, without the refused ones. */
	Map<String, HeadOfficeHeartbeatDTO.OrderedRun> runs() {
		Map<String, HeadOfficeHeartbeatDTO.OrderedRun> runs = new TreeMap<>();
		for (DownRecord row : records()) {
			HeadOfficeHeartbeatDTO.OrderedRun run = outcome(row).getRun();
			if (run != null) {
				runs.put(row.getRecordCode(), run);
			}
		}
		return runs;
	}

	/** Not written for a technical cause; true the first time, while it stays. */
	boolean failed(String code) {
		return failed.put(code, new HeadOfficeHeartbeatDTO.Refusal(HeadOfficeHeartbeatDTO.StoreSettings.TECHNICAL_ERROR, null,
				null)) == null;
	}

	private static Outcome outcome(DownRecord row) {
		try {
			return MAPPER.readValue(row.getPayload(), Outcome.class);
		} catch (JsonProcessingException | IllegalArgumentException e) {
			return new Outcome();
		}
	}

	// ─── What is told ────────────────────────────────────────────────

	/**
	 * For the heartbeat: the values of this store and what became of the ones received; null when the head office has them (the
	 * mark it told), when it did not say it wants them, or when they cannot be read.
	 */
	public HeadOfficeHeartbeatDTO.StoreSettings report() {
		HeadOfficeHeartbeatAnswerDTO.StoreSettings last = announced;
		if (last == null) {
			return null;
		}
		try {
			HeadOfficeHeartbeatDTO.StoreSettings present = present();
			return present.getMark().equals(last.getMark()) ? null : present;
		} catch (RuntimeException e) {
			log.debug("Head office link: the {} could not be read for the heartbeat: {}", getDomain(), e.toString());
			return null;
		}
	}

	/** After a heartbeat: the head office does not know the present values, and no heartbeat was asked for them yet. */
	public boolean tellSoon() {
		HeadOfficeHeartbeatDTO.StoreSettings report = report();
		if (report == null || report.getMark().equals(hurried)) {
			return false;
		}
		hurried = report.getMark();
		return true;
	}

	private HeadOfficeHeartbeatDTO.StoreSettings present() {
		Map<String, Long> received = new TreeMap<>();
		Map<String, HeadOfficeHeartbeatDTO.Refusal> refused = new TreeMap<>();
		for (DownRecord row : records()) {
			Outcome outcome = outcome(row);
			received.put(row.getRecordCode(), outcome.getRevision());
			if (outcome.getReason() != null) {
				refused.put(row.getRecordCode(), new HeadOfficeHeartbeatDTO.Refusal(outcome.getReason(), row.getReason(),
						outcome.getParams() == null ? null : new TreeMap<>(outcome.getParams())));
			}
		}
		refused.putAll(failed);
		HeadOfficeHeartbeatDTO.StoreSettings report = describe();
		report.setReceived(received);
		report.setRefused(refused);
		report.setMark(CompanyField.mark(write(report)));
		return report;
	}

	private static String write(Object value) {
		try {
			return MAPPER.writeValueAsString(value);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}
}
