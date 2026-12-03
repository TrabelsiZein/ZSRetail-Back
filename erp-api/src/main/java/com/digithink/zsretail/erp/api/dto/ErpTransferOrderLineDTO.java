package com.digithink.zsretail.erp.api.dto;

import java.math.BigDecimal;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0 (Réception transfert): a line of a transfer ({@link ErpTransferOrderDTO}), its quantities in its own unit
 * (unitOfMeasureCode). Every line the ERP gives, also one with nothing in transit: the application decides what it shows.
 */
@Data
@NoArgsConstructor
public class ErpTransferOrderLineDTO {

	/** The ERP's identity of the line (a GUID at ParaFendri), used to set its quantity to receive. */
	private String id;

	private Integer lineNo;
	private String itemNo;

	/** Empty for an item without variants. */
	private String variantCode;

	private String description;
	private String unitOfMeasureCode;

	/** The quantity of the transfer. */
	private BigDecimal quantity;

	/** Shipped so far (cumulative). */
	private BigDecimal quantityShipped;

	/** Received so far (cumulative): only grows, by each reception. */
	private BigDecimal quantityReceived;

	/** On its way: shipped less received. */
	private BigDecimal qtyInTransit;

	/** What the next reception receives (by default all in transit). */
	private BigDecimal qtyToReceive;
}
