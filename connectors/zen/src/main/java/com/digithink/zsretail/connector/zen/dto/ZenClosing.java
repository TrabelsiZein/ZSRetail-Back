package com.digithink.zsretail.connector.zen.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.7.0, ZEN own stores (step Z7): one cash session as the body of POST companies(id)/posClosings, its payments inside
 * (the list payments: one call, all or nothing), copied as is from ParaFendri's (ParafendriClosing, API v1.2 § 5; the
 * ZEN document gives the same fields). A field without a value is left out of the body (BC's default).
 */
@Getter
@Setter
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ZenClosing {

	@JsonProperty("locationCode")
	private String locationCode;
	@JsonProperty("fenceNo")
	private String fenceNo;
	/** yyyy-MM-dd */
	@JsonProperty("postingDate")
	private String postingDate;
	@JsonProperty("closingAmount")
	private BigDecimal closingAmount;
	@JsonProperty("ticketCount")
	private Integer ticketCount;
	@JsonProperty("returnCount")
	private Integer returnCount;
	@JsonProperty("cashedReturnCount")
	private Integer cashedReturnCount;
	@JsonProperty("cashedReturnAmount")
	private BigDecimal cashedReturnAmount;
	@JsonProperty("cashierName")
	private String cashierName;
	@JsonProperty("cashierClosingAmount")
	private BigDecimal cashierClosingAmount;
	@JsonProperty("responsibleName")
	private String responsibleName;
	@JsonProperty("responsibleClosingAmount")
	private BigDecimal responsibleClosingAmount;
	@JsonProperty("payments")
	private List<Payment> payments = new ArrayList<>();

	/** One payment of the closing: locationCode and fenceNo are the closing's, not sent here. */
	@Getter
	@Setter
	@NoArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static class Payment {

		/** The payment method's code in the store (its ERP payment class: ESPECES, CHEQUES...). */
		@JsonProperty("paymentClass")
		private String paymentClass;
		@JsonProperty("customerNo")
		private String customerNo;
		@JsonProperty("amount")
		private BigDecimal amount;
		@JsonProperty("titleNo")
		private String titleNo;
		/** yyyy-MM-dd */
		@JsonProperty("dueDate")
		private String dueDate;
		@JsonProperty("drawerName")
		private String drawerName;
		@JsonProperty("ticketNo")
		private String ticketNo;
	}
}
