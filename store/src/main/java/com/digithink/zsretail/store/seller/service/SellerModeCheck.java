package com.digithink.zsretail.store.seller.service;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.core.storesetting.StoreSettingRefusal;
import com.digithink.zsretail.erp.api.GeneralSetupValueCheck;
import com.digithink.zsretail.store.seller.repository.SellerRepository;

/**
 * 3.12.0 (ZEN): SELLER_MODE is not made MANDATORY without an active seller, on the store's General setup page or by its head
 * office: no sale could be paid. The store keeps its value.
 */
@Component
@ConditionalOnInstallation(Installation.SELLER)
public class SellerModeCheck implements GeneralSetupValueCheck {

	public static final String NO_ACTIVE_SELLER = "SELLER_MODE_NO_ACTIVE_SELLER";

	private final SellerRepository sellers;

	public SellerModeCheck(SellerRepository sellers) {
		this.sellers = sellers;
	}

	@Override
	public void check(String code, String value) {
		if (SellerSettings.MODE.equals(code) && SellerSettings.MANDATORY.equals(SellerSettings.mode(value))
				&& sellers.countActive() == 0) {
			throw new StoreSettingRefusal(NO_ACTIVE_SELLER, "This store has no active seller: with SELLER_MODE = MANDATORY no"
					+ " sale could be paid. Add or activate a seller first.", "setting", code);
		}
	}
}
