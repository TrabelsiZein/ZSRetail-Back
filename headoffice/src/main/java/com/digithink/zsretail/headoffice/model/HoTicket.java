package com.digithink.zsretail.headoffice.model;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import javax.persistence.CascadeType;
import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.FetchType;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.OneToMany;
import javax.persistence.OrderBy;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.model._BaseEntity;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * A store's ticket as copied to the head office (task 2.3). Head office only: the store tables are not reused, a
 * ticket here points to its store and carries codes and names instead of the store's items, customers, users and
 * sessions. One row per store + sales number; a new copy replaces the content, lines and payments included.
 * createdAt is the first reception, updatedAt the last one.
 */
@Entity
@Table(name = "ho_ticket",
		uniqueConstraints = @UniqueConstraint(name = "uk_ho_ticket_store_number", columnNames = { "store_id", "sales_number" }),
		indexes = { @Index(name = "ix_ho_ticket_sales_date", columnList = "sales_date"),
				// 3.7.0, exchange 2b: a ticket found by its number alone, whatever its store (GET /ho/tickets/{number})
				@Index(name = "ix_ho_ticket_sales_number", columnList = "sales_number") })
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class HoTicket extends _BaseEntity {

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "store_id", nullable = false)
	@JsonIgnore
	@ToString.Exclude
	@EqualsAndHashCode.Exclude
	private Store store;

	@Column(name = "sales_number", nullable = false)
	private String salesNumber;

	/**
	 * 3.7.0, exchange part 1d: on an exchange's new ticket, the store's return number it was sold against (the
	 * credit); null on every other ticket and from an older store.
	 */
	@Column(name = "exchange_return_number", length = 50)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String exchangeReturnNumber;

	@Column(name = "sales_date")
	private LocalDateTime salesDate;

	private LocalDateTime completedDate;

	@Column(length = 20)
	private String status;

	private Double subtotal;

	private Double taxAmount;

	private Double discountAmount;

	private Double discountPercentage;

	private Double totalAmount;

	private Double paidAmount;

	private Double changeAmount;

	@Column(length = 20)
	private String discountSource;

	private String promotionCode;

	private String promotionName;

	private String customerCode;

	@Nationalized // 3.7.0: an Arabic name
	private String customerName;

	private String cashierLogin;

	@Nationalized // 3.7.0
	private String cashierName;

	private String sessionNumber;

	private String loyaltyCardNumber;

	@Nationalized // 3.7.0: an Arabic member name
	private String loyaltyMemberName;

	private Integer loyaltyPointsEarned;

	private Integer loyaltyPointsRedeemed;

	private Double loyaltyDeductionAmount;

	/**
	 * 3.7.0, exchange 2e: the goods money the member's points were earned on (TicketCopyDTO.loyaltyEarnBase), for another
	 * store giving the ticket back; null without a member, before 3.6.0, or on a copy of before 2e. JSON only when set.
	 */
	@Column(name = "loyalty_earn_base")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double loyaltyEarnBase;

	private Boolean invoiced;

	private String invoiceNumber;

	private Integer tableNumber;

	@Column(length = 1000)
	private String notes;

	// 3.6.0, conventions step 6, U1 (docs/modules/conventions.md, "The copies up"): the ticket's convention card as the
	// store sent it (TicketCopyDTO), null for a ticket without a card and for every copy of an older store or of before
	// U1. nvarchar (the driver's parameters: N1's counts seek ix_ho_ticket_convention_card). In the JSON only when set.

	@Nationalized
	@Column(name = "convention_code", length = Convention.CODE_LENGTH)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionCode;

	@Nationalized
	@Column(name = "convention_card_number", length = ConventionCard.NUMBER_LENGTH)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionCardNumber;

	/** True: the card's use; false: a benefit that is not a use; null: no benefit. */
	@Column(name = "convention_use")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Boolean conventionUse;

	/** The lines' convention amounts summed (TTC), unrounded: a count rounds its total once. */
	@Column(name = "convention_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionAmount;

	// 3.6.0, conventions step 5, part B2: the Relevé's figures of the ticket as sold, to the millime, as the store computed
	// them (TicketCopyDTO); null without a benefit and on every copy of an older store or sent before B2.

	@Column(name = "convention_public_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionPublicAmount;

	@Column(name = "convention_paid_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionPaidAmount;

	@OneToMany(mappedBy = "ticket", cascade = CascadeType.ALL, orphanRemoval = true)
	@OrderBy("lineNo")
	private List<HoTicketLine> lines = new ArrayList<>();

	@OneToMany(mappedBy = "ticket", cascade = CascadeType.ALL, orphanRemoval = true)
	@OrderBy("lineNo")
	private List<HoTicketPayment> payments = new ArrayList<>();
}
