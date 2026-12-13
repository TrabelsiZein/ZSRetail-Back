package com.digithink.zsretail.core.model;

import java.time.LocalDate;
import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.PrePersist;
import javax.persistence.PreUpdate;

import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.utils.Quantities;
import com.fasterxml.jackson.annotation.JsonIgnore;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Return voucher entity - vouchers issued for returns
 */
@Entity
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class ReturnVoucher extends _BaseEntity {

	@Column(nullable = false, unique = true)
	private String voucherNumber;

	@Column(nullable = false)
	private LocalDateTime voucherDate = LocalDateTime.now();

	@ManyToOne
	@JoinColumn(name = "return_header_id", nullable = false)
	@JsonIgnore
	private ReturnHeader returnHeader;

	@ManyToOne
	@JoinColumn(name = "customer_id")
	private Customer customer;

	@Column(nullable = false)
	private Double voucherAmount;

	@Column(nullable = false)
	private LocalDate expiryDate;

	@Enumerated(EnumType.STRING)
	private TransactionStatus status = TransactionStatus.PENDING;

	private Double usedAmount = 0.0;

	private String notes;

	/**
	 * 3.7.0, exchange part 1b (docs/roadmap/exchange.md): the credit of an exchange the customer gave up (the return
	 * voucher not allowed, the new ticket smaller than the goods given back, the cashier confirmed): the voucher is closed
	 * (COMPLETED) with voucherAmount = usedAmount + forfeitedAmount. Null on every other voucher; in the JSON only when
	 * set. Nothing of it goes to the ERP.
	 */
	@Column(name = "forfeited_amount")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Double forfeitedAmount;

	/**
	 * 3.7.0, exchange step 3, part 3e (docs/roadmap/exchange.md "Part 3d + 3e"): the part of {@link #usedAmount} used here
	 * through a hold at the head office, while the store takes part in the vouchers between stores. The head office counts
	 * those uses from its holds; the return's copy and the snapshot report only the rest of the used amount (the uses not
	 * checked there: offline, before the switch, the exchange's own credit). Null on every voucher never held; in the JSON
	 * only when set.
	 */
	@Column(name = "checked_used_amount")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Double checkedUsedAmount;

	/**
	 * 3.1.0 (test log I-07): the voucher's amount and the amount used are stored to the millime, half up ({@link
	 * Quantities#roundAmount}), as the payments that use it.
	 */
	@PrePersist
	@PreUpdate
	public void roundAmounts() {
		voucherAmount = Quantities.roundAmountOrNull(voucherAmount);
		usedAmount = Quantities.roundAmountOrNull(usedAmount);
		forfeitedAmount = Quantities.roundAmountOrNull(forfeitedAmount);
		checkedUsedAmount = Quantities.roundAmountOrNull(checkedUsedAmount);
	}
}

