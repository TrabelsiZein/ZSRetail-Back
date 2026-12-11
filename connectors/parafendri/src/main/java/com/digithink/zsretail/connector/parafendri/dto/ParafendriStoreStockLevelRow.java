package com.digithink.zsretail.connector.parafendri.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.6.0 (stock in all locations): a row of the page storeStockLevels of the company (3.7.0; stockLevels before, same
 * fields), one item in one store: its
 * quantity there and when Business Central last changed the row (ISO, UTC). GET only, read live, never stored.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ParafendriStoreStockLevelRow {

	private String id;
	private String locationCode;
	private String itemNo;
	private BigDecimal inventory;
	private String lastModifiedDateTime;
}
