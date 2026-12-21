package com.digithink.zsretail.store.cashcount.model;

import java.math.BigDecimal;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import com.digithink.zsretail.core.model._BaseEntity;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 3.11.0, cash counted by notes and coins (docs/modules/cash-count.md): one note or coin of this store's list. A line is
 * known by its type and its value, which never change; it is switched off (active, _BaseEntity), never deleted. The table:
 * db/3.11.0/update.sql, section cash-count, in Hibernate's form (CashCountTablesTest).
 */
@Entity
@Table(name = "cash_denomination", uniqueConstraints = @UniqueConstraint(name = "uk_cash_denomination",
		columnNames = { "type", "face_value" }))
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class CashDenomination extends _BaseEntity {

	@Enumerated(EnumType.STRING)
	@Column(name = "type", nullable = false, updatable = false, length = 10)
	private DenominationType type;

	/** In dinars, 3 decimals. */
	@Column(name = "face_value", nullable = false, updatable = false, precision = 10, scale = 3)
	private BigDecimal faceValue;

	@Column(name = "display_order", nullable = false)
	private int displayOrder;

	public CashDenomination(DenominationType type, BigDecimal faceValue, boolean active, int displayOrder) {
		this.type = type;
		this.faceValue = faceValue;
		this.active = active;
		this.displayOrder = displayOrder;
	}
}
