package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.ForeignVouchersSwitch;
import com.digithink.zsretail.core.link.dto.VoucherUseCopyDTO;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.model.ReturnVoucherUse;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;
import com.digithink.zsretail.store.repository.ReturnVoucherUseRepository;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 3, part 3f (docs/roadmap/exchange.md "Part 3f"): the store side of the copies down VOUCHER_USES,
 * the uses of this store's vouchers confirmed in other stores. Each record is kept once in return_voucher_use (voucher,
 * using store, sale number, amount, dates) and raises the voucher's used amount and its checked amount by its amount,
 * under the voucher's row lock: the store's balance follows, and the use is never reported back to the head office
 * (the copies and the snapshot send used − checked). Received again: nothing. A use taking the voucher above its amount
 * (it was also used here without the head office) is applied as it is, with a WARN and, after the step 3 screen test,
 * the Alert VOUCHER_OVER_USED in the event log (written after the use's commit; nothing when the log is off). A code
 * removed is ignored.
 * <p>
 * <b>When it is pulled</b> ({@link #active}): while the store takes part in the vouchers between stores; after its switch
 * is turned off, until its cursor reaches the last change the head office announced in the heartbeat answer
 * (voucherUsesVersion): the uses already confirmed elsewhere still come down. A store that never took part has no such
 * change: it never pulls this domain.
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Log4j2
public class VoucherUsesDownHandler implements DownHandler {

	static final ObjectMapper COPY_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
			.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

	private final ForeignVouchersSwitch foreignVouchers;
	private final ReturnVoucherRepository vouchers;
	private final ReturnVoucherUseRepository uses;
	private final DownCursorRepository cursors;
	private final TransactionOperations transactions;
	private final Supplier<LocalDateTime> clock;

	/** After the step 3 screen test: VOUCHER_OVER_USED written when a use takes the voucher above its amount. */
	private TillEvents tillEvents;

	@Autowired(required = false)
	public void setTillEvents(TillEvents tillEvents) {
		this.tillEvents = tillEvents;
	}

	/** The last VOUCHER_USES change for this store, as the last heartbeat answer said (null: none, or not heard yet). */
	private final AtomicReference<Long> announced = new AtomicReference<>();

	@Autowired
	public VoucherUsesDownHandler(ForeignVouchersSwitch foreignVouchers, ReturnVoucherRepository vouchers,
			ReturnVoucherUseRepository uses, DownCursorRepository cursors, PlatformTransactionManager transactionManager) {
		this(foreignVouchers, vouchers, uses, cursors, new TransactionTemplate(transactionManager), LocalDateTime::now);
	}

	/** The tests' constructor: the transactions and the clock given. */
	public VoucherUsesDownHandler(ForeignVouchersSwitch foreignVouchers, ReturnVoucherRepository vouchers,
			ReturnVoucherUseRepository uses, DownCursorRepository cursors, TransactionOperations transactions,
			Supplier<LocalDateTime> clock) {
		this.foreignVouchers = foreignVouchers;
		this.vouchers = vouchers;
		this.uses = uses;
		this.cursors = cursors;
		this.transactions = transactions;
		this.clock = clock;
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.VOUCHER_USES;
	}

	/** The heartbeat answer's voucherUsesVersion (HeartbeatJob): null when the head office has none for this store. */
	public void announced(Long version) {
		announced.set(version);
	}

	@Override
	public boolean active() {
		if (foreignVouchers.on()) {
			return true;
		}
		Long last = announced.get();
		return last != null && cursor() < last;
	}

	/** The saved cursor of the domain as a number (0: none yet); HeartbeatJob compares it with the announced change (A1). */
	public long cursor() {
		return cursors.findByDomain(DataDomain.VOUCHER_USES).map(saved -> {
			try {
				return Long.parseLong(saved.getCursorValue().trim());
			} catch (RuntimeException e) {
				return 0L;
			}
		}).orElse(0L);
	}

	@Override
	public DownApplyResult apply(List<JsonNode> records, List<String> removed) {
		DownApplyResult result = new DownApplyResult();
		for (JsonNode record : records) {
			VoucherUseCopyDTO copy;
			try {
				copy = COPY_MAPPER.treeToValue(record, VoucherUseCopyDTO.class);
			} catch (Exception e) {
				result.addError(record.path("code").asText("?"), "unreadable (" + e.getMessage() + ")");
				continue;
			}
			String code = copy.getCode() == null ? "?" : copy.getCode();
			if (blank(copy.getVoucherNumber()) || blank(copy.getStoreCode()) || blank(copy.getSalesNumber())
					|| copy.getAmount() == null || Quantities.roundAmount(copy.getAmount()) <= 0) {
				result.addError(code, "incomplete use");
				continue;
			}
			// A database failure goes up: the page is pulled again, nothing is skipped
			Outcome outcome = transactions.execute(status -> applyOne(copy));
			if (outcome == Outcome.APPLIED) {
				result.addApplied();
			} else if (outcome == Outcome.UNCHANGED) {
				result.addUnchanged();
			} else {
				result.addError(code, "voucher " + copy.getVoucherNumber() + " is not in this store");
				log.warn("Head office link: the use of voucher '{}' by sale '{}' of store '{}' ({}) not applied: no such"
						+ " voucher here", copy.getVoucherNumber(), copy.getSalesNumber(), copy.getStoreCode(),
						copy.getAmount());
			}
		}
		return result;
	}

	enum Outcome {
		APPLIED, UNCHANGED, NO_VOUCHER
	}

	private Outcome applyOne(VoucherUseCopyDTO copy) {
		ReturnVoucher voucher = vouchers.lockByVoucherNumber(copy.getVoucherNumber().trim()).orElse(null);
		if (voucher == null) {
			return Outcome.NO_VOUCHER;
		}
		String storeCode = copy.getStoreCode().trim();
		String salesNumber = copy.getSalesNumber().trim();
		if (uses.existsByReturnVoucherIdAndStoreCodeAndSalesNumber(voucher.getId(), storeCode, salesNumber)) {
			return Outcome.UNCHANGED;
		}
		double amount = Quantities.roundAmount(copy.getAmount());
		ReturnVoucherUse use = new ReturnVoucherUse();
		use.setReturnVoucher(voucher);
		use.setStoreCode(storeCode);
		use.setStoreName(copy.getStoreName());
		use.setSalesNumber(salesNumber);
		use.setAmount(amount);
		use.setUsedAt(copy.getUsedAt());
		use.setConfirmedAt(copy.getConfirmedAt());
		use.setReceivedAt(clock.get());
		use.setHeadOfficeCode(copy.getCode());
		uses.save(use);

		double used = Quantities.roundAmount(nz(voucher.getUsedAmount()) + amount);
		voucher.setUsedAmount(used);
		voucher.setCheckedUsedAmount(Quantities.roundAmount(nz(voucher.getCheckedUsedAmount()) + amount));
		double total = Quantities.roundAmount(nz(voucher.getVoucherAmount()));
		if (used >= total && voucher.getStatus() == TransactionStatus.PENDING) {
			voucher.setStatus(TransactionStatus.COMPLETED);
		}
		if (Quantities.roundAmount(used + nz(voucher.getForfeitedAmount())) > total) {
			log.warn("Head office link: voucher '{}' now used {} of {} (with {} given up): the use of sale '{}' of store"
					+ " '{}' came after a use here not checked by the head office", voucher.getVoucherNumber(), used,
					total, nz(voucher.getForfeitedAmount()), salesNumber, storeCode);
			if (tillEvents != null) { // after the step 3 screen test: an Alert in the event log too, after the commit
				tillEvents.voucherOverUsed(voucher, used, total, nz(voucher.getForfeitedAmount()), salesNumber, storeCode,
						amount);
			}
		}
		vouchers.save(voucher);
		log.info("Head office link: voucher '{}': {} used by sale '{}' of store '{}' (copied down)",
				voucher.getVoucherNumber(), amount, salesNumber, storeCode);
		return Outcome.APPLIED;
	}

	private static double nz(Double value) {
		return value == null ? 0.0 : value;
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}
}
