package com.digithink.zsretail.headoffice.model;

import java.math.BigDecimal;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.FetchType;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;

import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.utils.Quantities;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/** One line of a {@link HoTicket} (task 2.3). Replaced with its ticket. */
@Entity
@Table(name = "ho_ticket_line", indexes = @Index(name = "ix_ho_ticket_line_ticket", columnList = "ticket_id"))
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class HoTicketLine extends _BaseEntity {

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "ticket_id", nullable = false)
	@JsonIgnore
	@ToString.Exclude
	@EqualsAndHashCode.Exclude
	private HoTicket ticket;

	@Column(nullable = false)
	private Integer lineNo;

	private String itemCode;

	private String itemName;

	/** 2.2.1: as the store sent it, up to 3 decimals; read through {@link #getQuantity()} (2.000 is 2). */
	@Column(precision = Quantities.PRECISION, scale = Quantities.SCALE)
	private BigDecimal quantity;

	private Double unitPrice;

	private Double unitPriceIncludingVat;

	private Integer vatPercent;

	private Double vatAmount;

	private Double discountPercentage;

	private Double discountAmount;

	@Column(length = 20)
	private String discountSource;

	private String promotionCode;

	private Double lineTotal;

	private Double lineTotalIncludingVat;

	/** 3.6.0, conventions step 6, U1: what the line counts toward its card (not null = it counts). JSON only when set. */
	@Column(name = "convention_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionAmount;

	public BigDecimal getQuantity() {
		return Quantities.normalize(quantity);
	}
}
