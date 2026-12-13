package com.digithink.zsretail.core.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Index;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;
import javax.persistence.PrePersist;
import javax.persistence.PreUpdate;

import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.utils.Quantities;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Return header entity - represents product returns
 */
@Entity
// 3.2.0: the returns of a session (the tickets X / Z, the Sessions list, the page Écarts de caisse), by an index (db/3.2.0/update.sql step 19; Hibernate creates it on a new database)
@Table(indexes = @Index(name = "ix_return_header_session", columnList = "cashier_session_id"))
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class ReturnHeader extends _BaseEntity {

	@Column(nullable = false, unique = true)
	private String returnNumber;

	@Column(nullable = false)
	private LocalDateTime returnDate = LocalDateTime.now();

	/**
	 * The ticket given back. 3.7.0, exchange step 2, part 2c: null for a ticket of another store of the network (it is not
	 * in this database): the snapshot below says which ticket it was.
	 */
	@ManyToOne
	@JoinColumn(name = "original_sales_header_id")
	private SalesHeader originalSalesHeader;

	/**
	 * 3.7.0, exchange step 2, part 2c (docs/roadmap/exchange.md): the snapshot of a ticket of another store given back in an
	 * exchange, as the head office answered it (call 1); all null on a return of this store's own ticket. Read through
	 * {@link #originalTicketNumber()} and the readers of the originals when originalSalesHeader is null.
	 */
	@Column(name = "original_store_code", length = 50)
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String originalStoreCode;

	@Column(name = "original_store_name")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String originalStoreName;

	@Column(name = "original_sales_number")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String originalSalesNumber;

	@Column(name = "original_sales_date")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private LocalDateTime originalSalesDate;

	@Column(name = "original_customer_code")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String originalCustomerCode;

	/** 2e: the loyalty card the ticket of another store was sold with (null without one, and on every other return). */
	@Column(name = "original_loyalty_card")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private String originalLoyaltyCard;

	/**
	 * 3.7.0, exchange 2e: set during a return of this store's own ticket when the head office did not answer the question
	 * of the other stores' returns (the reason, in French): call 2 is then not made (the cashier waits once), and the
	 * return's event RETURN_NOT_CHECKED gives this reason. Never saved, never in the JSON.
	 */
	@javax.persistence.Transient
	@com.fasterxml.jackson.annotation.JsonIgnore
	@lombok.ToString.Exclude
	@lombok.EqualsAndHashCode.Exclude
	private String headOfficeSilence;

	@ManyToOne
	@JoinColumn(name = "created_by_user")
	private UserAccount createdByUser;

	@ManyToOne
	@JoinColumn(name = "cashier_session_id")
	private CashierSession cashierSession;

	@Enumerated(EnumType.STRING)
	private ReturnType returnType;

	@Enumerated(EnumType.STRING)
	private TransactionStatus status = TransactionStatus.COMPLETED;

	private Double totalReturnAmount;

	private String notes;

	// Reference to return voucher if return type is RETURN_VOUCHER
	@ManyToOne
	@JoinColumn(name = "return_voucher_id")
	private ReturnVoucher returnVoucher;

	// ERP synchronization fields
	@Enumerated(EnumType.STRING)
	private SynchronizationStatus synchronizationStatus = SynchronizationStatus.NOT_SYNCHED;

	private String erpNo; // Document_No from Dynamics NAV

	/**
	 * 3.6.0: the ERP already held a return under this number with another total (ErpAmountConflict): that total; null
	 * otherwise. The return stays TOTALLY_SYNCHED (never posted again).
	 */
	@Column(name = "erp_conflict_amount")
	private Double erpConflictAmount;

	private Double discountPercentage;

	/**
	 * 3.7.0, exchange part 1b (docs/roadmap/exchange.md): the ticket sold against this return in an exchange. Null: not an
	 * exchange (every return of before). The return keeps its type RETURN_VOUCHER: the ERP export, the closing and the
	 * tickets X / Z read it as any voucher return. A plain id, no relation, no index; in the JSON only when set.
	 */
	@Column(name = "exchange_sales_header_id")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Long exchangeSalesHeaderId;

	/**
	 * 3.1.0 (test log I-07): the amount given back is stored to the millime, half up ({@link Quantities#roundAmount}),
	 * as the voucher made from it; the discount percentage stays as computed.
	 */
	/** 3.7.0, exchange 2c: a return of a ticket of another store (its snapshot set, no original in this database). */
	public boolean foreignOriginal() {
		return originalSalesHeader == null && originalStoreCode != null;
	}

	/** 3.7.0, exchange 2c: the number of the ticket given back, this store's or the snapshot's; null when neither. */
	public String originalTicketNumber() {
		return originalSalesHeader != null ? originalSalesHeader.getSalesNumber() : originalSalesNumber;
	}

	/** 3.7.0, exchange 2c: the date of the ticket given back, this store's or the snapshot's; null when neither. */
	public LocalDateTime originalTicketDate() {
		return originalSalesHeader != null ? originalSalesHeader.getSalesDate() : originalSalesDate;
	}

	@PrePersist
	@PreUpdate
	public void roundAmounts() {
		totalReturnAmount = Quantities.roundAmountOrNull(totalReturnAmount);
	}
}

