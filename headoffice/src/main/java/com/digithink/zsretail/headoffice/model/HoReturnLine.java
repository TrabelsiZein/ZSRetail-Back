package com.digithink.zsretail.headoffice.model;

import java.math.BigDecimal;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.FetchType;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.utils.Quantities;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** One line of a {@link HoReturn} (task 2.3). Replaced with its return. */
@Entity
@Table(name = "ho_return_line", indexes = @Index(name = "ix_ho_return_line_return", columnList = "return_id"))
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class HoReturnLine extends _BaseEntity {

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "return_id", nullable = false)
	@JsonIgnore
	@ToString.Exclude
	@EqualsAndHashCode.Exclude
	private HoReturn returnCopy;

	@Column(nullable = false)
	private Integer lineNo;

	/**
	 * 3.7.0, exchange step 2, part 2b: the position of the returned line in its ticket's copy (HoTicketLine.lineNo), as
	 * the store sent it (a store taking part in the exchanges between stores); null otherwise and on every copy of before
	 * (then the head office matches the line by its item code, docs/roadmap/exchange.md "Part 2b").
	 */
	@Column(name = "original_line_no")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Integer originalLineNo;

	private String itemCode;

	private String itemName;

	/** 2.2.2: up to 3 decimals, stored as the store sent it; read without trailing zeros (2, 0.2). */
	@Column(precision = Quantities.PRECISION, scale = Quantities.SCALE)
	private BigDecimal quantity;

	private Double unitPrice;

	private Double unitPriceIncludingVat;

	private Double lineTotal;

	private Double lineTotalIncludingVat;

	@Column(length = 1000)
	private String notes;

	/** 3.6.0, conventions step 6, U1: the share of its original line's amount it gives back. JSON only when set. */
	@Column(name = "convention_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionAmount;

	/**
	 * 3.7.0, sellers B6 (decision 8): the seller's code and name of the sold line (decision 5), as the store sent them; null without
	 * a seller. Stored as sent, never looked up: the head office has no seller table.
	 */
	@Column(name = "seller_code", length = 20)
	@Nationalized
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String sellerCode;

	@Column(name = "seller_name", length = 100)
	@Nationalized
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String sellerName;

	public BigDecimal getQuantity() {
		return Quantities.normalize(quantity);
	}
}
