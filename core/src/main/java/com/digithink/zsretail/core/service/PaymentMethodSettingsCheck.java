package com.digithink.zsretail.core.service;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.erp.api.GeneralSetupValueCheck;

/**
 * 3.12.0 (ZEN): on a store whose payment methods are the head office's, the settings of their cards (the cash limit, the
 * days of a return voucher...) come with the list: General setup refuses to change them, 400 PAYMENT_METHODS_HEAD_OFFICE.
 * Saving the value a setting has is never refused. No such bean on another installation.
 */
@Component
@ConditionalOnInstallation(Installation.PAYMENT_METHODS_FROM_HEAD_OFFICE)
public class PaymentMethodSettingsCheck implements GeneralSetupValueCheck {

	private final GeneralSetupRepository settings;

	public PaymentMethodSettingsCheck(GeneralSetupRepository settings) {
		this.settings = settings;
	}

	@Override
	public void check(String code, String value) {
		if (!PaymentMethodService.settingCodes().contains(code)) {
			return;
		}
		String present = settings.findByCode(code).map(s -> s.getValeur()).orElse(null);
		if (!Objects.equals(trimmed(present), trimmed(value))) {
			throw new HeadOfficeSetting(code);
		}
	}

	/**
	 * POST and DELETE /general-setup, whatever the value: a row of the four settings is never created, rewritten (a POST that
	 * carries the id of a row writes over it) nor deleted on this store.
	 */
	public void checkRow(Long id, String code) {
		if (PaymentMethodService.settingCodes().contains(code)) {
			throw new HeadOfficeSetting(code);
		}
		if (id != null) {
			settings.findById(id).map(GeneralSetup::getCode).filter(PaymentMethodService.settingCodes()::contains)
					.ifPresent(present -> {
						throw new HeadOfficeSetting(present);
					});
		}
	}

	private static String trimmed(String value) {
		return value == null ? "" : value.trim();
	}

	/** An IllegalStateException with its code: General setup answers 400 {error, code, params}. */
	static class HeadOfficeSetting extends IllegalStateException implements CodedRefusal {

		private static final long serialVersionUID = 1L;
		private final String setting;

		HeadOfficeSetting(String setting) {
			super("The setting " + setting + " comes from the head office with the payment methods: it cannot be changed on"
					+ " this store.");
			this.setting = setting;
		}

		@Override
		public String getCode() {
			return "PAYMENT_METHODS_HEAD_OFFICE";
		}

		@Override
		public Map<String, Object> getParams() {
			return Collections.singletonMap("setting", setting);
		}
	}
}
