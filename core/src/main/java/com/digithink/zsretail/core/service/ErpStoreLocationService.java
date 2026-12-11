package com.digithink.zsretail.core.service;

import java.util.List;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.erp.service.ErpSyncCheckpointService;
import com.digithink.zsretail.core.model.Location;
import com.digithink.zsretail.erp.api.ErpStoreLocation;

/**
 * Code cleanup step 5.8d: the application's answer to {@link ErpStoreLocation}, read as the emtop connector's client
 * read it before (General Setup DEFAULT_LOCATION; the locations with isDefault = true).
 */
@Service
public class ErpStoreLocationService implements ErpStoreLocation {

	private static final Logger LOGGER = LoggerFactory.getLogger(ErpStoreLocationService.class);

	private final GeneralSetupService generalSetupService;
	private final LocationService locationService;

	public ErpStoreLocationService(GeneralSetupService generalSetupService, LocationService locationService) {
		this.generalSetupService = generalSetupService;
		this.locationService = locationService;
	}

	@Override
	public String defaultLocationCode() {
		return generalSetupService.findValueByCode("DEFAULT_LOCATION");
	}

	@Override
	public List<String> defaultResponsibilityCenters() {
		return locationService.findByField("isDefault", "=", true).stream().map(Location::getResponsibilityCenter)
				.collect(Collectors.toList());
	}

	/** 3.7.0: General Setup ERP_SYNC_ITEMS_REFERENCE, trimmed; null when empty or absent. */
	@Override
	public String lastItemsReference() {
		String value = generalSetupService.findValueByCode(ErpSyncCheckpointService.ITEMS_REFERENCE);
		return value == null || value.trim().isEmpty() ? null : value.trim();
	}

	/** 3.7.0: writes ERP_SYNC_ITEMS_REFERENCE (no row: one WARN, nothing written; the next start creates it). */
	@Override
	public void saveLastItemsReference(String locationCode) {
		if (generalSetupService.findByCode(ErpSyncCheckpointService.ITEMS_REFERENCE) == null) {
			LOGGER.warn("Missing general setup entry {}: the items' reference {} is not remembered",
					ErpSyncCheckpointService.ITEMS_REFERENCE, locationCode);
			return;
		}
		generalSetupService.updateValue(ErpSyncCheckpointService.ITEMS_REFERENCE,
				locationCode == null ? "" : locationCode.trim());
	}
}
