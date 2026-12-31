package com.digithink.zsretail.connector.parafendri.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 3.6.0: one cash session as the body of POST companies(id)/posClosings (API v1.2 § 5.2), its payments inside (§ 5.3,
 * the list payments: one call, all or nothing). A field without a value is left out of the body (BC's default).
 */
@Getter
@Setter
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ParafendriClosing {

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

	/** One payment of the closing (§ 5.3): locationCode and fenceNo are the closing's, not sent here. */
	@Getter
	@Setter
	@NoArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static class Payment {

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
		/** 3.13.1: the N° titre of a B2C payment, beside titleNo; left out of the body without one (ParafendriMapper). */
		@JsonProperty(ParafendriSalesOrder.PARTNER_ORDER_NO)
		private String partnerOrderNo;
		/** 3.13.1: true for a B2C payment; left out of the body otherwise, never false. */
		@JsonProperty(ParafendriSalesOrder.CREDIT_SALE)
		private Boolean creditSale;
	}
}
