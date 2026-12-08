package com.digithink.zsretail.connector.zen.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z4): a sales order as Business Central answers it (the POST's answer, or a row of the
 * lookup by ticketNo or number): its id, its number (the ticket's ERP number), the ticket, its location, orderStatus
 * (Entered, Posted, Error, Double), amountIncludingVAT (computed by Business Central), the invoice fields and its etag.
 */
@Getter
@Setter
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ZenSalesOrderRow {

	private String id;
	private String number;
	private String ticketNo;
	private String locationCode;
	private String orderStatus;
	private BigDecimal amountIncludingVAT;
	private String billToName;
	private String vatRegistrationNo;
	/** The row's version, sent as If-Match when the order is modified. */
	@JsonProperty("@odata.etag")
	private String etag;
}
