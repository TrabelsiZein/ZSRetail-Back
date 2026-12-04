package com.digithink.zsretail.erp.api.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0 (stock in all locations): the ERP's stock of one item in one of its locations, read now
 * (ErpConnector.fetchLocationStock). Never stored.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ErpLocationStockDTO {

	/** The ERP's location code (a point de vente or a warehouse). */
	private String locationCode;

	/** The ERP's quantity in that location; null when the ERP gives none (unknown, never taken as 0). */
	private BigDecimal inventory;

	/** When the ERP last changed the row; null when it gives none. */
	private OffsetDateTime lastModified;
}
