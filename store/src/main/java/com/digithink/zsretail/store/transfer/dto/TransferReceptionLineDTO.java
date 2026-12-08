package com.digithink.zsretail.store.transfer.dto;

import java.math.BigDecimal;

import lombok.Data;

/**
 * 3.6.0, Réception transfert: one line of a reception as the scan page shows it. {@code state}: SCANNABLE, ABSENT_ITEM
 * (the ERP item is not in the local catalogue: it stays at 0, in transit) or UNIT_NOT_SCANNABLE (another unit than the
 * item's, or a quantity that is not whole: it stays at 0). {@code full}: counted up to its quantity in transit.
 */
@Data
public class TransferReceptionLineDTO {

	public static final String SCANNABLE = "SCANNABLE";
	public static final String ABSENT_ITEM = "ABSENT_ITEM";
	public static final String UNIT_NOT_SCANNABLE = "UNIT_NOT_SCANNABLE";

	private Long id;
	private Integer lineNo;
	private String itemNo;
	private String variantCode;
	private String description;
	private String unitOfMeasureCode;
	private Long itemId;
	private String itemCode;
	private String itemName;
	/** 3.7.0: the local item's variant description ("S / Noir"), null for an item without variants. */
	private String variantDescription;
	private BigDecimal qtyInTransit;
	private BigDecimal qtyCounted;
	private String state;
	private boolean full;
}
