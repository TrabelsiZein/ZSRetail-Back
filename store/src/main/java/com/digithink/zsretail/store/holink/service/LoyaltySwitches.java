package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.6.0, conventions step 6, part L1 (decision 11): the store's two loyalty switches set on the head office's Stores page
 * (ho_store.redeem_requires_online, enrol_requires_online; unchanged there) and received with each heartbeat answer,
 * saved in hol_link_right (codes {@link #REDEEM}, {@link #ENROL}) so they hold after a restart and while the head office
 * is unreachable (before L1: in memory only, unset after a restart until the first answer). The rule of S1's switch:
 * each answer overwrites the saved value, in both directions, written only when it changes (one INFO line); a value not
 * sent (an older head office) keeps the saved one; never received: null, read as not required (as before L1).
 * Unlinked (no headoffice.url): no bean, the rows stay and nothing reads them; linked to another head office: its first
 * answer overwrites them (until then the last values apply, the stricter side). canEditMembers and canAdjustPoints stay
 * in memory (HeadOfficeLinkStatus): the head office enforces them on each call.
 */
@Component
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Log4j2
public class LoyaltySwitches {

	public static final String REDEEM = "REDEEM_REQUIRES_ONLINE";
	public static final String ENROL = "ENROL_REQUIRES_ONLINE";

	private final LinkRightRepository repository;

	/** The saved values, read once from the table, then kept with each change (a missing key: not read yet). */
	private final Map<String, Optional<Boolean>> cache = new ConcurrentHashMap<>();

	public LoyaltySwitches(LinkRightRepository repository) {
		this.repository = repository;
	}

	/** Spending points needs a balance refreshed from the head office; null when never received. */
	public Boolean redeemRequiresOnline() {
		return value(REDEEM);
	}

	/** Enrolling needs the head office's answer to the phone check; null when never received. */
	public Boolean enrolRequiresOnline() {
		return value(ENROL);
	}

	/** A heartbeat answer (heartbeat thread): each value sent overwrites the saved one; null (not sent) keeps it. */
	public synchronized void received(Boolean redeemRequiresOnline, Boolean enrolRequiresOnline, LocalDateTime at) {
		save(REDEEM, redeemRequiresOnline, at);
		save(ENROL, enrolRequiresOnline, at);
	}

	private Boolean value(String code) {
		return cache.computeIfAbsent(code, key -> repository.findByCode(key).map(LinkRight::getGranted)).orElse(null);
	}

	private void save(String code, Boolean value, LocalDateTime at) {
		if (value == null) {
			return;
		}
		Optional<LinkRight> found = repository.findByCode(code);
		if (found.isPresent() && value.equals(found.get().getGranted())) {
			cache.put(code, Optional.of(value));
			return;
		}
		LinkRight row = found.orElseGet(LinkRight::new);
		row.setCode(code);
		row.setGranted(value);
		row.setReceivedAt(at);
		repository.save(row);
		cache.put(code, Optional.of(value));
		log.info("Head office link: the loyalty switch {} is now {}", code, value ? "on" : "off");
	}
}
