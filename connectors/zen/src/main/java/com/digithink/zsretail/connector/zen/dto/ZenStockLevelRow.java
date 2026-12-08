package com.digithink.zsretail.connector.zen.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z8): one row of stockLevels, an item's (and variant's) stock in one location, as
 * ParaFendri's (ParafendriStockLevelRow) with ZEN's variantCode. Read live, never stored.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZenStockLevelRow {

	private String id;
	private String locationCode;
	private String itemNo;
	private String variantCode;
	private BigDecimal inventory;
	private String lastModifiedDateTime;
}
