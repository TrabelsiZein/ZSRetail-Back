package com.digithink.zsretail.store.holink.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Method;

/**
 * 3.12.0 (ZEN), after the review: what a list of the head office replaced on this store, before and after: the codes, the
 * names, the methods switched off or on, "send to the ERP", the loyalty points, the order, the behaviour, the four settings, the
 * accepted tickets by their number. Filled by {@link PaymentMethodListWriter} while it writes; read by
 * {@link PaymentMethodsDownHandler} for one event of the "Journal des événements" (French, as every event) and one line of the
 * log (English). A list that changes nothing has no trace.
 */
public final class PaymentMethodListTrace {

	/** A value that changed: what it is in English and in French. */
	enum Field {
		CODE("code", "code"), NAME("name", "nom"), ACTIVE("active", "actif"), SEND_TO_ERP("send to ERP", "envoi à l'ERP"),
		LOYALTY_POINTS("gives loyalty points", "donne des points fidélité"), ORDER("order", "ordre"),
		BEHAVIOUR("behaviour", "comportement");

		private final String english;
		private final String french;

		Field(String english, String french) {
			this.english = english;
			this.french = french;
		}
	}

	/** The names General setup gives the four settings (front: admin.generalSetupManagement.fields). */
	private static final Map<String, String> SETTINGS = new LinkedHashMap<>();
	static {
		SETTINGS.put("PLAFOND_ESPECE", "Plafond espèce");
		SETTINGS.put("AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE", "Ajouter automatiquement l'espèce au paiement");
		SETTINGS.put("ENABLE_CASH_DISCREPANCY_CHECK", "Vérification d'écart de caisse à la fermeture");
		SETTINGS.put("RETURN_VOUCHER_VALIDITY_DAYS", "Validité du bon de retour (jours)");
	}

	private final List<String> english = new ArrayList<>();
	private final List<String> french = new ArrayList<>();

	/** A method of this store that the list does not have. */
	void switchedOff(String code, String name) {
		english.add(method(code, name) + ": switched off, not in the head office's list");
		french.add(method(code, name) + " : désactivé, absent de la liste du siège");
	}

	/** A method of the list this store did not have. */
	void created(Method method) {
		String state = method.isActive() ? "" : ", off";
		english.add(method(method.getCode(), method.getName()) + ": created" + state);
		french.add(method(method.getCode(), method.getName()) + " : créé" + (method.isActive() ? "" : ", désactivé"));
	}

	/**
	 * A method of this store as it was ({@code before}, with its code of before) and as the list makes it: each value named in
	 * {@link Field} that differs, and "other details" once when only the rest does (the title number, the due date...).
	 */
	void changed(Method before, Method after) {
		List<String> en = new ArrayList<>();
		List<String> fr = new ArrayList<>();
		value(en, fr, Field.CODE, before.getCode(), after.getCode());
		value(en, fr, Field.NAME, before.getName(), after.getName());
		value(en, fr, Field.ACTIVE, before.isActive(), after.isActive());
		value(en, fr, Field.SEND_TO_ERP, before.isSendToErp(), after.isSendToErp());
		value(en, fr, Field.LOYALTY_POINTS, before.isGivesLoyaltyPoints(), after.isGivesLoyaltyPoints());
		value(en, fr, Field.ORDER, before.getDisplayOrder(), after.getDisplayOrder());
		value(en, fr, Field.BEHAVIOUR, before.getBehaviour(), after.getBehaviour());
		if (en.isEmpty()) {
			en.add("other details changed");
			fr.add("autres réglages modifiés");
		}
		english.add(method(before.getCode(), before.getName()) + ": " + String.join(", ", en));
		french.add(method(before.getCode(), before.getName()) + " : " + String.join(", ", fr));
	}

	/** The accepted tickets, by their number: written (new or changed), switched off (they paid a sale), deleted (never used). */
	void tickets(int written, int off, int deleted) {
		if (written + off + deleted == 0) {
			return;
		}
		english.add("accepted tickets: " + written + " written, " + off + " switched off, " + deleted + " deleted");
		french.add("tickets acceptés : " + written + " enregistré(s), " + off + " désactivé(s), " + deleted + " supprimé(s)");
	}

	void setting(String code, String before, String after) {
		english.add(code + ": " + text(before) + " -> " + text(after));
		french.add(SETTINGS.getOrDefault(code, code) + " : " + text(before) + " → " + text(after));
	}

	void conventions(int followed) {
		if (followed > 0) {
			english.add(followed + " convention(s) follow the new codes");
			french.add(followed + " convention(s) suivent les nouveaux codes");
		}
	}

	private static void value(List<String> en, List<String> fr, Field field, Object before, Object after) {
		if (!Objects.equals(before, after)) {
			en.add(field.english + " " + text(before) + " -> " + text(after));
			fr.add(field.french + " " + french(before) + " → " + french(after));
		}
	}

	private static String method(String code, String name) {
		return code + (name == null || name.equals(code) ? "" : " (" + name + ")");
	}

	private static String text(Object value) {
		return value == null || "".equals(value) ? "(empty)" : String.valueOf(value);
	}

	private static String french(Object value) {
		if (value instanceof Boolean) {
			return (Boolean) value ? "oui" : "non";
		}
		return value == null || "".equals(value) ? "(vide)" : String.valueOf(value);
	}

	public boolean isEmpty() {
		return english.isEmpty();
	}

	/** The lines of the log, in English. */
	public List<String> english() {
		return new ArrayList<>(english);
	}

	/** The lines of the event, in French. */
	public List<String> french() {
		return french.stream().map(line -> line.replace("(empty)", "(vide)")).collect(Collectors.toList());
	}
}
