package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.VoucherCopyDTO;
import com.digithink.zsretail.core.link.dto.VoucherSnapshotDTO;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 3, part 3c (docs/roadmap/exchange.md "Part 3c"): when the store's "accepts the vouchers of the
 * other stores" switch turns on, its open vouchers (PENDING, something left) are sent once to the head office's registry
 * (POST /ho/vouchers/snapshot), with their figures as they are now, so the vouchers made before (whose copies carry no
 * use) are known there as they really are. Sent at each heartbeat until the head office acknowledges it, then never
 * again while the switch stays on; the acknowledgement is saved in hol_link_right (code {@link #CODE}), so a restart does
 * not send it again. The switch off forgets it: turned on again later, a new snapshot is sent. Runs on the heartbeat
 * thread (HeartbeatJob), never in a till's path; a failure only waits for the next heartbeat.
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Log4j2
public class VoucherSnapshot {

	public static final String CODE = "FOREIGN_VOUCHERS_SNAPSHOT";

	private final LinkRightRepository rights;
	private final Supplier<List<ReturnVoucher>> openVouchers;
	private final Function<VoucherSnapshotDTO, HeadOfficeCallResult> send;
	private final Supplier<LocalDateTime> clock;

	@Autowired
	public VoucherSnapshot(LinkRightRepository rights, ReturnVoucherRepository vouchers, HeadOfficeClient client) {
		this(rights, () -> vouchers.findByStatus(TransactionStatus.PENDING), client::pushVoucherSnapshot,
				LocalDateTime::now);
	}

	/** The tests' constructor: the vouchers, the call and the clock given. */
	public VoucherSnapshot(LinkRightRepository rights, Supplier<List<ReturnVoucher>> openVouchers,
			Function<VoucherSnapshotDTO, HeadOfficeCallResult> send, Supplier<LocalDateTime> clock) {
		this.rights = rights;
		this.openVouchers = openVouchers;
		this.send = send;
		this.clock = clock;
	}

	/**
	 * After a heartbeat answered (heartbeat thread): the switch on and no acknowledgement saved, the snapshot is sent;
	 * the switch off, the acknowledgement is forgotten. Returns true when a snapshot was acknowledged by this call.
	 */
	public synchronized boolean afterHeartbeat(boolean takesPart) {
		Optional<LinkRight> saved = rights.findByCode(CODE);
		boolean acknowledged = saved.isPresent() && Boolean.TRUE.equals(saved.get().getGranted());
		if (!takesPart) {
			if (acknowledged) {
				LinkRight right = saved.get();
				right.setGranted(false);
				right.setReceivedAt(clock.get());
				rights.save(right);
			}
			return false;
		}
		if (acknowledged) {
			return false;
		}
		VoucherSnapshotDTO snapshot = snapshot();
		HeadOfficeCallResult result = send.apply(snapshot);
		if (result == null || result.getState() != com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState.ONLINE) {
			log.warn("Head office link: the vouchers snapshot ({} open voucher(s)) not acknowledged, sent again at the next"
					+ " heartbeat ({})", snapshot.getVouchers().size(), result == null ? "no answer" : result.getMessage());
			return false;
		}
		LinkRight right = saved.orElseGet(LinkRight::new);
		right.setCode(CODE);
		right.setGranted(true);
		right.setReceivedAt(clock.get());
		rights.save(right);
		log.info("Head office link: the vouchers snapshot acknowledged ({} open voucher(s))", snapshot.getVouchers().size());
		return true;
	}

	/** The open vouchers now: PENDING with something left, their figures as stored. */
	VoucherSnapshotDTO snapshot() {
		VoucherSnapshotDTO snapshot = new VoucherSnapshotDTO();
		snapshot.setTakenAt(clock.get());
		List<VoucherCopyDTO> copies = new ArrayList<>();
		for (ReturnVoucher voucher : openVouchers.get()) {
			if (rest(voucher) <= 0) {
				continue;
			}
			VoucherCopyDTO copy = new VoucherCopyDTO();
			copy.setVoucherNumber(voucher.getVoucherNumber());
			copy.setReturnNumber(voucher.getReturnHeader() == null ? null : voucher.getReturnHeader().getReturnNumber());
			copy.setVoucherDate(voucher.getVoucherDate());
			copy.setAmount(voucher.getVoucherAmount());
			copy.setUsedAmount(SalesCopyMapper.uncheckedUsed(voucher)); // 3d + 3e: the uses held there are counted there
			copy.setForfeitedAmount(voucher.getForfeitedAmount());
			copy.setExpiryDate(voucher.getExpiryDate());
			copy.setStatus(voucher.getStatus() == null ? null : voucher.getStatus().name());
			copies.add(copy);
		}
		snapshot.setVouchers(copies);
		return snapshot;
	}

	/** As ReturnVoucherService.getRemainingAmount: the amount less the used and given-up amounts, to the millime. */
	static double rest(ReturnVoucher voucher) {
		double amount = voucher.getVoucherAmount() == null ? 0.0 : Quantities.roundAmount(voucher.getVoucherAmount());
		double used = voucher.getUsedAmount() == null ? 0.0 : Quantities.roundAmount(voucher.getUsedAmount());
		double forfeited = voucher.getForfeitedAmount() == null ? 0.0 : Quantities.roundAmount(voucher.getForfeitedAmount());
		return Quantities.roundAmount(amount - used - forfeited);
	}
}
