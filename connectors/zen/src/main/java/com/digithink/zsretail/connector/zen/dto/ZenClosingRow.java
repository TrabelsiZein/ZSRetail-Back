package com.digithink.zsretail.connector.zen.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z7): Business Central's row of a closing (posClosings), as it answers the POST or the
 * lookup, as ParaFendri's (ParafendriClosingRow): its id, the closing's store and number, and the justification it
 * computed (Not_x0020_Justified, Partially, Totally, Exceeded). The payments list (with $expand) is not read.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZenClosingRow {

	private String id;
	private String locationCode;
	private String fenceNo;
	private BigDecimal closingAmount;
	private BigDecimal netClosingAmount;
	private BigDecimal receiptsAmount;
	private Integer receiptCount;
	private Integer validatedTicketCount;
	private String justification;
}
