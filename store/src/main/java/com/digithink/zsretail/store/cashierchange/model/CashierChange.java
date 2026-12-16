package com.digithink.zsretail.store.cashierchange.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.ForeignKey;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;

import org.hibernate.annotations.Immutable;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.UserAccount;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 3.9.0, "passation de caisse" (docs/modules/cashier-change.md): one line each time the drawer of an open session changes
 * hands. The holder now is the session's cashier (CashierSession.cashier); this table keeps the history. Store only, as
 * PosMachine. Append-only: no setter, every column not updatable, {@link Immutable} (Hibernate writes no UPDATE), and a
 * repository that neither edits nor deletes. Not the DrawerHandoverService of 3.2.0, which is the money left in the
 * drawer at the closing.
 */
@Entity
@Immutable
@Table(name = "cashier_change", indexes = @Index(name = "ix_cashier_change_session", columnList = "cashier_session_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CashierChange {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(optional = false)
	@JoinColumn(name = "cashier_session_id", nullable = false, updatable = false,
			foreignKey = @ForeignKey(name = "fk_cashier_change_session"))
	private CashierSession session;

	@Enumerated(EnumType.STRING)
	@Column(name = "type", nullable = false, updatable = false, length = 20)
	private CashierChangeType type;

	/** Who held the drawer; null for an OPEN or a TAKE. */
	@ManyToOne
	@JoinColumn(name = "old_cashier_id", updatable = false, foreignKey = @ForeignKey(name = "fk_cashier_change_old_cashier"))
	private UserAccount oldCashier;

	/** Who holds it from now; null for an OPEN or a LEAVE. */
	@ManyToOne
	@JoinColumn(name = "new_cashier_id", updatable = false, foreignKey = @ForeignKey(name = "fk_cashier_change_new_cashier"))
	private UserAccount newCashier;

	@Column(name = "changed_at", nullable = false, updatable = false)
	private LocalDateTime changedAt;

	/** The user signed in or identified who did it. */
	@ManyToOne(optional = false)
	@JoinColumn(name = "recorded_by_id", nullable = false, updatable = false,
			foreignKey = @ForeignKey(name = "fk_cashier_change_recorded_by"))
	private UserAccount recordedBy;

	/** The cash the new holder counted, and the cash expected at that moment; null without a count. */
	@Column(name = "counted_cash", updatable = false)
	private Double countedCash;

	@Column(name = "expected_cash", updatable = false)
	private Double expectedCash;

	private CashierChange(CashierSession session, CashierChangeType type, UserAccount oldCashier, UserAccount newCashier,
			UserAccount recordedBy, LocalDateTime changedAt) {
		if (session == null || recordedBy == null || changedAt == null) {
			throw new IllegalArgumentException("A change of cashier needs its session, who recorded it and its time.");
		}
		this.session = session;
		this.type = type;
		this.oldCashier = oldCashier;
		this.newCashier = newCashier;
		this.recordedBy = recordedBy;
		this.changedAt = changedAt;
	}

	/** The session opened by this user (the écart d'ouverture is his, SessionOpeners); nobody holds the drawer yet. */
	public static CashierChange open(CashierSession session, UserAccount opener, LocalDateTime at) {
		return new CashierChange(session, CashierChangeType.OPEN, null, null, opener, at);
	}

	/** A drawer nobody held, taken. */
	public static CashierChange take(CashierSession session, UserAccount newCashier, UserAccount recordedBy,
			LocalDateTime at) {
		return new CashierChange(session, CashierChangeType.TAKE, null, required(newCashier), recordedBy, at);
	}

	/** The drawer passed from a cashier to another. */
	public static CashierChange change(CashierSession session, UserAccount oldCashier, UserAccount newCashier,
			UserAccount recordedBy, LocalDateTime at) {
		return new CashierChange(session, CashierChangeType.CHANGE, required(oldCashier), required(newCashier), recordedBy,
				at);
	}

	/** The drawer left, nobody taking over. */
	public static CashierChange leave(CashierSession session, UserAccount oldCashier, UserAccount recordedBy,
			LocalDateTime at) {
		return new CashierChange(session, CashierChangeType.LEAVE, required(oldCashier), null, recordedBy, at);
	}

	private static UserAccount required(UserAccount cashier) {
		if (cashier == null) {
			throw new IllegalArgumentException("A change of cashier needs its cashier.");
		}
		return cashier;
	}
}
