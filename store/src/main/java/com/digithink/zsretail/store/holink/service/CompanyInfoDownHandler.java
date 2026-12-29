package com.digithink.zsretail.store.holink.service;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

import com.digithink.zsretail.core.companyinfo.CompanyField;
import com.digithink.zsretail.core.companyinfo.CompanyFieldRefusal;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.dto.CompanyInformationDTO;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.service.CompanyInformationService;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.DownRecordRepository;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 3.13.0: the store side of the company information a head office sends (docs/modules/store-company-info.md), on
 * {@link SentValuesDownHandler}. The fields that arrive together are written together, with one event; one refused does not stop
 * the others. The address, the city, the postal code, the phone, the fax and the e-mail are the store's: refused if they came. The
 * logo is kept and told by its mark, its image only in company_information.
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
public class CompanyInfoDownHandler extends SentValuesDownHandler {

	private static final Logger log = LoggerFactory.getLogger(CompanyInfoDownHandler.class);

	private final CompanyInformationService company;
	private final ObjectProvider<AdminEvents> events;

	public CompanyInfoDownHandler(CompanyInformationService company, DownRecordLog records, DownRecordRepository recordRows,
			DownCursorRepository cursors, PlatformTransactionManager transactions, ObjectProvider<AdminEvents> events) {
		super(records, recordRows, cursors, transactions);
		this.company = company;
		this.events = events;
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.COMPANY_INFO;
	}

	@Override
	boolean known(String code) {
		return CompanyField.find(code).filter(CompanyField::isSent).isPresent();
	}

	@Override
	Map<String, String> values() {
		CompanyInformationDTO present = company.get();
		Map<String, String> values = new TreeMap<>();
		CompanyField.sentFields().forEach(field -> values.put(field.getCode(), field.told(field.of(present))));
		return values;
	}

	/** The fields whose value here is not the last one received: that value, by code (the logo's mark, "" for no logo). */
	public Map<String, String> different() {
		Map<String, String> received = lastReceived();
		if (!received.isEmpty()) {
			Map<String, String> present = values();
			received.entrySet().removeIf(one -> one.getValue().equals(present.get(one.getKey())));
		}
		return received;
	}

	/** Throws when it could not be written (the database): nothing is, and the page is pulled again. */
	@Override
	public DownApplyResult apply(List<JsonNode> page, List<String> removed) {
		if (page.isEmpty()) {
			return DownApplyResult.none();
		}
		List<String> codes = page.stream().map(record -> record.path("code").asText("?")).collect(Collectors.toList());
		try {
			DownApplyResult result = transactions.execute(status -> written(
					page.stream().map(SentValuesDownHandler::read).collect(Collectors.toList())));
			failed.keySet().removeAll(codes);
			return result;
		} catch (RuntimeException e) {
			boolean first = false;
			for (String code : codes) {
				first |= failed(code);
			}
			if (first) { // once while it stays
				log.error("Head office link: the company information {} of the head office could not be written; tried again at each"
						+ " heartbeat", codes, e);
			}
			throw e;
		}
	}

	private DownApplyResult written(List<StoreSettingDTO> page) {
		DownApplyResult result = DownApplyResult.none();
		Map<CompanyField, String> values = new EnumMap<>(CompanyField.class);
		for (StoreSettingDTO received : page) {
			if (handled(received)) {
				result.addUnchanged();
				continue;
			}
			try {
				CompanyField field = CompanyField.sentField(received.getCode());
				String value = field.checked(received.getValue());
				track(received, field.told(value), null);
				values.put(field, value);
			} catch (CompanyFieldRefusal refusal) { // before anything of this field is written
				track(received, "", refusal);
				log.warn("Head office link: the company information {} of the head office refused, the store keeps its own ({})",
						received.getCode(), refusal.getMessage());
				result.addError(received.getCode(), refusal.getMessage());
			}
		}
		Map<CompanyField, String> before = company.receive(values);
		values.keySet().forEach(field -> {
			if (before.containsKey(field)) {
				result.addApplied();
			} else {
				result.addUnchanged();
			}
		});
		if (!before.isEmpty()) {
			log.info("Head office link: company information changed by the head office: {}",
					before.keySet().stream().map(CompanyField::getCode).collect(Collectors.joining(", ")));
			AdminEvents journal = events == null ? null : events.getIfAvailable();
			if (journal != null) {
				journal.companyInfoReceived(named(before, false), named(values, true)); // written after the commit
			}
		}
		return result;
	}

	/** The event's words, by the French name of each field; the logo is never in them. {@code after}: only the ones that changed. */
	private static Map<String, String> named(Map<CompanyField, String> values, boolean after) {
		Map<String, String> named = new LinkedHashMap<>();
		values.forEach((field, value) -> named.put(field.getLabel(),
				field == CompanyField.LOGO && !value.isEmpty() ? after ? "nouvelle image" : "ancienne image" : value));
		return named;
	}
}
