package com.digithink.zsretail.store.holink.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.storesetting.StoreSettingCatalogue;
import com.digithink.zsretail.core.storesetting.StoreSettingRefusal;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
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
 * 3.12.0 (ZEN): the store side of the copies down STORE_SETTINGS, the settings the head office sends (docs/modules/
 * store-settings.md). Each setting in its own transaction, by the path of the General setup page
 * ({@link GeneralSetupService#updateFromHeadOffice}): one refused does not stop the others. The revision applied or refused is
 * kept with it (hol_down_record): a revision is handled once, so nothing received again can take back what the store's
 * administrator changed since. A refused one is not tried again until the head office changes it or sends it again.
 * <p>
 * Active only once the head office said, in a heartbeat answer, that it sends settings ({@link #announced}).
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
public class StoreSettingsDownHandler implements DownHandler {

	private static final Logger log = LoggerFactory.getLogger(StoreSettingsDownHandler.class);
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
	}

	private final GeneralSetupService settings;
	private final GeneralSetupRepository rows;
	private final DownRecordLog records;
	private final DownRecordRepository recordRows;
	private final DownCursorRepository cursors;
	private final TransactionTemplate transactions;

	/** The storeSettings of the last heartbeat answer; null: this head office sends no setting, or is not heard since the start. */
	private volatile HeadOfficeHeartbeatAnswerDTO.StoreSettings announced;
	/** The last answer heard had none: this head office no longer sends settings, or is older. */
	private volatile boolean off;
	/** The settings not written for a technical cause at the last try: tried again at the next heartbeat. */
	private final Map<String, HeadOfficeHeartbeatDTO.Refusal> failed = new ConcurrentHashMap<>();
	/** The mark a heartbeat was asked for at once: once each, whatever the head office does with it. */
	private volatile String hurried;

	public StoreSettingsDownHandler(GeneralSetupService settings, GeneralSetupRepository rows, DownRecordLog records,
			DownRecordRepository recordRows, DownCursorRepository cursors, PlatformTransactionManager transactions) {
		this.settings = settings;
		this.rows = rows;
		this.records = records;
		this.recordRows = recordRows;
		this.cursors = cursors;
		this.transactions = new TransactionTemplate(transactions);
		this.transactions.setTimeout(TIMEOUT_SECONDS);
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.STORE_SETTINGS;
	}

	/** The storeSettings of a heartbeat answer; null: the head office sends none, or is older. */
	public void announced(HeadOfficeHeartbeatAnswerDTO.StoreSettings answer) {
		announced = answer;
		off = answer == null;
	}

	/**
	 * The last value received from the head office of each setting, applied or refused, by code; for the store's General setup page.
	 * Kept in the database, so the same after a start and while the head office is not reachable. Empty when it no longer sends any.
	 */
	public Map<String, String> lastReceived() {
		Map<String, String> values = new TreeMap<>();
		if (!off) {
			for (DownRecord row : records()) {
				String value = outcome(row).getValue();
				if (value != null && StoreSettingCatalogue.find(row.getRecordCode()).isPresent()) {
					values.put(row.getRecordCode(), value);
				}
			}
		}
		return values;
	}

	private List<DownRecord> records() {
		return recordRows.findByDomainAndStatusIn(DataDomain.STORE_SETTINGS, Arrays.asList(DownRecordStatus.values()));
	}

	/** Once a setting was set at the head office. */
	@Override
	public boolean active() {
		HeadOfficeHeartbeatAnswerDTO.StoreSettings last = announced;
		return last != null && last.getVersion() != null;
	}

	/** The head office has a change this store does not have (or its database was restored: the cursor is after its last one). */
	public boolean isBehind() {
		HeadOfficeHeartbeatAnswerDTO.StoreSettings last = announced;
		return last != null && last.getVersion() != null && !String.valueOf(last.getVersion())
				.equals(cursors.findByDomain(DataDomain.STORE_SETTINGS).map(DownCursor::getCursorValue).orElse("").trim());
	}

	/** The head office's page shows them, setting by setting, with the reason in words. */
	@Override
	public boolean tracked() {
		return false;
	}

	// ─── What is received ────────────────────────────────────────────

	/** Throws at the end when one could not be written (the database): the page is pulled again, the others are not done twice. */
	@Override
	public DownApplyResult apply(List<JsonNode> page, List<String> removed) {
		DownApplyResult result = DownApplyResult.none();
		RuntimeException technical = null;
		for (JsonNode record : page) {
			String code = record.path("code").asText("?");
			try {
				one(read(record), result);
				failed.remove(code);
			} catch (RuntimeException e) {
				if (failed.put(code, new HeadOfficeHeartbeatDTO.Refusal(HeadOfficeHeartbeatDTO.StoreSettings.TECHNICAL_ERROR, null,
						null)) == null) { // once while it stays
					log.error("Head office link: the setting {} of the head office could not be written; tried again at each"
							+ " heartbeat", code, e);
				}
				technical = e;
			}
		}
		if (technical != null) {
			throw technical;
		}
		return result;
	}

	private static StoreSettingDTO read(JsonNode record) {
		try {
			return MAPPER.treeToValue(record, StoreSettingDTO.class);
		} catch (JsonProcessingException e) {
			throw new IllegalArgumentException("unreadable setting " + record, e);
		}
	}

	private void one(StoreSettingDTO received, DownApplyResult result) {
		String code = received.getCode();
		try {
			Boolean changed = transactions.execute(status -> applied(received));
			if (Boolean.TRUE.equals(changed)) {
				log.info("Head office link: the setting {} is now '{}', sent by the head office", code, received.getValue());
				result.addApplied();
			} else {
				result.addUnchanged();
			}
		} catch (Refused e) {
			transactions.executeWithoutResult(status -> track(code, DownRecordStatus.ERROR, e.getMessage(),
					outcome(received, e)));
			log.warn("Head office link: the setting {} = '{}' of the head office refused, the store keeps its own ({})", code,
					received.getValue(), e.getMessage());
			result.addError(code, e.getMessage());
		}
	}

	/** Whether the store's value changed. {@link Refused}: nothing written. */
	private boolean applied(StoreSettingDTO received) {
		String code = received.getCode();
		Outcome before = records.find(DataDomain.STORE_SETTINGS, code).map(StoreSettingsDownHandler::outcome).orElse(null);
		if (before != null && before.getRevision() >= received.getRevision()) {
			return false; // handled already: what the store changed since stays
		}
		try {
			String value = StoreSettingCatalogue.checked(code, received.getValue());
			GeneralSetup row = settings.findByCode(code);
			if (row == null) {
				throw new StoreSettingRefusal(StoreSettingRefusal.SETTING_ABSENT, "This store has no setting " + code
						+ " (its function is off in the store's file).", "setting", code);
			}
			track(code, DownRecordStatus.APPLIED, null, outcome(received, null));
			if (StoreSettingCatalogue.same(code, row.getValeur(), value)) {
				return false;
			}
			settings.updateFromHeadOffice(code, value);
			return true;
		} catch (IllegalStateException e) { // the refusal of a check, as the General setup page answers it
			throw new Refused(e);
		} catch (RuntimeException e) {
			throw e;
		} catch (Exception e) {
			throw new IllegalArgumentException(e);
		}
	}

	/** Undoes the setting's transaction. */
	private static final class Refused extends RuntimeException {
		private static final long serialVersionUID = 1L;

		Refused(IllegalStateException cause) {
			super(cause.getMessage(), cause);
		}
	}

	private static Outcome outcome(StoreSettingDTO received, Refused refused) {
		Outcome outcome = new Outcome();
		outcome.setRevision(received.getRevision());
		outcome.setValue(received.getValue() == null ? "" : received.getValue().trim());
		if (refused != null) {
			CodedRefusal coded = refused.getCause() instanceof CodedRefusal ? (CodedRefusal) refused.getCause() : null;
			outcome.setReason(coded == null ? REFUSED : coded.getCode());
			outcome.setParams(coded == null ? null : coded.getParams());
		}
		return outcome;
	}

	private static Outcome outcome(DownRecord row) {
		try {
			return MAPPER.readValue(row.getPayload(), Outcome.class);
		} catch (JsonProcessingException | IllegalArgumentException e) {
			return new Outcome();
		}
	}

	private void track(String code, DownRecordStatus status, String reason, Outcome outcome) {
		records.track(DataDomain.STORE_SETTINGS, code, null, status, reason, null, write(outcome));
	}

	// ─── What is told ────────────────────────────────────────────────

	/**
	 * For the heartbeat: the settings of this store and what became of the ones received; null when the head office has them (the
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
			log.debug("Head office link: the settings could not be read for the heartbeat: {}", e.toString());
			return null;
		}
	}

	/** After a heartbeat: the head office does not know the present settings, and no heartbeat was asked for them yet. */
	public boolean tellSoon() {
		HeadOfficeHeartbeatDTO.StoreSettings report = report();
		if (report == null || report.getMark().equals(hurried)) {
			return false;
		}
		hurried = report.getMark();
		return true;
	}

	private HeadOfficeHeartbeatDTO.StoreSettings present() {
		Map<String, String> values = new TreeMap<>();
		for (GeneralSetup row : rows.findAll()) {
			if (StoreSettingCatalogue.find(row.getCode()).isPresent()) {
				values.put(row.getCode(), row.getValeur() == null ? "" : row.getValeur());
			}
		}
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
		HeadOfficeHeartbeatDTO.StoreSettings report = new HeadOfficeHeartbeatDTO.StoreSettings(null, values, received, refused);
		report.setMark(mark(write(report)));
		return report;
	}

	private static String mark(String content) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
			StringBuilder mark = new StringBuilder();
			for (int i = 0; i < 8; i++) {
				mark.append(String.format("%02x", hash[i]));
			}
			return mark.toString();
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String write(Object value) {
		try {
			return MAPPER.writeValueAsString(value);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}
}
