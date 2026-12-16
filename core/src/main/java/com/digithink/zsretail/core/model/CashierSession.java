package com.digithink.zsretail.core.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.PrePersist;
import javax.persistence.PreUpdate;

import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.utils.Quantities;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Cashier session entity - represents a cashier's shift/session When POS user
 * opens his shift, creates a session When closing, counts the money and closes
 * the session
 */
@Entity
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class CashierSession extends _BaseEntity {

	@Column(nullable = false, unique = true)
	private String sessionNumber;

	/**
	 * The cashier who holds the drawer now. 3.9.0, "passation de caisse" (docs/modules/cashier-change.md): may be null, a
	 * drawer that waits for a cashier; no service opens or leaves a session without one yet. Nullable here too, not only
	 * in the table: on a column said "never null" Hibernate reads the session with an inner join, and a session without a
	 * cashier (and through it its tickets' session) would silently be missing.
	 */
	@ManyToOne
	@JoinColumn(name = "cashier_id")
	private UserAccount cashier;

	@Column(nullable = false)
	private LocalDateTime openedAt;

	private LocalDateTime closedAt;

	@Enumerated(EnumType.STRING)
	private SessionStatus status = SessionStatus.OPENED;

	// Opening cash fund (font de caisse)
	@Column(nullable = false)
	private Double openingCash;

	// Real cash - what should be in cashier (openingCash + cash sales - change
	// given)
	private Double realCash;

	// POS user closure cash - cash counted by POS user when closing session
	private Double posUserClosureCash;

	// Responsible closure cash - cash counted by responsible user when verifying
	private Double responsibleClosureCash;

	// Responsible user who verified the count
	@ManyToOne
	@JoinColumn(name = "verified_by_user")
	private UserAccount verifiedBy;

	private LocalDateTime verifiedAt;

	private String verificationNotes;

	@Enumerated(EnumType.STRING)
	private SynchronizationStatus synchronizationStatus = SynchronizationStatus.NOT_SYNCHED;

	private String erpNo; // External reference from ERP (e.g., document number)

	/**
	 * 3.6.0: the ERP already held a closing under this session number with other receipts or another number of payment
	 * lines (ErpAmountConflict): the ERP's receipts; null otherwise. The session stays TOTALLY_SYNCHED (never posted
	 * again).
	 */
	@Column(name = "erp_conflict_amount")
	private Double erpConflictAmount;

	/**
	 * 3.1.0 (test log I-07): the expected cash (realCash) is stored to the millime, half up ({@link
	 * Quantities#roundAmount}), as the tickets and returns it adds up.
	 */
	@PrePersist
	@PreUpdate
	public void roundAmounts() {
		realCash = Quantities.roundAmountOrNull(realCash);
	}
}
