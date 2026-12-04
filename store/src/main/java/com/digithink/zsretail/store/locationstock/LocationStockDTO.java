package com.digithink.zsretail.store.locationstock;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, stock in all locations: the answer of GET /location-stock/{itemId}, read live from the ERP, never stored. The
 * store's own location (General Setup DEFAULT_LOCATION) first, then the others by code.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LocationStockDTO {

	private Long itemId;
	/** The number the ERP was asked with (the item's code). */
	private String itemCode;
	private String itemName;
	/** When the store read the ERP (the store's clock). */
	private LocalDateTime readAt;
	private List<Row> rows;

	/** One location of the ERP. */
	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class Row {

		private String locationCode;
		/** The name of the location in the store's table (the locations import); null when the store does not know it. */
		private String locationName;
		/** The ERP's quantity; null when the ERP gave none (unknown, never 0). */
		private BigDecimal inventory;
		/** True for the store's own location (DEFAULT_LOCATION, case ignored). */
		private boolean own;
	}
}
