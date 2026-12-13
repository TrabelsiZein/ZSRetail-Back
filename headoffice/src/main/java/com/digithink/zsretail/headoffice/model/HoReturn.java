package com.digithink.zsretail.headoffice.model;

import java.time.LocalDate;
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
 * A store's return as copied to the head office (task 2.3). One row per store + return number; a new copy replaces
 * the content, lines included. createdAt is the first reception, updatedAt the last one.
 */
@Entity
@Table(name = "ho_return",
		uniqueConstraints = @UniqueConstraint(name = "uk_ho_return_store_number", columnNames = { "store_id", "return_number" }),
		indexes = { @Index(name = "ix_ho_return_return_date", columnList = "return_date"),
				// 3.7.0, exchange 2b: what is already returned of a ticket (GET /ho/tickets/{number}, the live returns)
				@Index(name = "ix_ho_return_original_sales_number", columnList = "original_sales_number") })
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class HoReturn extends _BaseEntity {

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "store_id", nullable = false)
	@JsonIgnore
	@ToString.Exclude
	@EqualsAndHashCode.Exclude
	private Store store;

	@Column(name = "return_number", nullable = false)
	private String returnNumber;

	@Column(name = "return_date")
	private LocalDateTime returnDate;

	@Column(length = 20)
	private String status;

	@Column(length = 20)
	private String returnType;

	@Column(name = "original_sales_number") // named for ix_ho_return_original_sales_number (the same column as before)
	private String originalSalesNumber;

	/**
	 * 3.7.0, exchange step 2, part 2b: the code of the store that sold the returned ticket, on the return of another
	 * store's ticket only (as the store sent it); null on a return of the store's own ticket and on every copy of before.
	 * A copy without it keeps the code received (it never changes).
	 */
	@Column(name = "original_store_code", length = 50)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String originalStoreCode;

	private Double totalReturnAmount;

	private Double discountPercentage;

	private String cashierLogin;

	private String cashierName;

	private String sessionNumber;

	private String voucherNumber;

	/**
	 * 3.7.0, exchange part 1d: on an exchange's return, the store's new ticket number and the credit the customer gave
	 * up (null when none); null on every other return and from an older store.
	 */
	@Column(name = "exchange_sales_number", length = 50)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String exchangeSalesNumber;

	@Column(name = "voucher_forfeited_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double voucherForfeitedAmount;

	private Double voucherAmount;

	private LocalDate voucherExpiryDate;

	@Column(length = 1000)
	private String notes;

	// 3.6.0, conventions step 6, U1: the return of a ticket with a convention card, as the store sent it (ReturnCopyDTO);
	// null otherwise, and on every copy of an older store or of before U1. In the JSON only when set.

	@Nationalized
	@Column(name = "convention_code", length = Convention.CODE_LENGTH)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionCode;

	@Nationalized
	@Column(name = "convention_card_number", length = ConventionCard.NUMBER_LENGTH)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private String conventionCardNumber;

	/** The original ticket's completed date: its calendar month gets the amount back. */
	@Column(name = "original_completed_date")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private LocalDateTime originalCompletedDate;

	/** The amount given back (the lines' sum, unrounded); null when no returned line counted. */
	@Column(name = "convention_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionAmount;

	// 3.6.0, conventions step 5, part B2: what the return took back of its ticket's Relevé figures, to the millime, as the
	// store computed them (ReturnCopyDTO); null when it took back no counted line, and on the copies of before B2.

	@Column(name = "convention_public_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionPublicAmount;

	@Column(name = "convention_paid_amount")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Double conventionPaidAmount;

	// 3.7.0, exchange 2e: the loyalty points the return removed and gave back, as the store sent them (ReturnCopyDTO); null
	// on a copy without them (a store not taking part, a ticket without a card, a copy of before 2e): the movements then
	// tell (HoForeignReturnsService). A later copy without them keeps those received.

	@Column(name = "loyalty_points_reversed")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Integer loyaltyPointsReversed;

	@Column(name = "loyalty_points_given_back")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Integer loyaltyPointsGivenBack;

	@OneToMany(mappedBy = "returnCopy", cascade = CascadeType.ALL, orphanRemoval = true)
	@OrderBy("lineNo")
	private List<HoReturnLine> lines = new ArrayList<>();
}
