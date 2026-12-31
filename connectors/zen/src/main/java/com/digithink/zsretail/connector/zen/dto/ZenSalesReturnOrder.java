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
 * 3.7.0, ZEN own stores (step Z6): one return as the body of POST companies(id)/salesReturnOrders, the header and its
 * lines (salesReturnOrderLines, inserted in the same POST), as ParaFendri's (ParafendriSalesReturnOrder): the fields of
 * salesOrders plus originalTicketNo. ZEN's differences: pricesIncludingVAT sent false (the lines' prices are before
 * VAT), each line's variant (variantCode, {@link ZenSalesOrder.Line}). Never sent: orderStatus and amountIncludingVAT
 * (Business Central's), the lines' returnReasonCode (no reason in the till).
 */
@Getter
@Setter
@NoArgsConstructor
public class ZenSalesReturnOrder {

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
	/** Never sent (null, left out of the body): it would win over invoiceDiscountPercent in Business Central. */
	@JsonProperty("invoiceDiscountAmount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private BigDecimal invoiceDiscountAmount;
	@JsonProperty("invoiceDiscountPercent")
	private BigDecimal invoiceDiscountPercent;
	@JsonProperty("fenceNo")
	private String fenceNo;
	/** The lines' prices are before VAT: always false. */
	@JsonProperty("pricesIncludingVAT")
	private Boolean pricesIncludingVAT = Boolean.FALSE;
	/**
	 * 3.13.1: the code of the promotion on the whole original ticket; left out of the body without one, or when it
	 * is longer than Business Central takes ({@code ZenMapper.CODE_MAX}). Each line keeps its own promotionNo.
	 */
	@JsonProperty("promotionNo")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String promotionNo;
	/** 3.13.1: the code of the ticket's convention, in the header only; left out as promotionNo. */
	@JsonProperty("conventionNo")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionNo;
	@JsonProperty("salesReturnOrderLines")
	private List<ZenSalesOrder.Line> salesReturnOrderLines = new ArrayList<>();
}
