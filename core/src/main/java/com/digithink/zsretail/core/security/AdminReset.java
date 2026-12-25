package com.digithink.zsretail.core.security;

import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.UserAccountRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0 (docs/modules/sign-in.md, "The only administrator forgot their password"): a line signin.reset-admin=&lt;value&gt; in the outside
 * file gives the user "admin" the password of the installation again, at the start, and switches them on; they choose their own
 * at the sign-in ({@link FactoryPasswords}). Only who has the server can write it. Each value works once, so a line left there
 * does nothing at the next starts.
 */
@Component
@Log4j2
public class AdminReset {

	private static final String KEY = "signin.reset-admin";

	private final String value;
	private final AdminResetRepository used;
	private final UserAccountRepository users;
	private final PasswordEncoder encoder;
	private final AdminEvents events;
	private final TransactionTemplate transaction;

	AdminReset(@Value("${signin.reset-admin:}") String value, AdminResetRepository used, UserAccountRepository users,
			PasswordEncoder encoder, AdminEvents events, PlatformTransactionManager transactions) {
		this.value = value.trim();
		this.used = used;
		this.users = users;
		this.encoder = encoder;
		this.events = events;
		this.transaction = new TransactionTemplate(transactions);
	}

	@EventListener(ApplicationReadyEvent.class)
	public void atStart() {
		if (!value.isEmpty()) {
			reset(value);
		}
	}

	/** Never stops the start: a failure is said, and the value can be used again. */
	void reset(String wanted) {
		if (wanted.length() > AdminResetRow.LONGEST) {
			log.warn("{} is longer than {} characters: nothing was done", KEY, AdminResetRow.LONGEST);
			return;
		}
		try {
			String said = transaction.execute(status -> inTransaction(wanted));
			log.warn("{}={}: {}", KEY, wanted, said);
		} catch (RuntimeException e) {
			log.error("{}={}: the password of '{}' was not reset ({})", KEY, wanted, FactoryPasswords.ADMIN, e.toString());
		}
	}

	private String inTransaction(String wanted) {
		AdminResetRow before = used.findById(wanted).orElse(null);
		if (before != null) {
			return "already used on " + before.getDoneAt() + ", nothing was done; remove the line, or write another value to reset again";
		}
		UserAccount admin = users.findByUsername(FactoryPasswords.ADMIN).orElse(null);
		if (admin == null) {
			return "there is no user '" + FactoryPasswords.ADMIN + "', nothing was done";
		}
		used.insert(wanted, LocalDateTime.now());
		boolean wasOff = !Boolean.TRUE.equals(admin.getActive());
		admin.setPassword(encoder.encode(FactoryPasswords.OF_ADMIN));
		admin.setActive(true);
		admin.setUpdatedBy("System");
		users.save(admin);
		events.adminReset(admin, wasOff);
		return "the user '" + admin.getUsername() + "' has the password of the installation again" + (wasOff ? " and is active again" : "")
				+ "; they choose their own at the sign-in. Remove the line";
	}
}
