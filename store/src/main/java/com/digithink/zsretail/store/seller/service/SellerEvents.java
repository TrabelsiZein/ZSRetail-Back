package com.digithink.zsretail.store.seller.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.model.EventLogEntry;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.seller.SellerListPlan;
import com.digithink.zsretail.core.eventlog.service.EventLog;
import com.digithink.zsretail.core.eventlog.service.NewEvent;
import com.digithink.zsretail.store.seller.model.Seller;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, sellers: the Sellers page's gestures in the event log (EventCode SELLER_*, subject SELLER: the seller's id, its
 * code as the label). Nothing when the event log is off; a mistake is one WARN, never the gesture's failure.
 */
@Component
@ConditionalOnInstallation(Installation.SELLER)
@Log4j2
public class SellerEvents {

	private final EventLog eventLog;

	public SellerEvents(EventLog eventLog) {
		this.eventLog = eventLog;
	}

	public static Map<String, String> describe(Seller s) {
		Map<String, String> m = new LinkedHashMap<>();
		if (s == null) {
			return m;
		}
		m.put("Code", s.getCode());
		m.put("Nom", s.getName());
		m.put("Carte", s.getCardNumber());
		return m;
	}

	public void created(Seller s) {
		run(EventCode.SELLER_CREATED, () -> eventLog.write(NewEvent.of(EventCode.SELLER_CREATED).subject(s.getId(), s.getCode())
				.details(label(s) + " créé : " + String.join(" ; ", values(describe(s))) + ".")));
	}

	public void updated(Map<String, String> before, Seller s) {
		run(EventCode.SELLER_UPDATED, () -> {
			List<String> changes = AdminEvents.changes(before, describe(s));
			if (!changes.isEmpty()) {
				eventLog.write(NewEvent.of(EventCode.SELLER_UPDATED).subject(s.getId(), s.getCode())
						.details(label(s) + " modifié : " + String.join(" ; ", changes) + "."));
			}
		});
	}

	public void activeChanged(Seller s, boolean active) {
		EventCode code = active ? EventCode.SELLER_REACTIVATED : EventCode.SELLER_DEACTIVATED;
		run(code, () -> eventLog.write(NewEvent.of(code).subject(s.getId(), s.getCode())
				.change(active ? "inactif" : "actif", active ? "actif" : "inactif")
				.details(label(s) + (active ? " réactivé." : " désactivé."))));
	}

	public void deleted(Seller s) {
		run(EventCode.SELLER_DELETED, () -> eventLog.write(NewEvent.of(EventCode.SELLER_DELETED).subject(s.getId(), s.getCode())
				.details(label(s) + " supprimé : " + String.join(" ; ", values(describe(s))) + ".")));
	}

	public void cardReplaced(Seller s, String before) {
		run(EventCode.SELLER_CARD_REPLACED, () -> eventLog.write(NewEvent.of(EventCode.SELLER_CARD_REPLACED)
				.subject(s.getId(), s.getCode()).change(before, s.getCardNumber())
				.details(label(s) + " : nouvelle carte " + s.getCardNumber() + ", l'ancienne " + before + " n'est plus lue.")));
	}

	/** 3.12.0 (ZEN): the head office's list changed these sellers; written after the list's commit. The log has every line. */
	public void received(String version, List<String> changes, int notApplied) {
		run(EventCode.SELLERS_RECEIVED, () -> eventLog.write(NewEvent.of(EventCode.SELLERS_RECEIVED).subject("SELLERS", "Vendeurs")
				.change(null, version).details(EventLog.cut("Liste des vendeurs du headoffice appliquée (version " + version + "), "
						+ changes.size() + (changes.size() > 1 ? " changements" : " changement")
						+ (notApplied == 0 ? "" : ", " + notApplied + (notApplied > 1 ? " vendeurs non appliqués" : " vendeur non appliqué")
								+ " (code déjà utilisé ici pour un autre nom)")
						+ " : " + String.join(" ; ", changes) + ".", EventLogEntry.DETAILS_LENGTH))));
	}

	/** 3.12.0 (ZEN): the head office's list refused whole; the store keeps its sellers. */
	public void refused(String version, String reason) {
		run(EventCode.SELLERS_REFUSED, () -> eventLog.write(NewEvent.of(EventCode.SELLERS_REFUSED).subject("SELLERS", "Vendeurs")
				.change(null, reason).details("Liste des vendeurs du headoffice refusée (version " + version + ") : "
						+ (SellerListPlan.NO_ACTIVE_SELLER.equals(reason)
								? "elle ne laisse aucun vendeur actif dans ce magasin, où le vendeur est obligatoire"
								: "ce magasin ne sait pas la lire, sa version est plus ancienne que celle du headoffice")
						+ ". Le magasin garde ses vendeurs.")));
	}

	private static String label(Seller s) {
		return "Vendeur " + s.getCode() + (s.getName() == null ? "" : " « " + s.getName().trim() + " »");
	}

	private static List<String> values(Map<String, String> m) {
		List<String> out = new ArrayList<>();
		m.forEach((k, v) -> {
			if (v != null && !v.trim().isEmpty()) {
				out.add(k + " " + v.trim());
			}
		});
		return out;
	}

	private void run(EventCode code, Runnable making) {
		if (!eventLog.stores(code)) {
			return;
		}
		try {
			making.run();
		} catch (RuntimeException e) {
			log.warn("Event log: {} not written ({})", code, e.toString());
		}
	}
}
