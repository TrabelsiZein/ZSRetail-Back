package com.digithink.zsretail.store.locationstock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpServerErrorException;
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

/**
 * 3.6.0, stock in all locations: LocationStockService with the ERP read faked. The store's own location first, then
 * the others by code; the names from the store's table (an unknown location: no name); the quantity as the ERP gave
 * it; off, an unknown item, a pack, an item without number refused before any call; the ERP not reached (503) told
 * apart from the ERP refusing (502); the read made with the short timeouts.
 */
class LocationStockServiceTest {

	private ApplicationModeService modes;
	private ItemRepository items;
	private LocationRepository locations;
	private ErpSynchronizationManager erp;
	private String defaultLocation = "pv-gremda";
	private LocationStockService service;

	@BeforeEach
	void setUp() {
		modes = mock(ApplicationModeService.class);
		when(modes.isLocationStockEnabled()).thenReturn(true);
		items = mock(ItemRepository.class);
		locations = mock(LocationRepository.class);
		when(locations.findAll()).thenReturn(Arrays.asList(location("PV-GREMDA", "PV Gremda"),
				location("PV-NABEUL", "PV Nabeul"), location("DEPOT", "Dépôt central")));
		erp = mock(ErpSynchronizationManager.class);
		ErpStoreLocation store = new ErpStoreLocation() {
			@Override
			public String defaultLocationCode() {
				return defaultLocation;
			}

			@Override
			public List<String> defaultResponsibilityCenters() {
				return java.util.Collections.emptyList();
			}
		};
		service = new LocationStockService(modes, items, locations, store, erp);
	}

	@Test
	@DisplayName("The store's own location first, then by code; names from the store's table, none for an unknown"
			+ " location; the quantities as given (null stays null); read with the short timeouts")
	void rows() {
		when(items.findById(7L)).thenReturn(Optional.of(item(7L, " ITM001 ", ItemType.PRODUCT)));
		when(erp.readLocationStock("ITM001")).thenAnswer(call -> {
			assertTrue(ErpQuickCalls.active(), "the short timeouts");
			return Arrays.asList(stock("PV-NABEUL", "-2"), stock("DEPOT", "250"), stock("PV-GREMDA", "12"),
					stock("PV-ZARZIS", null));
		});
		LocationStockDTO answer = service.read(7L);
		assertEquals(Long.valueOf(7L), answer.getItemId());
		assertEquals("ITM001", answer.getItemCode());
		assertEquals("Article 7", answer.getItemName());
		assertTrue(answer.getReadAt() != null);
		assertEquals(Arrays.asList("PV-GREMDA PV Gremda 12 own", "DEPOT Dépôt central 250 -", "PV-NABEUL PV Nabeul -2 -",
				"PV-ZARZIS null null -"),
				answer.getRows().stream()
						.map(row -> row.getLocationCode() + " " + row.getLocationName() + " "
								+ (row.getInventory() == null ? null : row.getInventory().toPlainString()) + " "
								+ (row.isOwn() ? "own" : "-"))
						.collect(Collectors.toList()));
	}

	@Test
	@DisplayName("No DEFAULT_LOCATION: no row marked as the store's, the rows by code")
	void noDefaultLocation() {
		defaultLocation = null;
		when(items.findById(7L)).thenReturn(Optional.of(item(7L, "ITM001", ItemType.PRODUCT)));
		when(erp.readLocationStock("ITM001")).thenReturn(Arrays.asList(stock("PV-GREMDA", "1"), stock("DEPOT", "2")));
		List<LocationStockDTO.Row> rows = service.read(7L).getRows();
		assertEquals("DEPOT", rows.get(0).getLocationCode());
		assertFalse(rows.stream().anyMatch(LocationStockDTO.Row::isOwn));
	}

	@Test
	@DisplayName("Off, an unknown item, a pack, an item without number: refused, the ERP never called")
	void refusedBeforeTheCall() {
		when(modes.isLocationStockEnabled()).thenReturn(false);
		assertRefused(HttpStatus.NOT_FOUND, LocationStockException.OFF, 7L);
		when(modes.isLocationStockEnabled()).thenReturn(true);
		when(items.findById(8L)).thenReturn(Optional.empty());
		assertRefused(HttpStatus.NOT_FOUND, LocationStockException.ITEM_NOT_FOUND, 8L);
		assertRefused(HttpStatus.NOT_FOUND, LocationStockException.ITEM_NOT_FOUND, null);
		when(items.findById(9L)).thenReturn(Optional.of(item(9L, "PACK1", ItemType.PACKAGE)));
		assertRefused(HttpStatus.CONFLICT, LocationStockException.PACK, 9L);
		when(items.findById(10L)).thenReturn(Optional.of(item(10L, " ", ItemType.PRODUCT)));
		assertRefused(HttpStatus.CONFLICT, LocationStockException.NO_ITEM_NO, 10L);
		verify(erp, never()).readLocationStock(any());
	}

	@Test
	@DisplayName("The item's ERP id when it has no code")
	void erpIdWithoutCode() {
		Item item = item(11L, null, ItemType.PRODUCT);
		item.setErpExternalId(" ITM011 ");
		assertEquals("ITM011", LocationStockService.erpNumber(item));
	}

	@Test
	@DisplayName("The ERP not reached or no answer: 503 ERP_UNREACHABLE; the ERP answering an error: 502 ERP_REFUSED"
			+ " with its text; a connector without the ability: 404 OFF")
	void erpFailures() {
		when(items.findById(7L)).thenReturn(Optional.of(item(7L, "ITM001", ItemType.PRODUCT)));
		doThrow(new Failing("read timed out", ErpFailure.NOT_REACHABLE)).when(erp).readLocationStock("ITM001");
		assertRefused(HttpStatus.SERVICE_UNAVAILABLE, LocationStockException.ERP_UNREACHABLE, 7L);

		doThrow(new Failing("no answer", ErpFailure.NO_ANSWER)).when(erp).readLocationStock("ITM001");
		assertRefused(HttpStatus.SERVICE_UNAVAILABLE, LocationStockException.ERP_UNREACHABLE, 7L);

		doThrow(new ResourceAccessException("Connection refused")).when(erp).readLocationStock("ITM001");
		assertRefused(HttpStatus.SERVICE_UNAVAILABLE, LocationStockException.ERP_UNREACHABLE, 7L);

		doThrow(new Failing("HTTP 400 Bad Request", ErpFailure.REFUSED)).when(erp).readLocationStock("ITM001");
		LocationStockException refused = assertRefused(HttpStatus.BAD_GATEWAY, LocationStockException.ERP_REFUSED, 7L);
		assertEquals("HTTP 400 Bad Request", refused.getParams().get("message"));

		doThrow(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR)).when(erp).readLocationStock("ITM001");
		assertRefused(HttpStatus.BAD_GATEWAY, LocationStockException.ERP_REFUSED, 7L);

		doThrow(new ErpNotSupportedException("no")).when(erp).readLocationStock("ITM001");
		assertRefused(HttpStatus.NOT_FOUND, LocationStockException.OFF, 7L);
	}

	@Test
	@DisplayName("The API answers the refusal's status and body {error, code, params}")
	void api() {
		when(modes.isLocationStockEnabled()).thenReturn(false);
		LocationStockAPI api = new LocationStockAPI(service);
		org.springframework.http.ResponseEntity<?> answer = api.read(7L);
		assertEquals(HttpStatus.NOT_FOUND, answer.getStatusCode());
		assertEquals(LocationStockException.OFF, ((java.util.Map<?, ?>) answer.getBody()).get("code"));
		assertTrue(((java.util.Map<?, ?>) answer.getBody()).containsKey("params"));

		when(modes.isLocationStockEnabled()).thenReturn(true);
		when(items.findById(7L)).thenReturn(Optional.of(item(7L, "ITM001", ItemType.PRODUCT)));
		when(erp.readLocationStock("ITM001")).thenReturn(Arrays.asList(stock("PV-GREMDA", "1")));
		answer = api.read(7L);
		assertEquals(HttpStatus.OK, answer.getStatusCode());
		assertEquals(1, ((LocationStockDTO) answer.getBody()).getRows().size());
	}

	private LocationStockException assertRefused(HttpStatus status, String code, Long itemId) {
		LocationStockException refused = assertThrows(LocationStockException.class, () -> service.read(itemId));
		assertEquals(status, refused.getStatus(), refused.getMessage());
		assertEquals(code, refused.getCode(), refused.getMessage());
		assertNull(refused.getCause());
		return refused;
	}

	/** A connector's read exception that says why it failed (as ParafendriReadException). */
	static class Failing extends RuntimeException implements ErpCallFailure {

		private static final long serialVersionUID = 1L;
		private final ErpFailure failure;

		Failing(String message, ErpFailure failure) {
			super(message);
			this.failure = failure;
		}

		@Override
		public ErpFailure getFailure() {
			return failure;
		}
	}

	private static Item item(Long id, String code, ItemType type) {
		Item item = new Item();
		item.setId(id);
		item.setItemCode(code);
		item.setName("Article " + id);
		item.setType(type);
		return item;
	}

	private static Location location(String code, String name) {
		Location location = new Location();
		location.setLocationCode(code);
		location.setName(name);
		return location;
	}

	private static ErpLocationStockDTO stock(String code, String inventory) {
		return new ErpLocationStockDTO(code, inventory == null ? null : new BigDecimal(inventory), null);
	}
}
