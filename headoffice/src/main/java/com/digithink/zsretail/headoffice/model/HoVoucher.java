package com.digithink.zsretail.headoffice.model;

import java.time.LocalDate;
import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.FetchType;
import javax.persistence.ForeignKey;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import com.digithink.zsretail.core.model._BaseEntity;
import com.fasterxml.jackson.annotation.JsonIgnore;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * 3.7.0, exchange step 3, part 3c (docs/roadmap/exchange.md): the head office's registry of the stores' return vouchers,
 * one row per (issuing store, voucher number): two stores may have the same number of before (VOU-yyyyMM-NNNNNN), never
 * the same number with a store code. Filled by the return copies (HoVoucherRegistry.fromReturn: amount, expiry, given up,
 * used when the copy carries it), a store's snapshot of its open vouchers when its switch turns on, and, once, the
 * vouchers of the return copies already here (db/3.7.0 section ho-vouchers, source LOADED, used unknown). What other
 * stores take of it goes through ho_voucher_use (holds); {@link #status} is the registry's: OPEN or CLOSED.
 */
@Entity
@Table(name = "ho_voucher",
		uniqueConstraints = @UniqueConstraint(name = "uk_ho_voucher_store_number", columnNames = { "store_id",
				"voucher_number" }),
		indexes = @Index(name = "ix_ho_voucher_number", columnList = "voucher_number"))
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class HoVoucher extends _BaseEntity {

	public static final String OPEN = "OPEN";
	public static final String CLOSED = "CLOSED";

	/** Made from a return copy (the push, or a live return). */
	public static final String FROM_RETURN_COPY = "RETURN_COPY";
	/** Made from the store's snapshot of its open vouchers. */
	public static final String FROM_SNAPSHOT = "SNAPSHOT";
	/** Loaded once from the return copies already at the head office (db/3.7.0 section ho-vouchers). */
	public static final String FROM_LOADED = "LOADED";

	/** The issuing store. */
	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "store_id", nullable = false, foreignKey = @ForeignKey(name = "fk_ho_voucher_store"))
	@JsonIgnore
	@ToString.Exclude
	@EqualsAndHashCode.Exclude
	private Store store;

	@Column(name = "voucher_number", nullable = false, length = 100)
	private String voucherNumber;

	/** The return that gave it; null when only the snapshot named it without its return. */
	@Column(name = "return_number", length = 50)
	private String returnNumber;

	/** When the store made it (store clock): the snapshot closes only the vouchers made before it. */
	@Column(name = "voucher_date")
	private LocalDateTime voucherDate;

	@Column(name = "amount")
	private Double amount;

	/** Used at the issuing store as its last copy or snapshot said; null: unknown (a voucher LOADED, not yet re-sent). */
	@Column(name = "used_amount")
	private Double usedAmount;

	/** Given up in an exchange (3.7.0 part 1b); null when nothing. */
	@Column(name = "forfeited_amount")
	private Double forfeitedAmount;

	@Column(name = "expiry_date")
	private LocalDate expiryDate;

	@Column(name = "status", nullable = false, length = 20)
	private String status = OPEN;

	/** How the row was first made: RETURN_COPY, SNAPSHOT or LOADED. */
	@Column(name = "source", nullable = false, length = 20)
	private String source;
}
