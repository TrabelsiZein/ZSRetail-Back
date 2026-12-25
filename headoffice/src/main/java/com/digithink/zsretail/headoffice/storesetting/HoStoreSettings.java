package com.digithink.zsretail.headoffice.storesetting;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.storesetting.StoreSettingCatalogue;
import com.digithink.zsretail.core.storesetting.StoreSettingRefusal;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.DownDomainProvider;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.digithink.zsretail.headoffice.storesetting.model.HoStoreSetting;
import com.digithink.zsretail.headoffice.storesetting.model.HoStoreSettingReport;
import com.digithink.zsretail.headoffice.storesetting.repository.HoStoreSettingReportRepository;
import com.digithink.zsretail.headoffice.storesetting.repository.HoStoreSettingRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0 (ZEN): the settings a head office sends to its stores (docs/modules/store-settings.md), on the copies down
 * STORE_SETTINGS, one record per setting: only the setting changed is sent, to every store; the feed keeps for each its last
 * change, so a store that comes back gets the last value of each setting it missed, and a new store every value once. A store
 * may change its settings again: nothing here takes that back until the next change, or "send again".
 */
@Service
@ConditionalOnInstallation(Installation.STORE_SETTINGS)
public class HoStoreSettings implements DownDomainProvider {

	private static final Logger log = LoggerFactory.getLogger(HoStoreSettings.class);
	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final HoStoreSettingRepository settings;
	private final HoStoreSettingReportRepository reports;
	private final TransactionTemplate transaction;
	/** Looked up at the call: the feed itself collects the providers, this one included. */
	private final Supplier<CopiesDownFeed> stores;

	public HoStoreSettings(HoStoreSettingRepository settings, HoStoreSettingReportRepository reports,
			ObjectProvider<CopiesDownFeed> stores, PlatformTransactionManager transactions) {
		this.settings = settings;
		this.reports = reports;
		this.stores = stores::getObject;
		this.transaction = new TransactionTemplate(transactions);
	}

	/** The settings set here, by code. */
	public Map<String, HoStoreSetting> all() {
		Map<String, HoStoreSetting> rows = new HashMap<>();
		settings.findAll().forEach(row -> rows.put(row.getCode(), row));
		return rows;
	}

	/** A new value, sent to every store. The value it already has: nothing is sent ("send again" does that). */
	public void change(String code, String value, String user) {
		String checked = StoreSettingCatalogue.checked(code, value);
		transaction.executeWithoutResult(status -> {
			stores.get().lockSequence(DataDomain.STORE_SETTINGS); // one change at a time: what is read next is the last value
			HoStoreSetting row = settings.findByCode(code).orElse(null);
			if (row != null && checked.equals(row.getValue())) {
				return;
			}
			String before = row == null ? null : row.getValue();
			send(row, code, checked, user);
			log.info("Settings of the stores: {} changed by {}: {} -> {}, sent to every store", code, user, before, checked);
		});
	}

	/** The value once more to every store, over what a store changed since. {@link StoreSettingRefusal} NOT_SET without one. */
	public void sendAgain(String code, String user) {
		if (!StoreSettingCatalogue.find(code).isPresent()) {
			throw new StoreSettingRefusal(StoreSettingRefusal.UNKNOWN_SETTING, "Unknown setting " + code + ".", "setting", code);
		}
		transaction.executeWithoutResult(status -> {
			stores.get().lockSequence(DataDomain.STORE_SETTINGS);
			HoStoreSetting row = settings.findByCode(code).orElseThrow(() -> new StoreSettingRefusal(StoreSettingRefusal.NOT_SET,
					"The setting " + code + " has no value at the head office yet.", "setting", code));
			send(row, code, row.getValue(), user);
			log.info("Settings of the stores: {} sent again to every store by {} ({})", code, user, row.getValue());
		});
	}

	/**
	 * The revision follows the clock and always grows: after a head office database restored from a backup, a new change is still
	 * after the ones the stores received before.
	 */
	private void send(HoStoreSetting present, String code, String value, String user) {
		HoStoreSetting row = present == null ? new HoStoreSetting() : present;
		row.setCode(code);
		row.setValue(value);
		row.setRevision(Math.max(row.getRevision() + 1, System.currentTimeMillis()));
		row.setChangedAt(LocalDateTime.now());
		row.setChangedBy(user == null ? "" : user);
		settings.save(row);
		stores.get().recordChange(DataDomain.STORE_SETTINGS, code, StoreTargets.all());
	}

	// ─── The heartbeat ───────────────────────────────────────────────

	/** What a store tells is kept; nothing in it refuses the heartbeat (not kept: the store tells it again). */
	public void reported(Long storeId, HeadOfficeHeartbeatDTO.StoreSettings report) {
		if (report == null || report.getMark() == null || report.getMark().length() > HoStoreSettingReport.MARK_LENGTH) {
			return;
		}
		try {
			transaction.executeWithoutResult(status -> {
				HoStoreSettingReport row = reports.findById(storeId).orElseGet(HoStoreSettingReport::new);
				row.setStoreId(storeId);
				row.setMark(report.getMark());
				row.setReport(write(report));
				row.setReportedAt(LocalDateTime.now());
				reports.save(row);
			});
		} catch (RuntimeException e) {
			log.warn("Settings of the stores: what the store {} told was not kept ({})", storeId, e.getMessage());
		}
	}

	/**
	 * The part of the answer: the last change to pull, and what is known of this store. Not read: neither is told, which never
	 * refuses the heartbeat; the store then pulls nothing and tells its settings again, the next answer has them.
	 */
	public HeadOfficeHeartbeatAnswerDTO.StoreSettings answer(Long storeId) {
		try {
			return new HeadOfficeHeartbeatAnswerDTO.StoreSettings(stores.get().lastVersion(DataDomain.STORE_SETTINGS),
					reports.markOf(storeId).stream().findFirst().orElse(null));
		} catch (RuntimeException e) {
			log.warn("Settings of the stores: not read for the heartbeat of the store {} ({})", storeId, e.getMessage());
			return new HeadOfficeHeartbeatAnswerDTO.StoreSettings(null, null); // not null: null says that none is sent any more
		}
	}

	/** What each store last told, by its id. */
	public Map<Long, HoStoreSettingReport> reports() {
		Map<Long, HoStoreSettingReport> rows = new HashMap<>();
		reports.findAll().forEach(row -> rows.put(row.getStoreId(), row));
		return rows;
	}

	private static String write(Object value) {
		try {
			return MAPPER.writeValueAsString(value);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	// ─── Copies down ─────────────────────────────────────────────────

	@Override
	public DataDomain getDomain() {
		return DataDomain.STORE_SETTINGS;
	}

	@Override
	public Map<String, JsonNode> load(Store store, List<String> codes) {
		Map<String, JsonNode> records = new HashMap<>();
		for (String code : codes) {
			Optional<HoStoreSetting> row = settings.findByCode(code);
			row.ifPresent(setting -> records.put(code,
					MAPPER.valueToTree(new StoreSettingDTO(code, setting.getValue(), setting.getRevision()))));
		}
		return records;
	}

	@Override
	public Map<String, StoreTargets> currentTargets() {
		Map<String, StoreTargets> targets = new HashMap<>();
		settings.findAll().forEach(row -> targets.put(row.getCode(), StoreTargets.all()));
		return targets;
	}
}
