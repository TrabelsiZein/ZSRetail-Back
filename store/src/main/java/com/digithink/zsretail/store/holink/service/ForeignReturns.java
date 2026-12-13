package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.ForeignReturnsSwitch;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 2, part 2a (docs/roadmap/exchange.md): the store's "takes part in the exchanges between stores"
 * switch, set per store on the head office (ho_store.foreign_returns) and received with each heartbeat answer. Saved in
 * hol_link_right (code {@link #CODE}), so it holds after a restart and while the head office is unreachable; never
 * received: off (the store works as before, its tickets its own business). A heartbeat answer without it (an older head
 * office) keeps the saved value. On every store linked to a head office; none elsewhere (never takes part). The value is
 * read once from the table, then kept with each change. Part 2a only carries the switch: what it opens comes with 2c
 * (the other stores' tickets accepted) and 2d (the store's own protected).
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Log4j2
public class ForeignReturns implements ForeignReturnsSwitch {

	public static final String CODE = "FOREIGN_RETURNS";

	private final LinkRightRepository repository;

	/** The saved value; null until first read. */
	private volatile Boolean cached;

	public ForeignReturns(LinkRightRepository repository) {
		this.repository = repository;
	}

	/** On: the store takes part in the exchanges between stores. Off when never received. */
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
		log.info("Head office link: the exchanges between stores switch is now {}", takesPart ? "on" : "off");
	}
}
