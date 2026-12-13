package com.digithink.zsretail.store.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.FetchType;
import javax.persistence.ForeignKey;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import com.digithink.zsretail.core.model.ReturnVoucher;
import com.fasterxml.jackson.annotation.JsonIgnore;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * 3.7.0, exchange step 3, part 3f (docs/roadmap/exchange.md "Part 3f"): a use of one of this store's vouchers made in
 * another store and confirmed by the head office, copied down (VOUCHER_USES). One row per (voucher, using store, sale
 * number): received once, it raised the voucher's used amount and its checked amount by the same amount, so the store
 * never reports it back to the head office. Where each use was made stays here.
 */
@Entity
@Table(name = "return_voucher_use", uniqueConstraints = @UniqueConstraint(name = "uk_return_voucher_use_key",
		columnNames = { "return_voucher_id", "store_code", "sales_number" }))
@Data
@NoArgsConstructor
public class ReturnVoucherUse {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "return_voucher_id", nullable = false,
			foreignKey = @ForeignKey(name = "fk_return_voucher_use_voucher"))
	@JsonIgnore
	@ToString.Exclude
	@EqualsAndHashCode.Exclude
	private ReturnVoucher returnVoucher;

	/** The store that took the voucher. */
	@Column(name = "store_code", nullable = false, length = 50)
	private String storeCode;

	@Column(name = "store_name", length = 255)
	private String storeName;

	/** The using sale's number (its store's numbering). */
	@Column(name = "sales_number", nullable = false, length = 50)
	private String salesNumber;

	@Column(name = "amount", nullable = false)
	private Double amount;

	/** When the using store took it (its hold at the head office). */
	@Column(name = "used_at")
	private LocalDateTime usedAt;

	/** When the head office confirmed it. */
	@Column(name = "confirmed_at")
	private LocalDateTime confirmedAt;

	/** When this store received it. */
	@Column(name = "received_at", nullable = false)
	private LocalDateTime receivedAt;

	/** The head office's code of the use (USE:&lt;id&gt;). */
	@Column(name = "head_office_code", length = 50)
	private String headOfficeCode;
}
