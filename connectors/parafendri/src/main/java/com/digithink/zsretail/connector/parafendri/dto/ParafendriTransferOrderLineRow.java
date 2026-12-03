package com.digithink.zsretail.connector.parafendri.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.6.0, Réception transfert: a line of a transfer (transferOrderLines, API "Ordres de transfert" v1.0, § 4), only the
 * lines with a quantity shipped. The quantities in the line's unit (unitOfMeasureCode), decimals with a point. Read, not
 * used: documentNo, lastModifiedDateTime.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ParafendriTransferOrderLineRow {

	private String id;
	private String documentNo;
	private Integer lineNo;
	private String itemNo;
	private String variantCode;
	private String description;
	private String unitOfMeasureCode;
	private BigDecimal quantity;
	private BigDecimal quantityShipped;
	private BigDecimal quantityReceived;
	private BigDecimal qtyInTransit;
	private BigDecimal qtyToReceive;
	private String lastModifiedDateTime;
}
