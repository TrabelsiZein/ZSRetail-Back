package com.digithink.zsretail.headoffice.service;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.VoucherCopyDTO;
import com.digithink.zsretail.core.link.dto.VoucherSnapshotDTO;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.headoffice.model.HoVoucher;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;
import com.digithink.zsretail.headoffice.repository.HoVoucherRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 3, part 3c (docs/roadmap/exchange.md "Part 3c"): fills the head office's voucher registry
 * (ho_voucher), whatever the stores' switches (the registry is complete when a store turns its switch on).
 * <ul>
 * <li>{@link #fromReturn}: each return copy with a voucher (the push, a live return), in the copy's transaction
 * (SalesCopyReceiver.saveReturn): the voucher's amount, expiry and given-up credit; what is used when the copy carries it
 * (voucherUsedAmount, only from a store taking part), else the amount kept. A cancelled return, or nothing left: CLOSED;
 * a copy without the used amount never opens a closed voucher again.</li>
 * <li>{@link #fromSnapshot}: a store's open vouchers when its switch turns on (POST /ho/vouchers/snapshot), each as the
 * store has it now; the list is complete, so this store's vouchers held as OPEN here, made before the snapshot and not
 * in it (used up or closed at the store, a voucher LOADED whose use was never copied) are closed.</li>
 * </ul>
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
@Log4j2
public class HoVoucherRegistry {

	private static final String CANCELLED = "CANCELLED";
	private static final String PENDING = "PENDING";

	private final HoVoucherRepository vouchers;
	private final StoreRepository stores;
	/** 3.7.0, exchange 3d + 3e (decision 2): the uses through the head office; null in the tests of part 3c. */
	private final HoVoucherUseRepository uses;

	@org.springframework.beans.factory.annotation.Autowired
	public HoVoucherRegistry(HoVoucherRepository vouchers, StoreRepository stores, HoVoucherUseRepository uses) {
		this.vouchers = vouchers;
		this.stores = stores;
		this.uses = uses;
	}

	/** Part 3c's constructor (its tests): without the uses, a snapshot closes as in part 3c. */
	public HoVoucherRegistry(HoVoucherRepository vouchers, StoreRepository stores) {
		this(vouchers, stores, null);
	}

	/** A return copy's voucher, in the caller's transaction (the copy's). Nothing for a return without a voucher. */
	public void fromReturn(Store store, ReturnCopyDTO copy) {
		if (store == null || copy == null || blank(copy.getVoucherNumber())) {
			return;
		}
		String number = copy.getVoucherNumber().trim();
		HoVoucher row = vouchers.findByStoreIdAndVoucherNumber(store.getId(), number).orElse(null);
		if (row == null) {
			row = newRow(store, number, HoVoucher.FROM_RETURN_COPY);
		}
		if (!blank(copy.getReturnNumber())) {
			row.setReturnNumber(copy.getReturnNumber());
		}
		if (row.getVoucherDate() == null) {
			row.setVoucherDate(copy.getReturnDate()); // the voucher is made with its return
		}
		row.setAmount(copy.getVoucherAmount());
		row.setExpiryDate(copy.getVoucherExpiryDate());
		if (copy.getVoucherForfeitedAmount() != null) {
			row.setForfeitedAmount(copy.getVoucherForfeitedAmount());
		}
		boolean usedKnown = copy.getVoucherUsedAmount() != null;
		if (usedKnown) {
			row.setUsedAmount(copy.getVoucherUsedAmount());
		}
		if (CANCELLED.equals(copy.getStatus()) || rest(row) <= 0) {
			row.setStatus(HoVoucher.CLOSED);
		} else if (usedKnown) {
			row.setStatus(HoVoucher.OPEN);
		}
		row.setUpdatedAt(LocalDateTime.now());
		vouchers.save(row);
	}

	/** A store's snapshot of its open vouchers; the vouchers of before it does not name are closed. */
	@Transactional
	public VoucherSnapshotDTO.Answer fromSnapshot(Store store, VoucherSnapshotDTO snapshot) {
		if (snapshot == null || snapshot.getTakenAt() == null) {
			throw new IllegalArgumentException("takenAt is required");
		}
		Set<String> named = new HashSet<>();
		int received = 0;
		for (VoucherCopyDTO copy : snapshot.getVouchers() == null ? new java.util.ArrayList<VoucherCopyDTO>()
				: snapshot.getVouchers()) {
			if (copy == null || blank(copy.getVoucherNumber())) {
				continue;
			}
			String number = copy.getVoucherNumber().trim();
			named.add(number);
			HoVoucher row = vouchers.findByStoreIdAndVoucherNumber(store.getId(), number)
					.orElseGet(() -> newRow(store, number, HoVoucher.FROM_SNAPSHOT));
			if (!blank(copy.getReturnNumber())) {
				row.setReturnNumber(copy.getReturnNumber());
			}
			if (copy.getVoucherDate() != null) {
				row.setVoucherDate(copy.getVoucherDate());
			}
			row.setAmount(copy.getAmount());
			row.setUsedAmount(copy.getUsedAmount() == null ? 0.0 : copy.getUsedAmount());
			row.setForfeitedAmount(copy.getForfeitedAmount());
			row.setExpiryDate(copy.getExpiryDate());
			row.setStatus(PENDING.equals(copy.getStatus()) && rest(row) > 0 ? HoVoucher.OPEN : HoVoucher.CLOSED);
			row.setUpdatedAt(LocalDateTime.now());
			vouchers.save(row);
			received++;
		}
		int closed = 0;
		for (HoVoucher row : vouchers.findAllByStoreIdAndStatus(store.getId(), HoVoucher.OPEN)) {
			if (!named.contains(row.getVoucherNumber())
					&& (row.getVoucherDate() == null || row.getVoucherDate().isBefore(snapshot.getTakenAt()))
					&& !usedByOtherStores(row)) {
				row.setStatus(HoVoucher.CLOSED);
				row.setUpdatedAt(LocalDateTime.now());
				vouchers.save(row);
				closed++;
			}
		}
		log.info("Head office: voucher snapshot of store '{}': {} open voucher(s) received, {} of before closed",
				store.getCode(), received, closed);
		return new VoucherSnapshotDTO.Answer(received, closed);
	}

	/**
	 * 3.7.0, exchange 3d + 3e (decision 2): a snapshot never closes a voucher other stores hold or have confirmed uses
	 * of; it never touches the uses either (they keep counting against the rest, a hold stays confirmable).
	 */
	private boolean usedByOtherStores(HoVoucher row) {
		return uses != null && row.getId() != null && uses.countByOtherStores(row.getId(), row.getStore().getId(),
				java.util.Arrays.asList(HoVoucherUse.HOLD, HoVoucherUse.CONFIRMED)) > 0;
	}

	private HoVoucher newRow(Store store, String number, String source) {
		HoVoucher row = new HoVoucher();
		row.setStore(stores.getOne(store.getId()));
		row.setVoucherNumber(number);
		row.setSource(source);
		row.setStatus(HoVoucher.OPEN);
		return row;
	}

	/** Pure: the amount less the used (unknown: 0) and given-up amounts, to the millime. */
	public static double rest(HoVoucher row) {
		double amount = row.getAmount() == null ? 0.0 : Quantities.roundAmount(row.getAmount());
		double used = row.getUsedAmount() == null ? 0.0 : Quantities.roundAmount(row.getUsedAmount());
		double forfeited = row.getForfeitedAmount() == null ? 0.0 : Quantities.roundAmount(row.getForfeitedAmount());
		return Quantities.roundAmount(amount - used - forfeited);
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}
}
