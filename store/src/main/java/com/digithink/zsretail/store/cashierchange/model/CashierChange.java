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

	/** Step 6: whether the cash was counted; null: none asked (CASHIER_CHANGE_COUNT on NEVER, an OPEN, a TAKE without a
	 * count due). */
	@Enumerated(EnumType.STRING)
	@Column(name = "count_state", updatable = false, length = 20)
	private CountState countState;

	/**
	 * The cash counted by the cashier who LEAVES the drawer, or by the next one when they could not
	 * (countedBy), and the whole session's expected cash at that moment, frozen; null without a count. The difference is computed, never stored: this line's gap (counted - expected)
	 * less the gap of the session's count before it.
	 */
	@Column(name = "counted_cash", updatable = false)
	private Double countedCash;

	@Column(name = "expected_cash", updatable = false)
	private Double expectedCash;

	/** Who counted; null without a count. */
	@ManyToOne
	@JoinColumn(name = "counted_by_id", updatable = false, foreignKey = @ForeignKey(name = "fk_cashier_change_counted_by"))
	private UserAccount countedBy;

	/** Who carries the difference of this count; null without a count. */
	@ManyToOne
	@JoinColumn(name = "counted_for_id", updatable = false, foreignKey = @ForeignKey(name = "fk_cashier_change_counted_for"))
	private UserAccount countedFor;

	private CashierChange(CashierSession session, CashierChangeType type, UserAccount oldCashier, UserAccount newCashier,
			UserAccount recordedBy, LocalDateTime changedAt, DrawerCount count) {
		if (session == null || recordedBy == null || changedAt == null) {
			throw new IllegalArgumentException("A change of cashier needs its session, who recorded it and its time.");
		}
		this.session = session;
		this.type = type;
		this.oldCashier = oldCashier;
		this.newCashier = newCashier;
		this.recordedBy = recordedBy;
		this.changedAt = changedAt;
		if (count != null) {
			this.countState = count.getState();
			this.countedCash = count.getCounted();
			this.expectedCash = count.getExpected();
			if (count.getState() == CountState.COUNTED) {
				this.countedBy = count.getBy();
				this.countedFor = count.getHolder();
			}
		}
	}

	/** The session opened by this user (the écart d'ouverture is his, SessionOpeners); nobody holds the drawer yet. */
	public static CashierChange open(CashierSession session, UserAccount opener, LocalDateTime at) {
		return new CashierChange(session, CashierChangeType.OPEN, null, null, opener, at, null);
	}

	/** A drawer nobody held, taken; {@code count}: the one due for the cashier before, null when none was. */
	public static CashierChange take(CashierSession session, UserAccount newCashier, UserAccount recordedBy,
			LocalDateTime at, DrawerCount count) {
		return new CashierChange(session, CashierChangeType.TAKE, null, required(newCashier), recordedBy, at,
				count);
	}

	/** The drawer passed from a cashier to another; {@code count}: the old one's, null when none was asked. */
	public static CashierChange change(CashierSession session, UserAccount oldCashier, UserAccount newCashier,
			UserAccount recordedBy, LocalDateTime at, DrawerCount count) {
		return new CashierChange(session, CashierChangeType.CHANGE, required(oldCashier), required(newCashier), recordedBy,
				at, count);
	}

	/** The drawer left, nobody taking over; {@code count}: as for a change. */
	public static CashierChange leave(CashierSession session, UserAccount oldCashier, UserAccount recordedBy,
			LocalDateTime at, DrawerCount count) {
		return new CashierChange(session, CashierChangeType.LEAVE, required(oldCashier), null, recordedBy, at, count);
	}

	private static UserAccount required(UserAccount cashier) {
		if (cashier == null) {
			throw new IllegalArgumentException("A change of cashier needs its cashier.");
		}
		return cashier;
	}
}
