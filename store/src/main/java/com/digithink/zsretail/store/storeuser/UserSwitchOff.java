package com.digithink.zsretail.store.storeuser;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.service.OpenSessionOfUser;

import lombok.extern.log4j.Log4j2;

/**
 * 3.13.0 (docs/modules/store-users.md, "Switched off with an open session"): a user the head office switched off, or took out of this
 * store, while they hold an open session. They finish it and close it; from then on they open no other one, take no drawer and
 * enter no "Gestion" ({@link #refuses}), and the next heartbeat, answered or not, makes them inactive ({@link #sweep}).
 */
@Log4j2
@Component
@ConditionalOnInstallation(Installation.USERS_FROM_HEAD_OFFICE)
public class UserSwitchOff {

	/** After the closing the till still prints its ticket: switched off sooner, the user would be refused it. */
	static final Duration AFTER_CLOSING = Duration.ofSeconds(10);

	private final UserAccountRepository users;
	private final OpenSessionOfUser sessions;
	private final StoreUserEvents events;
	private final Supplier<Instant> clock;

	/** Seen without a session, and since when: by the id. */
	private final Map<Long, Instant> free = new ConcurrentHashMap<>();

	@Autowired
	public UserSwitchOff(UserAccountRepository users, OpenSessionOfUser sessions, StoreUserEvents events) {
		this(users, sessions, events, Instant::now);
	}

	UserSwitchOff(UserAccountRepository users, OpenSessionOfUser sessions, StoreUserEvents events, Supplier<Instant> clock) {
		this.users = users;
		this.sessions = sessions;
		this.events = events;
		this.clock = clock;
	}

	/** Switched off, and nothing left to close: as an inactive user. */
	public boolean refuses(UserAccount user) {
		return user != null && Boolean.TRUE.equals(user.getSwitchOffWaiting()) && sessions.heldBy(user) == null;
	}

	/** In the caller's transaction. True: somebody just closed their session, to be looked at again soon. */
	public boolean sweep() {
		boolean soon = false;
		List<Long> waiting = new ArrayList<>();
		for (UserAccount user : users.findBySwitchOffWaitingTrue()) {
			waiting.add(user.getId());
			if (sessions.heldBy(user) != null) {
				free.remove(user.getId());
				continue;
			}
			Instant since = free.computeIfAbsent(user.getId(), id -> clock.get());
			if (clock.get().isBefore(since.plus(AFTER_CLOSING))) {
				soon = true;
				continue;
			}
			user.setActive(false);
			user.setSwitchOffWaiting(null);
			user.setUpdatedBy(UserListWriter.BY);
			users.save(user);
			free.remove(user.getId());
			events.switchedOff(user);
			log.info("Head office link: the user {} is inactive now, their session is closed", user.getUsername());
		}
		free.keySet().retainAll(waiting);
		return soon;
	}
}
