package com.digithink.zsretail.core.model;

import java.math.BigDecimal;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;

import com.digithink.zsretail.core.utils.Quantities;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Return line entity - line items for returns
 */
@Entity
// 3.2.0: the lines of a return (the Journal), by an index (db/3.2.0/update.sql step 19; Hibernate creates it on a new database)
// 3.6.0, conventions limits L1: the returns of a sales line (ConventionUsage gives a card's returned amounts back to
// the month of the original sale), by an index (db/3.6.0/update.sql)
@Table(indexes = { @Index(name = "ix_return_line_return_header", columnList = "return_header_id"),
		@Index(name = "ix_return_line_original_sales_line", columnList = "original_sales_line_id") })
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class ReturnLine extends _BaseEntity {

	@ManyToOne
	@JoinColumn(name = "return_header_id", nullable = false)
	@JsonIgnore
	private ReturnHeader returnHeader;

	@ManyToOne
	@JoinColumn(name = "original_sales_line_id", nullable = false)
	@JsonIgnore
	private SalesLine originalSalesLine;

	@ManyToOne
	@JoinColumn(name = "item_id", nullable = false)
	private Item item;

	/** 2.2.2: up to 3 decimals; read through {@link #getQuantity()}, so 2.000 travels as 2. */
	@Column(nullable = false, precision = Quantities.PRECISION, scale = Quantities.SCALE)
	private BigDecimal quantity;

	@Column(nullable = false)
	private Double unitPrice; // HT (excluding VAT)

	@Column(nullable = false)
	private Double unitPriceIncludingVat; // TTC (including VAT)

	@Column(nullable = false)
	private Double lineTotal; // HT (excluding VAT)

	@Column(nullable = false)
	private Double lineTotalIncludingVat; // TTC (including VAT)

	/**
	 * 3.1.2: the unit cost of the original sales line, null included (a return reverses exactly the cost its sale counted).
	 * Written once, on the insert; never in JSON.
	 */
	@Column(name = "unit_cost", precision = 19, scale = 3, updatable = false)
	@JsonIgnore
	private BigDecimal unitCost;

	private String notes;

	// ERP synchronization field
	private Boolean synched = false;

	/** The quantity without trailing zeros (the column has 3 decimals): 2.000 is 2, 0.200 is 0.2. */
	public BigDecimal getQuantity() {
		return Quantities.normalize(quantity);
	}
}

