package com.digithink.zsretail.store.locationstock;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 3.6.0, stock in all locations: GET /location-stock/{itemId}, one item's stock in every location of the ERP, read now
 * (the till's cart line and the Articles card). A logged user (a read, no right of its own: as the stock on the till's
 * tiles). Off (locationstock.enabled not true): 404 LOCATION_STOCK_OFF. Refusals: {@link LocationStockException}.
 */
@RestController
@RequestMapping("location-stock")
public class LocationStockAPI {

	private final LocationStockService service;

	public LocationStockAPI(LocationStockService service) {
		this.service = service;
	}

	@GetMapping("/{itemId}")
	public ResponseEntity<?> read(@PathVariable Long itemId) {
		try {
			return ResponseEntity.ok(service.read(itemId));
		} catch (LocationStockException e) {
			return ResponseEntity.status(e.getStatus()).body(e.body());
		}
	}
}
