package com.digithink.zsretail.store.cashcount.model;

import java.math.BigDecimal;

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
import com.digithink.zsretail.store.cashierchange.model.CashierChange;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 3.11.0 (docs/modules/cash-count.md): how many of one note or coin a count found. Only the detail of an amount kept
 * elsewhere, as before (session_cash_count, cashier_change): nothing is computed from it, and it is not sent to the head
 * office nor the ERP. The note's type and value are copied, so a change of the list never changes an old count.
 * Append-only, as CashierChange.
 */
@Entity
@Immutable
@Table(name = "cash_count_detail", indexes = @Index(name = "ix_cash_count_detail_session", columnList = "cashier_session_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CashCountDetail {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(optional = false)
	@JoinColumn(name = "cashier_session_id", nullable = false, updatable = false,
			foreignKey = @ForeignKey(name = "fk_cash_count_detail_session"))
	private CashierSession session;

	@Enumerated(EnumType.STRING)
	@Column(name = "step", nullable = false, updatable = false, length = 20)
	private CashCountStep step;

	/** The change of cashier this count belongs to; null at the closing and at the final closing. */
	@ManyToOne
	@JoinColumn(name = "cashier_change_id", updatable = false, foreignKey = @ForeignKey(name = "fk_cash_count_detail_change"))
	private CashierChange cashierChange;

	@Enumerated(EnumType.STRING)
	@Column(name = "type", nullable = false, updatable = false, length = 10)
	private DenominationType type;

	@Column(name = "face_value", nullable = false, updatable = false, precision = 10, scale = 3)
	private BigDecimal faceValue;

	@Column(name = "quantity", nullable = false, updatable = false)
	private int quantity;

	private CashCountDetail(CashierSession session, CashCountStep step, CashierChange cashierChange, DenominationType type,
			BigDecimal faceValue, int quantity) {
		if (session == null || type == null || faceValue == null || quantity <= 0) {
			throw new IllegalArgumentException("A count's detail needs its session, its note or coin and a quantity above 0.");
		}
		this.session = session;
		this.step = step;
		this.cashierChange = cashierChange;
		this.type = type;
		this.faceValue = faceValue;
		this.quantity = quantity;
	}

	/** A line of the count of this change of cashier, already written. */
	public static CashCountDetail change(CashierChange change, DenominationType type, BigDecimal value, int quantity) {
		return new CashCountDetail(change.getSession(), CashCountStep.CHANGE, change, type, value, quantity);
	}

	/** A line of the cashier's closing. */
	public static CashCountDetail closing(CashierSession session, DenominationType type, BigDecimal value, int quantity) {
		return new CashCountDetail(session, CashCountStep.CLOSING, null, type, value, quantity);
	}

	/** A line of the responsible's final closing. */
	public static CashCountDetail finalClosing(CashierSession session, DenominationType type, BigDecimal value,
			int quantity) {
		return new CashCountDetail(session, CashCountStep.FINAL_CLOSING, null, type, value, quantity);
	}
}
