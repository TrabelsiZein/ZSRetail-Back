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

	/** 3.13.0: the promotion's name as the store sent it; null from an older store (the code alone, as before). */
	@Column(name = "promotion_name", length = 255)
	@Nationalized
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String promotionName;

	private Double lineTotal;

	private Double lineTotalIncludingVat;

	/** 3.6.0, conventions step 6, U1: what the line counts toward its card (not null = it counts). JSON only when set. */
	@Column(name = "convention_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionAmount;

	/** 3.7.0, exchange 2e: false on a line that earned no loyalty points; null otherwise. JSON only when set. */
	@Column(name = "loyalty_eligible")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Boolean loyaltyEligible;

	/**
	 * 3.7.0, sellers B6 (decision 8): the seller's code and name of the line, as the store sent them; null without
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

	/**
	 * 3.11.0 (ZEN, "Remise supplémentaire"): the extra percentage of the line's promotion and what it took, as the store
	 * sent them, already in discountAmount; null without one. JSON only when set.
	 */
	@Column(name = "promotion_extra_percentage")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double promotionExtraPercentage;

	@Column(name = "promotion_extra_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double promotionExtraAmount;

	public BigDecimal getQuantity() {
		return Quantities.normalize(quantity);
	}
}
