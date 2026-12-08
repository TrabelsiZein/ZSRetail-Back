package com.digithink.zsretail.connector.zen.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z9): one line of a transfer (transferOrderLines), as ParaFendri's
 * (ParafendriTransferOrderLineRow): its id (the PATCH of its qtyToReceive), the item and its variant, the quantities.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZenTransferOrderLineRow {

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
