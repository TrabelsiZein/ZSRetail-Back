package com.digithink.zsretail.store.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;

import lombok.extern.log4j.Log4j2;

@Service
@Log4j2
public class ReturnVoucherService extends _BaseService<ReturnVoucher, Long> {

	@Autowired
	private ReturnVoucherRepository returnVoucherRepository;

	/** 3.7.0, exchange 3c: the "accepts the vouchers of the other stores" switch (absent off a linked store). */
	@Autowired(required = false)
	private com.digithink.zsretail.core.link.ForeignVouchersSwitch foreignVouchers;

	/** 3.7.0, exchange 3c: the early push of a voucher's change (absent without a sales push). */
	@Autowired(required = false)
	private com.digithink.zsretail.store.holink.service.VoucherEarlyPush voucherEarlyPush;

	@Override
	protected _BaseRepository<ReturnVoucher, Long> getRepository() {
		return returnVoucherRepository;
	}

	/**
	 * Get voucher by voucher number
	 */
	public Optional<ReturnVoucher> findByVoucherNumber(String voucherNumber) {
		return returnVoucherRepository.findByVoucherNumber(voucherNumber);
	}

	/**
	 * Check if voucher is valid (not expired and not fully used)
	 */
	public boolean isVoucherValid(ReturnVoucher voucher) {
		if (voucher == null) {
			return false;
		}

		// Check if expired
		if (LocalDate.now().isAfter(voucher.getExpiryDate())) {
			return false;
		}

		// Check if fully used (3.1.0: on the millimes, as stored since then; a voucher stored before keeps 4 decimals)
		if (voucher.getUsedAmount() != null
				&& Quantities.roundAmount(voucher.getUsedAmount()) >= Quantities.roundAmount(voucher.getVoucherAmount())) {
			return false;
		}

		// Check status
		if (voucher.getStatus() != TransactionStatus.PENDING) {
			return false;
		}

		return true;
	}

	/**
	 * Get remaining amount on voucher; 3.1.0 (test log I-07): to the millime, so a voucher stored before with 21.3129
	 * offers 21.313, the amount its payment is stored with. 3.7.0 (exchange part 1b): less the credit given up, if any
	 * (null on every voucher of before).
	 */
	public double getRemainingAmount(ReturnVoucher voucher) {
		if (voucher == null) {
			return 0.0;
		}

		double used = voucher.getUsedAmount() != null ? voucher.getUsedAmount() : 0.0;
		double remaining = Quantities.roundAmount(voucher.getVoucherAmount()) - Quantities.roundAmount(used);
		if (voucher.getForfeitedAmount() != null) {
			remaining -= Quantities.roundAmount(voucher.getForfeitedAmount());
		}
		return Quantities.roundAmount(remaining);
	}

	/**
	 * 3.7.0, exchange part 1b: what is left on an exchange's voucher is given up (the return voucher not allowed, the
	 * cashier confirmed): kept as forfeitedAmount, the voucher closed (COMPLETED). Nothing left: nothing changes. Returns
	 * the amount given up.
	 */
	@Transactional(rollbackFor = Exception.class)
	public double forfeitRest(ReturnVoucher voucher) throws Exception {
		double rest = getRemainingAmount(voucher);
		if (rest <= 0.0) {
			return 0.0;
		}
		voucher.setForfeitedAmount(rest);
		voucher.setStatus(TransactionStatus.COMPLETED);
		save(voucher);
		log.info("Voucher {}: {} given up in an exchange, closed", voucher.getVoucherNumber(), rest);
		return rest;
	}

	/**
	 * 3.7.0, exchange step 3, part 3c: while the store takes part in the vouchers between stores, a use of a voucher moves
	 * its return's change time (updated_at), so the sales push sends the return's copy again with what is used now
	 * (voucherUsedAmount), and asks for an early push after the commit. Switch off: nothing, as before.
	 */
	void usedWhileTakingPart(ReturnVoucher voucher) {
		if (foreignVouchers == null || !foreignVouchers.on() || voucher == null) {
			return;
		}
		if (voucher.getReturnHeader() != null) {
			voucher.getReturnHeader().setUpdatedAt(java.time.LocalDateTime.now()); // saved with the transaction
		}
		if (voucherEarlyPush != null) {
			voucherEarlyPush.voucherChanged();
		}
	}

	/**
	 * Use voucher amount (called when voucher is used as payment)
	 */
	@Transactional(rollbackFor = Exception.class)
	public ReturnVoucher useVoucherAmount(String voucherNumber, double requestedAmount) throws Exception {
		double amount = Quantities.roundAmount(requestedAmount); // 3.1.0 (I-07): the debit is the payment's amount, as stored
		ReturnVoucher voucher = returnVoucherRepository.findByVoucherNumber(voucherNumber)
			.orElseThrow(() -> new IllegalArgumentException("Voucher not found: " + voucherNumber));

		if (!isVoucherValid(voucher)) {
			throw new IllegalStateException("Voucher is not valid (expired or fully used)");
		}

		double remaining = getRemainingAmount(voucher);
		if (amount > remaining) {
			throw new IllegalArgumentException("Amount (" + amount + ") exceeds remaining voucher amount (" + remaining + ")");
		}

		double newUsedAmount = Quantities
				.roundAmount((voucher.getUsedAmount() != null ? voucher.getUsedAmount() : 0.0) + amount);
		voucher.setUsedAmount(newUsedAmount);

		// If fully used, mark as completed
		if (newUsedAmount >= Quantities.roundAmount(voucher.getVoucherAmount())) {
			voucher.setStatus(TransactionStatus.COMPLETED);
		}

		voucher = save(voucher);
		usedWhileTakingPart(voucher); // 3.7.0, exchange 3c
		log.info("Voucher amount used: " + voucherNumber + ", amount: " + amount + ", remaining: " + getRemainingAmount(voucher));

		return voucher;
	}

	/**
	 * Get valid vouchers for a customer
	 */
	public List<ReturnVoucher> getValidVouchersForCustomer(Long customerId) {
		// This would need a customer parameter in the repository
		// For now, return all valid vouchers
		return returnVoucherRepository.findByStatusAndExpiryDateAfter(TransactionStatus.PENDING, LocalDate.now());
	}

	/**
	 * Get expired vouchers
	 */
	public List<ReturnVoucher> getExpiredVouchers() {
		return returnVoucherRepository.findByStatusAndExpiryDateBefore(TransactionStatus.PENDING, LocalDate.now());
	}
}

