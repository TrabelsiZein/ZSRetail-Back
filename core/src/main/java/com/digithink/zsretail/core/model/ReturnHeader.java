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

	@ManyToOne
	@JoinColumn(name = "original_sales_header_id", nullable = false)
	private SalesHeader originalSalesHeader;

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
	@PrePersist
	@PreUpdate
	public void roundAmounts() {
		totalReturnAmount = Quantities.roundAmountOrNull(totalReturnAmount);
	}
}

