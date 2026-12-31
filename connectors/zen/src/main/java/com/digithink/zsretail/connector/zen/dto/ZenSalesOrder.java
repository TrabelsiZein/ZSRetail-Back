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
 * 3.7.0, ZEN own stores (step Z4): one ticket as the body of POST companies(id)/salesOrders, the header and its lines
 * (salesOrderLines, inserted in the same POST), as ParaFendri's; ZEN's differences: pricesIncludingVAT sent false
 * (the lines' prices are before VAT; by default Business Central takes the customer's), and each line's variant
 * (variantCode, left out for an item without one). orderStatus and amountIncludingVAT are never sent: Business Central
 * sets them.
 */
@Getter
@Setter
@NoArgsConstructor
public class ZenSalesOrder {

	@JsonProperty("ticketNo")
	private String ticketNo;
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
	/** A ticket prepared for an invoice carries the invoice's name and fiscal registration; left out otherwise. */
	@JsonProperty("billToName")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String billToName;
	@JsonProperty("vatRegistrationNo")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String vatRegistrationNo;
	/**
	 * 3.13.1: the code of the promotion on the whole ticket; left out of the body without one, or when it
	 * is longer than Business Central takes ({@code ZenMapper.CODE_MAX}). Each line keeps its own promotionNo.
	 */
	@JsonProperty("promotionNo")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String promotionNo;
	/** 3.13.1: the code of the ticket's convention, in the header only; left out as promotionNo. */
	@JsonProperty("conventionNo")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionNo;
	@JsonProperty("salesOrderLines")
	private List<Line> salesOrderLines = new ArrayList<>();

	/** One line of the order. */
	@Getter
	@Setter
	@NoArgsConstructor
	public static class Line {

		@JsonProperty("lineNo")
		private Integer lineNo;
		@JsonProperty("itemNo")
		private String itemNo;
		/** The variant sold (size / colour / choice); left out for an item without one (the tax stamp). */
		@JsonProperty("variantCode")
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private String variantCode;
		@JsonProperty("quantity")
		private BigDecimal quantity;
		@JsonProperty("unitPrice")
		private BigDecimal unitPrice;
		@JsonProperty("lineDiscountPercent")
		private BigDecimal lineDiscountPercent;
		@JsonProperty("promotionNo")
		private String promotionNo;
	}
}
