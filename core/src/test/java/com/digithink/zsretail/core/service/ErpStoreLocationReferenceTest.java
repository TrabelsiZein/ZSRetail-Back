package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.erp.service.ErpSyncCheckpointService;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.erp.api.ErpStoreLocation;

/**
 * 3.7.0 (ZEN own stores, one reference point de stock): the last reference of the items, General Setup
 * ERP_SYNC_ITEMS_REFERENCE, read and written through ErpStoreLocation; the default methods of erp-api (EMTOP,
 * ParaFendri, any other implementation) answer null and save nothing.
 */
class ErpStoreLocationReferenceTest {

	/** The General Setup rows of the test, by code; the writes counted. */
	private final Map<String, String> rows = new HashMap<>();
	private final List<String> writes = new ArrayList<>();

	private final GeneralSetupService setup = new GeneralSetupService() {
		@Override
		public GeneralSetup findByCode(String code) {
			if (!rows.containsKey(code)) {
				return null;
			}
			GeneralSetup row = new GeneralSetup();
			row.setCode(code);
			row.setValeur(rows.get(code));
			return row;
		}

		@Override
		public String findValueByCode(String code) {
			return rows.get(code);
		}

		@Override
		public void updateValue(String code, String value) {
			writes.add(code + "=" + value);
			rows.put(code, value);
		}
	};

	private final ErpStoreLocationService location = new ErpStoreLocationService(setup, null);

	@Test
	@DisplayName("Empty or absent row: null (the store's own code); a value trimmed; saved trimmed")
	void readAndSave() {
		assertNull(location.lastItemsReference(), "no row");
		rows.put(ErpSyncCheckpointService.ITEMS_REFERENCE, "");
		assertNull(location.lastItemsReference(), "empty row: the store's own code");
		rows.put(ErpSyncCheckpointService.ITEMS_REFERENCE, "  ");
		assertNull(location.lastItemsReference());

		location.saveLastItemsReference(" ZEN-REF ");
		assertEquals("ZEN-REF", location.lastItemsReference());
		assertEquals("ERP_SYNC_ITEMS_REFERENCE=ZEN-REF", writes.get(0));
	}

	@Test
	@DisplayName("No row yet: nothing written (one WARN), nothing created")
	void noRow() {
		location.saveLastItemsReference("ZEN-REF");
		assertTrue(writes.isEmpty());
		assertNull(location.lastItemsReference());
	}

	@Test
	@DisplayName("The erp-api defaults: null, nothing saved (EMTOP, ParaFendri unchanged)")
	void defaults() {
		ErpStoreLocation other = new ErpStoreLocation() {
			@Override
			public String defaultLocationCode() {
				return "MAG01";
			}

			@Override
			public List<String> defaultResponsibilityCenters() {
				return new ArrayList<>();
			}
		};
		other.saveLastItemsReference("ZEN-REF");
		assertNull(other.lastItemsReference());
	}

	@Test
	@DisplayName("The row's description fits General Setup's 255 characters")
	void description() {
		assertTrue(ErpSyncCheckpointService.ITEMS_REFERENCE_DESCRIPTION.length() <= 255);
	}
}
