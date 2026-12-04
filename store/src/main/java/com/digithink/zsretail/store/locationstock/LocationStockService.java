package com.digithink.zsretail.store.locationstock;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.erp.service.ErpSynchronizationManager;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Location;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.LocationRepository;
import com.digithink.zsretail.erp.api.ErpCallFailure;
import com.digithink.zsretail.erp.api.ErpNotSupportedException;
import com.digithink.zsretail.erp.api.ErpQuickCalls;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.dto.ErpFailure;
import com.digithink.zsretail.erp.api.dto.ErpLocationStockDTO;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, stock in all locations: one item's stock in every location of the ERP, read live with the connector's short
 * timeouts (ErpQuickCalls), never stored. Only on a store with locationstock.enabled=true (its connector has
 * ErpAbility.LOCATION_STOCK: the startup checked it). The names come from the store's location table; the store's own
 * location is General Setup DEFAULT_LOCATION. A success writes nothing in the communications log, a failure its call
 * (ErpSynchronizationManager.readLocationStock). Refusals: {@link LocationStockException}. docs/modules/location-stock.md.
 */
@Service
@Log4j2
public class LocationStockService {

	private final ApplicationModeService modes;
	private final ItemRepository items;
	private final LocationRepository locations;
	private final ErpStoreLocation storeLocation;
	private final ErpSynchronizationManager erp;

	public LocationStockService(ApplicationModeService modes, ItemRepository items, LocationRepository locations,
			ErpStoreLocation storeLocation, ErpSynchronizationManager erp) {
		this.modes = modes;
		this.items = items;
		this.locations = locations;
		this.storeLocation = storeLocation;
		this.erp = erp;
	}

	/** The item's stock in every location of the ERP, read now. */
	public LocationStockDTO read(Long itemId) {
		if (!modes.isLocationStockEnabled()) {
			throw new LocationStockException(HttpStatus.NOT_FOUND, LocationStockException.OFF,
					"The stock by location is not enabled on this store (locationstock.enabled)");
		}
		Item item = itemId == null ? null : items.findById(itemId).orElse(null);
		if (item == null) {
			throw new LocationStockException(HttpStatus.NOT_FOUND, LocationStockException.ITEM_NOT_FOUND,
					"Item not found: " + itemId, "id", itemId);
		}
		if (item.getType() == ItemType.PACKAGE) {
			throw new LocationStockException(HttpStatus.CONFLICT, LocationStockException.PACK,
					"A pack has no stock of its own", "code", item.getItemCode());
		}
		String itemNo = erpNumber(item);
		if (itemNo == null) {
			throw new LocationStockException(HttpStatus.CONFLICT, LocationStockException.NO_ITEM_NO,
					"The item has no number the ERP knows", "id", itemId);
		}
		List<ErpLocationStockDTO> read;
		try {
			read = ErpQuickCalls.run(() -> erp.readLocationStock(itemNo));
		} catch (ErpNotSupportedException e) {
			throw new LocationStockException(HttpStatus.NOT_FOUND, LocationStockException.OFF, e.getMessage());
		} catch (RuntimeException e) {
			log.warn("Stock by location of {}: the ERP read failed: {}", itemNo, e.getMessage());
			if (unreachable(e)) {
				throw new LocationStockException(HttpStatus.SERVICE_UNAVAILABLE, LocationStockException.ERP_UNREACHABLE,
						"The ERP could not be reached: " + e.getMessage(), "code", itemNo);
			}
			throw new LocationStockException(HttpStatus.BAD_GATEWAY, LocationStockException.ERP_REFUSED,
					"The ERP refused the read: " + e.getMessage(), "code", itemNo, "message", e.getMessage());
		}
		return new LocationStockDTO(item.getId(), itemNo, item.getName(), LocalDateTime.now(), rows(read));
	}

	/** The rows: the names from the store's table, the store's own location first, then the others by code. */
	List<LocationStockDTO.Row> rows(List<ErpLocationStockDTO> read) {
		Map<String, String> names = new HashMap<>();
		for (Location location : locations.findAll()) {
			if (location.getLocationCode() != null) {
				names.put(key(location.getLocationCode()), location.getName());
			}
		}
		String own = storeLocation.defaultLocationCode() == null ? "" : key(storeLocation.defaultLocationCode());
		List<LocationStockDTO.Row> rows = new ArrayList<>();
		if (read != null) {
			for (ErpLocationStockDTO stock : read) {
				String code = stock.getLocationCode() == null ? "" : stock.getLocationCode().trim();
				rows.add(new LocationStockDTO.Row(code, names.get(key(code)), stock.getInventory(),
						!own.isEmpty() && own.equals(key(code))));
			}
		}
		rows.sort(Comparator.comparing((LocationStockDTO.Row row) -> !row.isOwn())
				.thenComparing(row -> key(row.getLocationCode())));
		return rows;
	}

	/** The number the ERP knows the item by: its code, else its ERP id; null when it has neither. */
	static String erpNumber(Item item) {
		for (String value : new String[] { item.getItemCode(), item.getErpExternalId() }) {
			if (value != null && !value.trim().isEmpty()) {
				return value.trim();
			}
		}
		return null;
	}

	/**
	 * True when the ERP was not reached or did not answer: the connector says so ({@link ErpCallFailure}), or no HTTP
	 * answer came at all (ResourceAccessException); false when the ERP answered with an error.
	 */
	static boolean unreachable(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof ErpCallFailure) {
				return ((ErpCallFailure) cause).getFailure() != ErpFailure.REFUSED;
			}
			if (cause instanceof ResourceAccessException) {
				return true;
			}
			if (cause.getCause() == cause) {
				break;
			}
		}
		return false;
	}

	private static String key(String code) {
		return code.trim().toUpperCase(Locale.ROOT);
	}
}
