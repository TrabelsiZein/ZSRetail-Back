package com.digithink.zsretail.connector.parafendri.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.6.0: Business Central's row of a closing (posClosings, API v1.2 § 5.2), as it answers the POST or the lookup: its
 * id, the closing's point de vente and number, and the justification it computed (Not_x0020_Justified, Partially,
 * Totally, Exceeded). The payments list (with $expand) is not read.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ParafendriClosingRow {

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
