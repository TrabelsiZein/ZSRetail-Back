package com.digithink.zsretail.headoffice.storesetting;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.companyinfo.CompanyField;
import com.digithink.zsretail.core.companyinfo.CompanyFieldRefusal;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.DownDomainProvider;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.digithink.zsretail.headoffice.storesetting.model.HoCompanyInfo;
import com.digithink.zsretail.headoffice.storesetting.model.HoCompanyInfoReport;
import com.digithink.zsretail.headoffice.storesetting.model.HoStoreSettingReport;
import com.digithink.zsretail.headoffice.storesetting.repository.HoCompanyInfoReportRepository;
import com.digithink.zsretail.headoffice.storesetting.repository.HoCompanyInfoRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.13.0: the company information a head office sends to its stores (docs/modules/store-company-info.md), as the settings
 * ({@link HoStoreSettings}): one record per field on the copies down COMPANY_INFO, only the fields changed are sent, to every
 * store; a store that comes back gets the last value of each one it missed, a new store every value once. Its own domain: a store
 * of before never asks for it. The logo travels in its record alone, once per change; the heartbeats have its mark.
 */
@Service
@ConditionalOnInstallation(Installation.COMPANY_INFO)
public class HoCompanyInfos implements DownDomainProvider {

	private static final Logger log = LoggerFactory.getLogger(HoCompanyInfos.class);
	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final HoCompanyInfoRepository fields;
	private final HoCompanyInfoReportRepository reports;
	private final TransactionTemplate transaction;
	/** Looked up at the call: the feed itself collects the providers, this one included. */
	private final Supplier<CopiesDownFeed> stores;

	public HoCompanyInfos(HoCompanyInfoRepository fields, HoCompanyInfoReportRepository reports,
			ObjectProvider<CopiesDownFeed> stores, PlatformTransactionManager transactions) {
		this.fields = fields;
		this.reports = reports;
		this.stores = stores::getObject;
		this.transaction = new TransactionTemplate(transactions);
	}

	/** The fields set here, by code; the logo as its mark. */
	public Map<String, HoCompanyInfoRepository.Row> all() {
		Map<String, HoCompanyInfoRepository.Row> rows = new HashMap<>();
		fields.findAllProjectedBy().forEach(row -> rows.put(row.getCode(), row));
		return rows;
	}

	/** The image of the logo; "" without one. */
	public String logo() {
		return fields.findByCode(CompanyField.LOGO.getCode()).map(HoCompanyInfo::getLogo).orElse("");
	}

	/**
	 * New values, by code, sent to every store together: all of them or, when one is refused, none. A value that is already the
	 * head office's is not sent ("send again" does that).
	 */
	public void change(Map<String, String> values, String user) {
		Map<CompanyField, String> checked = new EnumMap<>(CompanyField.class);
		values.forEach((code, value) -> {
			CompanyField field = CompanyField.sentField(code);
			checked.put(field, field.checked(value));
		});
		if (checked.isEmpty()) {
			return;
		}
		transaction.executeWithoutResult(status -> {
			stores.get().lockSequence(DataDomain.COMPANY_INFO); // one save at a time: what is read next is the last value
			List<String> sent = new ArrayList<>();
			checked.forEach((field, value) -> {
				HoCompanyInfo row = fields.findByCode(field.getCode()).orElse(null);
				if (row != null && field.told(value).equals(row.getValue())) {
					return;
				}
				HoCompanyInfo changed = row == null ? new HoCompanyInfo() : row;
				changed.setCode(field.getCode());
				changed.setValue(field.told(value));
				changed.setLogo(field == CompanyField.LOGO && !value.isEmpty() ? value : null);
				send(changed, user);
				sent.add(field.getCode());
			});
			if (!sent.isEmpty()) {
				log.info("Company information of the stores: {} changed by {}, sent to every store", sent, user);
			}
		});
	}

	/** The value once more to every store, over what a store changed since. {@link CompanyFieldRefusal} NOT_SET without one. */
	public void sendAgain(String code, String user) {
		CompanyField field = CompanyField.sentField(code);
		transaction.executeWithoutResult(status -> {
			stores.get().lockSequence(DataDomain.COMPANY_INFO);
			send(fields.findByCode(field.getCode()).orElseThrow(() -> new CompanyFieldRefusal(CompanyFieldRefusal.NOT_SET,
					"The company information " + code + " has no value at the head office yet.", "field", code)), user);
			log.info("Company information of the stores: {} sent again to every store by {}", code, user);
		});
	}

	/** The revision follows the clock and always grows, as {@link HoStoreSettings}: also after a restored backup. */
	private void send(HoCompanyInfo row, String user) {
		row.setRevision(Math.max(row.getRevision() + 1, System.currentTimeMillis()));
		row.setChangedAt(LocalDateTime.now());
		row.setChangedBy(user == null ? "" : user);
		fields.save(row);
		stores.get().recordChange(DataDomain.COMPANY_INFO, row.getCode(), StoreTargets.all());
	}

	// ─── The heartbeat ───────────────────────────────────────────────

	/** What a store tells is kept; nothing in it refuses the heartbeat (not kept: the store tells it again). */
	public void reported(Long storeId, HeadOfficeHeartbeatDTO.StoreSettings report) {
		if (report == null || report.getMark() == null || report.getMark().length() > HoStoreSettingReport.MARK_LENGTH) {
			return;
		}
		try {
			transaction.executeWithoutResult(status -> {
				HoCompanyInfoReport row = reports.findById(storeId).orElseGet(HoCompanyInfoReport::new);
				row.setStoreId(storeId);
				row.setMark(report.getMark());
				row.setReport(write(report));
				row.setReportedAt(LocalDateTime.now());
				reports.save(row);
			});
		} catch (RuntimeException e) {
			log.warn("Company information of the stores: what the store {} told was not kept ({})", storeId, e.getMessage());
		}
	}

	/** The part of the answer, as {@link HoStoreSettings#answer}: not read, neither is told and the heartbeat works. */
	public HeadOfficeHeartbeatAnswerDTO.StoreSettings answer(Long storeId) {
		try {
			return new HeadOfficeHeartbeatAnswerDTO.StoreSettings(stores.get().lastVersion(DataDomain.COMPANY_INFO),
					reports.markOf(storeId).stream().findFirst().orElse(null));
		} catch (RuntimeException e) {
			log.warn("Company information of the stores: not read for the heartbeat of the store {} ({})", storeId, e.getMessage());
			return new HeadOfficeHeartbeatAnswerDTO.StoreSettings(null, null); // not null: null says that none is sent any more
		}
	}

	/** What each store last told, by its id. */
	public Map<Long, HoCompanyInfoReport> reports() {
		Map<Long, HoCompanyInfoReport> rows = new HashMap<>();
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
		return DataDomain.COMPANY_INFO;
	}

	@Override
	public Map<String, JsonNode> load(Store store, List<String> codes) {
		Map<String, JsonNode> records = new HashMap<>();
		for (String code : codes) {
			fields.findByCode(code).ifPresent(row -> records.put(code, MAPPER.valueToTree(
					new StoreSettingDTO(code, row.getLogo() == null ? row.getValue() : row.getLogo(), row.getRevision()))));
		}
		return records;
	}

	@Override
	public Map<String, StoreTargets> currentTargets() {
		Map<String, StoreTargets> targets = new HashMap<>();
		fields.findAllProjectedBy().forEach(row -> targets.put(row.getCode(), StoreTargets.all()));
		return targets;
	}
}
