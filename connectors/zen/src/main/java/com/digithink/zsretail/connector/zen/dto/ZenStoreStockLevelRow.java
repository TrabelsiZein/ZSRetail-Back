package com.digithink.zsretail.connector.zen.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z8): one row of storeStockLevels (stockLevels before extension 1.0.0.4, same fields), an
 * item's (and variant's) stock in one store, as
 * ParaFendri's (ParafendriStoreStockLevelRow) with ZEN's variantCode. Read live, never stored.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZenStoreStockLevelRow {

	private String id;
	private String locationCode;
	private String itemNo;
	private String variantCode;
	private BigDecimal inventory;
	private String lastModifiedDateTime;
}
