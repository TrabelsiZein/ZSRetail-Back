package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, conventions step 6, part S1 (decision 11; docs/modules/conventions.md, "The 'online only' switch"): the
 * store's "online only" switch of the conventions with limits, set per store on the head office (ho_store
 * .convention_requires_online) and received with each heartbeat answer. Saved in hol_link_right (code
 * {@link #CODE}), so it holds after a restart and while the head office is unreachable; never received: off (N2's
 * behaviour). A heartbeat answer without it (an older head office) keeps the saved value. Only at a store whose
 * promotions, and so conventions, are the head office's (a store owning its conventions has no bean: not affected).
 * The value is read once from the table, then kept with each change.
 */
@Component
@ConditionalOnInstallation(Installation.PROMOTIONS_FROM_HEAD_OFFICE)
@Log4j2
public class ConventionRequiresOnline {

	public static final String CODE = "CONVENTION_REQUIRES_ONLINE";

	private final LinkRightRepository repository;

	/** The saved value; null until first read. */
	private volatile Boolean cached;

	public ConventionRequiresOnline(LinkRightRepository repository) {
		this.repository = repository;
	}

	/** On: a convention with a limit needs a current answer of the head office. Off when never received. */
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
	public synchronized void received(Boolean requiresOnline, LocalDateTime at) {
		if (requiresOnline == null) {
			return;
		}
		Optional<LinkRight> found = repository.findByCode(CODE);
		if (found.isPresent() && requiresOnline.equals(found.get().getGranted())) {
			cached = requiresOnline;
			return;
		}
		LinkRight right = found.orElseGet(LinkRight::new);
		right.setCode(CODE);
		right.setGranted(requiresOnline);
		right.setReceivedAt(at);
		repository.save(right);
		cached = requiresOnline;
		log.info("Head office link: the conventions' \"online only\" switch is now {}", requiresOnline ? "on" : "off");
	}
}
