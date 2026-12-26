package com.digithink.zsretail.core.model;

import java.math.BigDecimal;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;
import javax.persistence.PrePersist;
import javax.persistence.PreUpdate;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.digithink.zsretail.core.utils.Quantities;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Sales line entity - line items for sales
 */
@Entity
// 3.2.0: the lines of a ticket (the Journal, the tickets X / Z, the discounts of the page Écarts de caisse), by an index (db/3.2.0/update.sql step 19; Hibernate creates it on a new database)
@Table(indexes = { @Index(name = "ix_sales_line_sales_header", columnList = "sales_header_id"),
		// 3.7.0, sellers: is a seller used (never deleted then), the report per seller (db/3.7.0/update.sql, sales-line-seller)
		@Index(name = "ix_sales_line_seller", columnList = "seller_id") })
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class SalesLine extends _BaseEntity {

	@ManyToOne
	@JoinColumn(name = "sales_header_id", nullable = false)
	@JsonIgnore
	private SalesHeader salesHeader;

	@ManyToOne
	@JoinColumn(name = "item_id", nullable = false)
	private Item item;

	/** 2.2.1: up to 3 decimals; read through {@link #getQuantity()}, so 2.000 travels as 2. */
	@Column(nullable = false, precision = Quantities.PRECISION, scale = Quantities.SCALE)
	private BigDecimal quantity;

	@Column(nullable = false)
	private Double unitPrice;

	private Double discountPercentage;

	private Double discountAmount;

	@Column(nullable = false)
	private Double lineTotal;

	private Double vatAmount;

	private Integer vatPercent;

	@Column(nullable = false)
	private Double unitPriceIncludingVat;

	@Column(nullable = false)
	private Double lineTotalIncludingVat;

	/**
	 * 3.1.2: the item's CMP (net, HT, 3 decimals) when the ticket was completed, so the margin of a past day never moves;
	 * null on a pending ticket and when the cost was unknown at that time (the lines sold before 3.1.2 included). Written
	 * once, on the insert (never in an UPDATE); never in JSON (the admin ticket detail sends it apart, with the right).
	 */
	@Column(name = "unit_cost", precision = 19, scale = 3, updatable = false)
	@JsonIgnore
	private BigDecimal unitCost;

	// Transient fields for convenience
	private transient Long salesHeaderId;

	private transient Long itemId;

	@Column(nullable = false)
	private Boolean synched = false;

	/**
	 * Origin of the discount applied on this line. Values: MANUAL | SALES_PRICE |
	 * SALES_DISCOUNT | PROMOTION Null when no discount was applied.
	 */
	@Column(name = "discount_source", length = 20)
	private String discountSource;

	/**
	 * Promotion that produced the discount on this line. Set only when
	 * discountSource = PROMOTION.
	 * groupItems/getItem are excluded from serialization here so ticket responses
	 * keep their pre-1.10 shape and never lazy-load the group member list. 3.11.0: nor the promotion's extra discount as it
	 * is today: what this line took is promotionExtraPercentage / promotionExtraAmount.
	 */
	@ManyToOne
	@JoinColumn(name = "promotion_id")
	@JsonIgnoreProperties({"groupItems", "getItem", "extraDiscountPercentage", "extraStartDate", "extraEndDate", "parts",
			"giftLabel"})
	private Promotion promotion;

	/**
	 * 3.11.0 (ZEN, "Remise supplémentaire", docs/modules/promotion.md): the extra percentage of the promotion this line was
	 * sold with, and what it took, VAT included, to the millime. Both are already in the line's one discount (discountAmount):
	 * the promotion's own part is discountAmount - promotionExtraAmount. Written together by the sale's save, only when the
	 * two parts add up to the line's discount; null otherwise (no extra, every line of before). In the JSON only when set.
	 */
	@Column(name = "promotion_extra_percentage")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Double promotionExtraPercentage;

	@Column(name = "promotion_extra_amount")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Double promotionExtraAmount;

	/**
	 * 3.6.0, conventions step 2, part B3: the convention of the line's promotion when it is reserved to one (written by
	 * the server from the promotion at the save); null otherwise. In the JSON only when set.
	 */
	@Column(name = "convention_id")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Long conventionId;

	/**
	 * 3.6.0, conventions limits L1 (ConventionUsage): what the line counts toward its card's "amount per month", TTC,
	 * after the ticket discount: the part given at the convention price (the line's TTC x the ticket's factor; L2's cap
	 * keeps its share). Null on a line that does not count (no card, a public line, the fiscal stamp, a held ticket).
	 */
	@Column(name = "convention_amount")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Double conventionAmount;

	/**
	 * 3.6.0, loyalty rules A and B: false when the line earned no loyalty points at the sale (a promotion or a discount
	 * with rule A off, a clearance price with rule B off; LoyaltyEligibility), written by LoyaltyService.earnPoints;
	 * null: the line earned (every line of a programme with both rules on, every ticket of before). Returns remove points
	 * only for the lines that earned. In the JSON only when set.
	 */
	@Column(name = "loyalty_eligible")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Boolean loyaltyEligible;

	/** The quantity without trailing zeros (the column has 3 decimals): 2.000 is 2, 0.200 is 0.2. */
	/**
	 * 3.7.0, sellers (docs/modules/sellers.md): the seller of the line ("conseiller de vente"), a row of the store's table
	 * seller (no foreign key: core does not know that table; a seller a line names is never deleted). Null: no seller (the
	 * module off, "Sans vendeur", every line of before). Written by the sale's save from the till's sellerId, only while
	 * seller.enabled is on; never by the generic API. A return line takes its original line's.
	 */
	@Column(name = "seller_id")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Long sellerId;

	/** 3.7.0: the seller's code, filled when a ticket is read back or copied up (store SellerNames); never stored. */
	@javax.persistence.Transient
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String sellerCode;

	/** 3.7.0: the seller's name, as sellerCode. */
	@javax.persistence.Transient
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String sellerName;

	public BigDecimal getQuantity() {
		return Quantities.normalize(quantity);
	}

	/**
	 * 3.1.0 (test log I-07): the line's amounts are stored to the millime, half up ({@link Quantities#roundAmount}), on
	 * every save. The unit prices are prices, not amounts, and keep their precision (a unit price including VAT is often
	 * HT x 1.19 with 4 decimals); the discount percentage stays as sent.
	 */
	@PrePersist
	@PreUpdate
	public void roundAmounts() {
		discountAmount = Quantities.roundAmountOrNull(discountAmount);
		lineTotal = Quantities.roundAmountOrNull(lineTotal);
		vatAmount = Quantities.roundAmountOrNull(vatAmount);
		lineTotalIncludingVat = Quantities.roundAmountOrNull(lineTotalIncludingVat);
	}
}
