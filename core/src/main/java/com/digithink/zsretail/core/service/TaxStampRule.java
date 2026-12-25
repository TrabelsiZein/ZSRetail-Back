package com.digithink.zsretail.core.service;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.DoubleSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.GeneralSetupChangeLog;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.repository.GeneralSetupChangeLogRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 2.2.1, step 5: the one rule of the tax stamp (timbre fiscal) for both sides. The stamp is active when the General
 * Setup ENABLE_TAX_STAMP reads as on (true in any case, or 1) AND the TAX_STAMP item exists. The sale adds its line
 * by this rule, and GET /config sends it as taxStampActive: the till adds the amount only on that boolean. Until
 * 2.2.0 the till read 'true' or '1' and the server "true" (any case) plus the item, so a store with 1, or without the
 * item, showed a total the server did not record. For the value the General Setup screen writes (true / false) and an
 * existing item, nothing changes.
 * <p>
 * 3.12.0: its amount too ({@link #amount}), kept in memory: a cart's price takes it out of the till's total without a query.
 */
@Service
@Log4j2
public class TaxStampRule implements GeneralSetupChangeListener {

	public static final String SETTING = "ENABLE_TAX_STAMP";

	/** Its amount, in millimes. */
	public static final String AMOUNT_SETTING = "TAX_STAMP_VALUE_MILLIMES";

	public static final String ITEM_CODE = "TAX_STAMP";

	/** 3.12.0: how long after a change a ticket may still carry the stamp of before: longer than any cart stays open. */
	public static final int TICKET_HOURS = 24;

	@Autowired
	private GeneralSetupRepository generalSetupRepository;

	@Autowired
	private GeneralSetupChangeLogRepository changes;

	@Autowired
	private ItemRepository itemRepository;

	/** What was read last: is the stamp active (null: not read yet), and its amount (null: not read yet). */
	private volatile Boolean knownActive;
	private volatile Double knownAmount;

	/** The setting reads as on: true, TRUE (any case) or 1, spaces around ignored. */
	public static boolean settingOn(String value) {
		if (value == null) {
			return false;
		}
		String trimmed = value.trim();
		return "true".equalsIgnoreCase(trimmed) || "1".equals(trimmed);
	}

	/** The TAX_STAMP item when the stamp is active, otherwise empty. */
	public Optional<Item> activeItem() {
		Optional<Item> item = itemWhen(generalSetupRepository.findByCode(SETTING).map(GeneralSetup::getValeur).orElse(null));
		knownActive = item.isPresent();
		return item;
	}

	private Optional<Item> itemWhen(String setting) {
		return settingOn(setting) ? itemRepository.findByItemCode(ITEM_CODE) : Optional.empty();
	}

	/** The boolean of GET /config. */
	public boolean active() {
		return activeItem().isPresent();
	}

	/**
	 * 3.12.0: the stamp a ticket of the till carries, in TND, 0 when it is not active. From memory: read the first time, then
	 * again when an administrator changes one of its two settings, and at each GET /config (a till that opens) for the switch.
	 * An amount changed by hand in the database is seen after a restart.
	 */
	public double amount() {
		Boolean active = knownActive;
		if (active == null) {
			active = active();
		}
		if (!active) {
			return 0.0;
		}
		Double amount = knownAmount;
		if (amount == null) {
			amount = amountOf(generalSetupRepository.findByCode(AMOUNT_SETTING).map(GeneralSetup::getValeur).orElse(null));
			knownAmount = amount;
		}
		return amount;
	}

	/**
	 * 3.12.0: the stamp of one ticket, in TND. The one its till counted in the total ({@code sent}, 0: none) when it was really in
	 * force: the present one, or one that a change replaced in the last {@link #TICKET_HOURS} hours. Any other amount, or none sent
	 * (a till of before): the present one.
	 */
	public double ofTicket(Double sent, DoubleSupplier present) {
		double now = present.getAsDouble();
		if (sent == null || millimes(sent) == millimes(now)) {
			return now;
		}
		if (wasInForce(sent, LocalDateTime.now().minusHours(TICKET_HOURS))) {
			return millimes(sent) / 1000.0;
		}
		log.warn("A till sent the fiscal stamp {}, not in force in the last {} hours: {} is used", sent, TICKET_HOURS, now);
		return now;
	}

	/** Whether the stamp was this amount at a moment since then: the two settings of now, their changes undone one by one. */
	private boolean wasInForce(double amount, LocalDateTime since) {
		if (amount < 0 || Double.isNaN(amount) || amount > 0 && !itemRepository.findByItemCode(ITEM_CODE).isPresent()) {
			return false;
		}
		String on = valueOf(SETTING);
		String millimes = valueOf(AMOUNT_SETTING);
		for (GeneralSetupChangeLog change : changes
				.findByCodeInAndCreatedAtGreaterThanEqualOrderByIdDesc(Arrays.asList(SETTING, AMOUNT_SETTING), since)) {
			if (SETTING.equals(change.getCode())) {
				on = change.getOldValue();
			} else {
				millimes = change.getOldValue();
			}
			if (millimes(settingOn(on) ? amountOf(millimes) : 0.0) == millimes(amount)) {
				return true;
			}
		}
		return false;
	}

	private String valueOf(String code) {
		return generalSetupRepository.findByCode(code).map(GeneralSetup::getValeur).orElse(null);
	}

	private static long millimes(double amount) {
		return Math.round(amount * 1000);
	}

	/** The amount the setting says, in TND: 100 millimes without a value, or with one that is not a number. */
	public static double amountOf(String millimes) {
		if (millimes != null && !millimes.trim().isEmpty()) {
			try {
				return Integer.parseInt(millimes.trim()) / 1000.0;
			} catch (NumberFormatException e) {
				log.warn("Invalid TAX_STAMP_VALUE_MILLIMES: {}, using 100", millimes);
			}
		}
		return 0.1;
	}

	@Override
	public void changed(String code, String oldValue, String newValue) {
		if (SETTING.equals(code)) {
			knownActive = itemWhen(newValue).isPresent();
		} else if (AMOUNT_SETTING.equals(code)) {
			knownAmount = amountOf(newValue);
		}
	}
}
