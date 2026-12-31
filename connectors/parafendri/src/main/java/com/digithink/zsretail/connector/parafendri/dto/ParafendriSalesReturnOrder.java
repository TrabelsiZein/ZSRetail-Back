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
 * 3.6.0: one return as the body of POST companies(id)/salesReturnOrders (API v1.1, § 4.4), the header and its lines
 * (salesReturnOrderLines, inserted in the same POST): the fields of salesOrders plus originalTicketNo. Never sent:
 * orderStatus (set by Business Central: Entered, Posted, Error, Double), amountIncludingVAT (computed by it), and for
 * now the lines' returnReasonCode (no reason in the till, no list of codes from FENDRI yet). Business Central answers
 * the header as {@link ParafendriSalesOrderRow} (number, ticketNo, orderStatus, amountIncludingVAT).
 */
@Getter
@Setter
@NoArgsConstructor
public class ParafendriSalesReturnOrder {

	@JsonProperty("ticketNo")
	private String ticketNo;
	@JsonProperty("originalTicketNo")
	private String originalTicketNo;
	@JsonProperty("customerNo")
	private String customerNo;
	@JsonProperty("locationCode")
	private String locationCode;
	/** yyyy-MM-dd */
	@JsonProperty("orderDate")
	private String orderDate;
	/** yyyy-MM-dd */
	@JsonProperty("postingDate")
	private String postingDate;
	/** The return's total TTC (the amount refunded), a control for Business Central. */
	@JsonProperty("ticketAmount")
	private BigDecimal ticketAmount;
	@JsonProperty("discountPercent")
	private BigDecimal discountPercent;
	/** 3.6.0: never sent (null, left out of the body): it would win over invoiceDiscountPercent in Business Central. */
	@JsonProperty("invoiceDiscountAmount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private BigDecimal invoiceDiscountAmount;
	@JsonProperty("invoiceDiscountPercent")
	private BigDecimal invoiceDiscountPercent;
	@JsonProperty("fenceNo")
	private String fenceNo;
	/**
	 * 3.13.1: the code of the promotion on the whole original ticket; left out of the body without one, or when it
	 * is longer than Business Central takes ({@code ParafendriMapper.CODE_MAX}). Each line keeps its own promotionNo.
	 */
	@JsonProperty("promotionNo")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String promotionNo;
	/** 3.13.1: the code of the ticket's convention, in the header only; left out as promotionNo. */
	@JsonProperty("conventionNo")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionNo;
	@JsonProperty("salesReturnOrderLines")
	private List<ParafendriSalesOrder.Line> salesReturnOrderLines = new ArrayList<>();
}
