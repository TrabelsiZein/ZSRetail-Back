package com.digithink.zsretail.headoffice.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.headoffice.dto.VoucherHoldDTO;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;
import com.digithink.zsretail.headoffice.repository.HoVoucherRepository;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 3, part 3f (docs/roadmap/exchange.md "Part 3f"): the voucher holds never confirmed. A hold is
 * confirmed by the using sale's copy, normally within one sales push; one still HOLD after
 * {@code headoffice.voucher-hold-unconfirmed-after-hours} (default {@value #DEFAULT_UNCONFIRMED_AFTER_HOURS}) is listed:
 * a sale rolled back whose release was lost, a store that stopped pushing. Nothing is released automatically: a head
 * office user releases one by hand (its own right), the use row keeping who did it.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
@Log4j2
public class HoVoucherHolds {

	public static final long DEFAULT_UNCONFIRMED_AFTER_HOURS = 24;

	/** 404 of a release: no use with this id. */
	public static final String HOLD_UNKNOWN = "VOUCHER_HOLD_UNKNOWN";

	private final HoVoucherUseRepository uses;
	private final HoVoucherRepository vouchers;
	private final long unconfirmedAfterHours;
	private final Supplier<LocalDateTime> clock;

	/** The event of a release by hand (written only where the event log is on: never on a head office in version 1). */
	@Autowired(required = false)
	private AdminEvents adminEvents;

	@Autowired
	public HoVoucherHolds(HoVoucherUseRepository uses, HoVoucherRepository vouchers,
			@Value("${headoffice.voucher-hold-unconfirmed-after-hours:" + DEFAULT_UNCONFIRMED_AFTER_HOURS + "}")
			long unconfirmedAfterHours) {
		this(uses, vouchers, unconfirmedAfterHours, LocalDateTime::now);
	}

	/** The tests' constructor: the clock given. */
	public HoVoucherHolds(HoVoucherUseRepository uses, HoVoucherRepository vouchers, long unconfirmedAfterHours,
			Supplier<LocalDateTime> clock) {
		this.uses = uses;
		this.vouchers = vouchers;
		this.unconfirmedAfterHours = Math.max(0, unconfirmedAfterHours);
		this.clock = clock;
	}

	public long getUnconfirmedAfterHours() {
		return unconfirmedAfterHours;
	}

	/** The holds still HOLD after the key's hours, oldest first. */
	@Transactional(readOnly = true)
	public List<VoucherHoldDTO> unconfirmed() {
		LocalDateTime now = clock.get();
		return uses.findHoldsBefore(now.minusHours(unconfirmedAfterHours)).stream().map(use -> row(use, now))
				.collect(Collectors.toList());
	}

	/**
	 * Releases a hold by hand: HOLD becomes RELEASED (no longer counted against the voucher's rest), released_by the
	 * user's login. Already released: no change. Confirmed: refused (409 FOREIGN_VOUCHER_USE_CONFIRMED). Unknown id: 404.
	 */
	@Transactional
	public VoucherHoldDTO release(Long id, UserAccount user) {
		HoVoucherUse use = (id == null ? null : uses.findWithStores(id).orElse(null));
		if (use == null) {
			throw new ForeignReturnRefusal(404, HOLD_UNKNOWN, "No voucher hold " + id, params("id", id));
		}
		if (HoVoucherUse.CONFIRMED.equals(use.getStatus())) {
			throw new ForeignReturnRefusal(409, HoForeignVouchersService.USE_CONFIRMED, "The use of voucher "
					+ use.getVoucher().getVoucherNumber() + " by sale " + use.getSalesNumber() + " is confirmed",
					params("salesNumber", use.getSalesNumber()));
		}
		LocalDateTime now = clock.get();
		if (HoVoucherUse.HOLD.equals(use.getStatus())) {
			vouchers.lockById(use.getVoucher().getId());
			String login = user == null ? null : user.getUsername();
			use.setStatus(HoVoucherUse.RELEASED);
			use.setReleasedAt(now);
			use.setReleasedBy(login == null ? "?" : login);
			use.setUpdatedAt(now);
			uses.save(use);
			log.warn("Head office: voucher '{}' of store '{}': the hold of sale '{}' of store '{}' ({}) released by hand"
					+ " by '{}'", use.getVoucher().getVoucherNumber(), use.getVoucher().getStore().getCode(),
					use.getSalesNumber(), use.getStore().getCode(), use.getAmount(), use.getReleasedBy());
			if (adminEvents != null) {
				adminEvents.voucherHoldReleased(user, use.getId(), use.getVoucher().getVoucherNumber(),
						use.getVoucher().getStore().getCode(), use.getStore().getCode(), use.getSalesNumber(),
						use.getAmount());
			}
		}
		return row(use, now);
	}

	static VoucherHoldDTO row(HoVoucherUse use, LocalDateTime now) {
		VoucherHoldDTO row = new VoucherHoldDTO();
		row.setId(use.getId());
		row.setStoreCode(use.getStore().getCode());
		row.setStoreName(use.getStore().getName());
		row.setVoucherNumber(use.getVoucher().getVoucherNumber());
		row.setVoucherStoreCode(use.getVoucher().getStore().getCode());
		row.setVoucherStoreName(use.getVoucher().getStore().getName());
		row.setAmount(use.getAmount());
		row.setSalesNumber(use.getSalesNumber());
		row.setHeldAt(use.getHeldAt());
		row.setAgeHours(use.getHeldAt() == null ? null : Duration.between(use.getHeldAt(), now).toHours());
		row.setStatus(use.getStatus());
		row.setReleasedAt(use.getReleasedAt());
		row.setReleasedBy(use.getReleasedBy());
		return row;
	}

	private static Map<String, Object> params(String key, Object value) {
		Map<String, Object> params = new java.util.LinkedHashMap<>();
		params.put(key, value);
		return params;
	}
}
