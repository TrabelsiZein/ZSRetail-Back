package com.digithink.zsretail.headoffice.service;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.PaymentCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.headoffice.model.HoVoucher;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoVoucherRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 3, part 3f (docs/roadmap/exchange.md "Part 3f"): what a ticket copy says about its voucher
 * payments, in the copy's transaction (SalesCopyReceiver.saveTicket), whatever the stores' switches now.
 * <ul>
 * <li>A payment checked at the head office (voucherNumber and voucherStoreCode): the sale's use of that voucher, keyed
 * (using store, sale number, voucher), is CONFIRMED with the copy's amount (the sum of the sale's payments of the
 * voucher). Already confirmed: nothing (a copy sent again). No live hold (none, or released): recorded CONFIRMED all the
 * same, with a WARN: the sale happened. A use confirmed by another store than the issuing store is copied down to the
 * issuing store (copies down VOUCHER_USES, code {@code USE:<id>}).</li>
 * <li>A voucher payment not checked (voucherNumber alone): the store went on without the head office's answer. A HOLD
 * of the same key is released ({@value HoVoucherUse#BY_SALES_COPY}): the store reports that use itself, as unchecked,
 * so it is never counted twice. No hold: nothing (the exchange's own credit voucher, a voucher taken leniently).</li>
 * </ul>
 * A copy whose payments name no voucher (every copy of a store not taking part) changes nothing here.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
@Log4j2
public class HoVoucherUseConfirmer {

	static final String COMPLETED = "COMPLETED";

	private final HoVoucherRepository vouchers;
	private final HoVoucherUseRepository uses;
	private final StoreRepository stores;
	private final Supplier<LocalDateTime> clock;

	/** The copies down (null in tests that do not look at them): a use confirmed elsewhere for its issuing store. */
	private CopiesDownFeed feed;

	@Autowired
	public HoVoucherUseConfirmer(HoVoucherRepository vouchers, HoVoucherUseRepository uses, StoreRepository stores) {
		this(vouchers, uses, stores, LocalDateTime::now);
	}

	/** The tests' constructor: the clock given. */
	public HoVoucherUseConfirmer(HoVoucherRepository vouchers, HoVoucherUseRepository uses, StoreRepository stores,
			Supplier<LocalDateTime> clock) {
		this.vouchers = vouchers;
		this.uses = uses;
		this.stores = stores;
		this.clock = clock;
	}

	@Autowired(required = false)
	public void setFeed(CopiesDownFeed feed) {
		this.feed = feed;
	}

	/** The code of a use in the copies down VOUCHER_USES. */
	public static String code(HoVoucherUse use) {
		return "USE:" + use.getId();
	}

	/** A ticket copy's voucher payments, in the caller's transaction (the copy's). */
	public void fromTicket(Store store, TicketCopyDTO copy) {
		if (store == null || copy == null || copy.getPayments() == null || blank(copy.getSalesNumber())
				|| !COMPLETED.equalsIgnoreCase(trim(copy.getStatus()))) {
			return;
		}
		String salesNumber = copy.getSalesNumber().trim();
		Map<String, Group> groups = new LinkedHashMap<>();
		for (PaymentCopyDTO payment : copy.getPayments()) {
			if (payment == null || blank(payment.getVoucherNumber())) {
				continue;
			}
			String number = payment.getVoucherNumber().trim();
			String issuer = blank(payment.getVoucherStoreCode()) ? null : payment.getVoucherStoreCode().trim();
			groups.computeIfAbsent(issuer + "|" + number, key -> new Group(issuer, number)).add(payment.getAmount());
		}
		for (Group group : groups.values()) {
			if (group.issuer == null) {
				releaseLostAnswer(store, salesNumber, group.number);
			} else {
				confirm(store, salesNumber, group);
			}
		}
	}

	private void confirm(Store store, String salesNumber, Group group) {
		if (group.amount() <= 0) {
			return;
		}
		HoVoucher found = vouchers.findAllByNumber(group.number).stream()
				.filter(v -> group.issuer.equalsIgnoreCase(v.getStore().getCode())).findFirst().orElse(null);
		if (found == null) {
			log.warn("Head office: sale '{}' of store '{}' paid {} with voucher '{}' of store '{}', not in the registry:"
					+ " nothing confirmed", salesNumber, store.getCode(), group.amount(), group.number, group.issuer);
			return;
		}
		HoVoucher voucher = vouchers.lockById(found.getId()).orElse(found);
		double amount = group.amount();
		HoVoucherUse use = uses.findByKey(voucher.getId(), store.getId(), salesNumber).orElse(null);
		if (use != null && HoVoucherUse.CONFIRMED.equals(use.getStatus())) {
			if (!same(use.getAmount(), amount)) {
				log.warn("Head office: voucher '{}': the use of sale '{}' of store '{}' is confirmed for {}, the copy sent"
						+ " again says {}: kept as confirmed", group.number, salesNumber, store.getCode(), use.getAmount(),
						amount);
			}
			return;
		}
		boolean live = use != null && HoVoucherUse.HOLD.equals(use.getStatus());
		if (!live) {
			log.warn("Head office: voucher '{}' of store '{}': sale '{}' of store '{}' paid {} with it, checked here, and"
					+ " no hold is live ({}): recorded as confirmed", group.number, group.issuer, salesNumber,
					store.getCode(), amount, use == null ? "none" : use.getStatus());
		} else if (!same(use.getAmount(), amount)) {
			log.warn("Head office: voucher '{}': sale '{}' of store '{}' held {}, its copy says {}: the copy's amount"
					+ " confirmed", group.number, salesNumber, store.getCode(), use.getAmount(), amount);
		}
		if (use == null) {
			use = new HoVoucherUse();
			use.setVoucher(voucher);
			use.setStore(stores.getOne(store.getId()));
			use.setSalesNumber(salesNumber);
			use.setHeldAt(clock.get());
		}
		use.setAmount(amount);
		use.setStatus(HoVoucherUse.CONFIRMED);
		use.setConfirmedAt(clock.get());
		use.setUpdatedAt(clock.get());
		use = uses.save(use);
		log.info("Head office: voucher '{}' of store '{}': the use of sale '{}' of store '{}' confirmed ({})",
				group.number, group.issuer, salesNumber, store.getCode(), amount);
		Long issuerId = voucher.getStore().getId();
		if (feed != null && !issuerId.equals(store.getId())) {
			feed.recordChange(DataDomain.VOUCHER_USES, code(use), StoreTargets.of(Collections.singleton(issuerId)));
		}
	}

	private void releaseLostAnswer(Store store, String salesNumber, String number) {
		for (HoVoucherUse use : uses.findBySale(number, store.getId(), salesNumber)) {
			if (!HoVoucherUse.HOLD.equals(use.getStatus())) {
				continue;
			}
			vouchers.lockById(use.getVoucher().getId());
			use.setStatus(HoVoucherUse.RELEASED);
			use.setReleasedAt(clock.get());
			use.setReleasedBy(HoVoucherUse.BY_SALES_COPY);
			use.setUpdatedAt(clock.get());
			uses.save(use);
			log.info("Head office: voucher '{}': the hold of sale '{}' of store '{}' released ({}): the store went on"
					+ " without the answer and reports this use itself", number, salesNumber, store.getCode(), use.getAmount());
		}
	}

	private static boolean same(Double a, double b) {
		return a != null && Math.abs(Quantities.roundAmount(a) - b) < 0.0005;
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}

	private static String trim(String value) {
		return value == null ? "" : value.trim();
	}

	/** The payments of one voucher in one sale. */
	private static final class Group {

		final String issuer;
		final String number;
		private double sum;

		Group(String issuer, String number) {
			this.issuer = issuer;
			this.number = number;
		}

		void add(Double amount) {
			sum += amount == null ? 0.0 : amount;
		}

		double amount() {
			return Quantities.roundAmount(sum);
		}
	}
}
