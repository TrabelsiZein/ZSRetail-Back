package com.digithink.zsretail.store.storeuser;

import java.util.List;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.eventlog.service.EventLog;
import com.digithink.zsretail.core.eventlog.service.NewEvent;
import com.digithink.zsretail.core.model.UserAccount;

import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;

/**
 * 3.13.0 (docs/modules/store-users.md): the events of a store whose users and roles are the head office's. Never a password nor the
 * code of a badge. It never throws.
 */
@Component
@ConditionalOnInstallation(Installation.USERS_FROM_HEAD_OFFICE)
@RequiredArgsConstructor
@Log4j2
public class StoreUserEvents {

	private final EventLog eventLog;

	/** A list received changed these roles and users; the application's log has every line. */
	public void received(String version, List<String> changes, int notApplied) {
		run(EventCode.USERS_RECEIVED, () -> eventLog.write(NewEvent.of(EventCode.USERS_RECEIVED).subject("USERS", "Utilisateurs")
				.change(null, version).details(EventLog.cut("Utilisateurs et rôles du headoffice appliqués (version " + version + "), "
						+ changes.size() + (changes.size() > 1 ? " changements" : " changement")
						+ (notApplied == 0 ? "" : ", " + notApplied + " refus (identifiant ou badge déjà utilisé ici par quelqu'un d'autre)")
						+ " : " + String.join(" ; ", changes) + ".", EventLogEntry.DETAILS_LENGTH))));
	}

	/** A list refused whole; the store keeps its users. */
	public void refused(String version, String reason) {
		run(EventCode.USERS_REFUSED, () -> eventLog.write(NewEvent.of(EventCode.USERS_REFUSED).subject("USERS", "Utilisateurs")
				.change(null, reason).details("Utilisateurs et rôles du headoffice refusés (version " + version
						+ ") : ce magasin ne sait pas les lire, sa version est plus ancienne que celle du headoffice."
						+ " Le magasin garde ses utilisateurs et ses rôles.")));
	}

	/** Switched off by the head office earlier, their session closed since. */
	public void switchedOff(UserAccount user) {
		run(EventCode.USER_DISABLED, () -> eventLog.write(NewEvent.of(EventCode.USER_DISABLED).subject(user.getId(),
				user.getUsername()).details("Utilisateur " + UserListWriter.label(user) + " désactivé : le headoffice l'avait demandé,"
						+ " sa session de caisse est maintenant clôturée.")));
	}

	private void run(EventCode code, Runnable making) {
		if (!eventLog.stores(code)) {
			return;
		}
		try {
			making.run();
		} catch (RuntimeException e) {
			log.warn("Event log: {} not written ({})", code, e.getClass().getSimpleName());
		}
	}
}
