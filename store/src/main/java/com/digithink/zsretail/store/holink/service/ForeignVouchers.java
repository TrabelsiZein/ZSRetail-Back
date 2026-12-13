package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.ForeignVouchersSwitch;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 3, part 3a (docs/roadmap/exchange.md): the store's "accepts the vouchers of the other stores"
 * switch, set per store on the head office (ho_store.foreign_vouchers) and received with each heartbeat answer. Saved
 * in hol_link_right (code {@link #CODE}), so it holds after a restart and while the head office is unreachable; never
 * received: off (the store works as before, its vouchers its own business). A heartbeat answer without it (an older
 * head office) keeps the saved value. On every store linked to a head office; none elsewhere (never takes part). The
 * value is read once from the table, then kept with each change. Independent of {@link ForeignReturns}. Part 3b numbers
 * the new vouchers with the store code while it is on (store.service.VoucherNumbers); parts 3c to 3f open the rest.
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Log4j2
public class ForeignVouchers implements ForeignVouchersSwitch {

	public static final String CODE = "FOREIGN_VOUCHERS";

	private final LinkRightRepository repository;

	/** The saved value; null until first read. */
	private volatile Boolean cached;

	public ForeignVouchers(LinkRightRepository repository) {
		this.repository = repository;
	}

	/** On: the store takes part in the vouchers between stores. Off when never received. */
	@Override
	public boolean on() {
		Boolean value = cached;
		if (value == null) {
			value = Boolean.TRUE.equals(saved());
			cached = value;
		}
		return value;
	}

	/** The saved value; null when never received. */
	public Boolean saved() {
		return repository.findByCode(CODE).map(LinkRight::getGranted).orElse(null);
	}

	/**
	 * A heartbeat answer (heartbeat thread): saved when it differs from the saved value, with one INFO line; null (not
	 * sent, an older head office) leaves the saved value.
	 */
	public synchronized void received(Boolean takesPart, LocalDateTime at) {
		if (takesPart == null) {
			return;
		}
		Optional<LinkRight> found = repository.findByCode(CODE);
		if (found.isPresent() && takesPart.equals(found.get().getGranted())) {
			cached = takesPart;
			return;
		}
		LinkRight right = found.orElseGet(LinkRight::new);
		right.setCode(CODE);
		right.setGranted(takesPart);
		right.setReceivedAt(at);
		repository.save(right);
		cached = takesPart;
		log.info("Head office link: the vouchers between stores switch is now {}", takesPart ? "on" : "off");
	}
}
