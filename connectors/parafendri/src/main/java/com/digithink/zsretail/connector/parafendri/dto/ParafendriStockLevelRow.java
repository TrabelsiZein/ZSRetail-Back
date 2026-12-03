package com.digithink.zsretail.connector.parafendri.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.6.0 (stock in all locations): a row of the page stockLevels of the company, one item in one location: its
 * quantity there and when Business Central last changed the row (ISO, UTC). GET only, read live, never stored.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ParafendriStockLevelRow {

	private String id;
	private String locationCode;
	private String itemNo;
	private BigDecimal inventory;
	private String lastModifiedDateTime;
}
