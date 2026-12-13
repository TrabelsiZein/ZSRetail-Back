package com.digithink.zsretail.headoffice.model;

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
 * 3.7.0, exchange step 3, part 3c (docs/roadmap/exchange.md): a use of a voucher through the head office, keyed (voucher,
 * using store, sale number): POST /ho/vouchers/{number}/hold takes it (HOLD), sent again it is the same row; /release
 * gives it back (RELEASED) after the using sale rolled back; the sales push of the using sale confirms it (CONFIRMED,
 * part 3e). A HOLD or CONFIRMED use counts against the voucher's rest; a RELEASED one does not.
 */
@Entity
@Table(name = "ho_voucher_use",
		uniqueConstraints = @UniqueConstraint(name = "uk_ho_voucher_use_key", columnNames = { "voucher_id", "store_id",
				"sales_number" }),
		indexes = @Index(name = "ix_ho_voucher_use_status", columnList = "status"))
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class HoVoucherUse extends _BaseEntity {

	public static final String HOLD = "HOLD";
	public static final String CONFIRMED = "CONFIRMED";
	public static final String RELEASED = "RELEASED";

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "voucher_id", nullable = false, foreignKey = @ForeignKey(name = "fk_ho_voucher_use_voucher"))
	@JsonIgnore
	@ToString.Exclude
	@EqualsAndHashCode.Exclude
	private HoVoucher voucher;

	/** The using store (the caller of the hold). */
	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "store_id", nullable = false, foreignKey = @ForeignKey(name = "fk_ho_voucher_use_store"))
	@JsonIgnore
	@ToString.Exclude
	@EqualsAndHashCode.Exclude
	private Store store;

	@Column(name = "sales_number", nullable = false, length = 50)
	private String salesNumber;

	@Column(name = "amount", nullable = false)
	private Double amount;

	@Column(name = "status", nullable = false, length = 12)
	private String status = HOLD;

	@Column(name = "held_at")
	private LocalDateTime heldAt;

	@Column(name = "confirmed_at")
	private LocalDateTime confirmedAt;

	@Column(name = "released_at")
	private LocalDateTime releasedAt;

	/**
	 * 3.7.0, exchange step 3, part 3f: who released the hold when it was not the using store's own release: the login of
	 * a head office user (by hand, HoVoucherHolds), or {@value #BY_SALES_COPY} (the sale's copy showed the store went on
	 * without the head office's answer); null otherwise.
	 */
	@Column(name = "released_by", length = 100)
	private String releasedBy;

	/** 3.7.0, part 3f: {@link #releasedBy} of a hold released by the sale's copy (the lost answer). */
	public static final String BY_SALES_COPY = "SALES_COPY";
}
