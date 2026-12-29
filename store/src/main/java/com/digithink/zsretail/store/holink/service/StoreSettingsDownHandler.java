package com.digithink.zsretail.store.holink.service;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.storesetting.StoreSettingCatalogue;
import com.digithink.zsretail.core.storesetting.StoreSettingRefusal;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.DownRecordRepository;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 3.12.0 (ZEN): the store side of the settings a head office sends (docs/modules/store-settings.md). Each setting in its own
 * transaction, by the path of the General setup page ({@link GeneralSetupService#updateFromHeadOffice}): one refused does not stop
 * the others. The rest is {@link SentValuesDownHandler}'s.
 * <p>
 * Active only once the head office said, in a heartbeat answer, that it sends settings ({@link #announced}).
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
public class StoreSettingsDownHandler extends SentValuesDownHandler {

	private static final Logger log = LoggerFactory.getLogger(StoreSettingsDownHandler.class);

	private final GeneralSetupService settings;
	private final GeneralSetupRepository rows;

	public StoreSettingsDownHandler(GeneralSetupService settings, GeneralSetupRepository rows, DownRecordLog records,
			DownRecordRepository recordRows, DownCursorRepository cursors, PlatformTransactionManager transactions) {
		super(records, recordRows, cursors, transactions);
		this.settings = settings;
		this.rows = rows;
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.STORE_SETTINGS;
	}

	@Override
	boolean known(String code) {
		return StoreSettingCatalogue.find(code).isPresent();
	}

	@Override
	Map<String, String> values() {
		Map<String, String> values = new TreeMap<>();
		for (GeneralSetup row : rows.findAll()) {
			if (known(row.getCode())) {
				values.put(row.getCode(), row.getValeur() == null ? "" : row.getValeur());
			}
		}
		return values;
	}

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
				if (failed(code)) { // once while it stays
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
			transactions.executeWithoutResult(status -> track(received, told(received), e.cause));
			log.warn("Head office link: the setting {} = '{}' of the head office refused, the store keeps its own ({})", code,
					received.getValue(), e.getMessage());
			result.addError(code, e.getMessage());
		}
	}

	private static String told(StoreSettingDTO received) {
		return received.getValue() == null ? "" : received.getValue().trim();
	}

	/** Whether the store's value changed. {@link Refused}: nothing written. */
	private boolean applied(StoreSettingDTO received) {
		String code = received.getCode();
		if (handled(received)) {
			return false;
		}
		try {
			String value = StoreSettingCatalogue.checked(code, received.getValue());
			GeneralSetup row = settings.findByCode(code);
			if (row == null) {
				throw new StoreSettingRefusal(StoreSettingRefusal.SETTING_ABSENT, "This store has no setting " + code
						+ " (its function is off in the store's file).", "setting", code);
			}
			track(received, told(received), null);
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

		private final IllegalStateException cause;

		Refused(IllegalStateException cause) {
			super(cause.getMessage(), cause);
			this.cause = cause;
		}
	}
}
