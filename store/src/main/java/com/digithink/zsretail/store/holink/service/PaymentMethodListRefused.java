package com.digithink.zsretail.store.holink.service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 3.12.0 (ZEN): a list of payment methods this store cannot apply: nothing of it is, the store goes on with its own. The reason
 * and its details go to the store's page and to the head office:
 * <ul>
 * <li>CODE_OTHER_TYPE {code, storeName, storeType, headOfficeType}: a method of the store with the same code is another kind of
 * method (a type empty: a method added by hand);</li>
 * <li>BEHAVIOUR_USED {code, storeBehaviour, headOfficeBehaviour}: a method already used takes amounts here and scanned tickets
 * there, or the reverse;</li>
 * <li>REQUIRED_METHOD {type}: no active cash, or no active return voucher, in the list;</li>
 * <li>DUPLICATE {code}: twice the same code or type in the list;</li>
 * <li>UNREADABLE {value}: something this version does not know: the store is older than its head office.</li>
 * </ul>
 */
public class PaymentMethodListRefused extends RuntimeException {

	private static final long serialVersionUID = 1L;

	private final String reason;
	private final LinkedHashMap<String, String> details = new LinkedHashMap<>();

	PaymentMethodListRefused(String reason, String message, String... details) {
		super(message);
		this.reason = reason;
		for (int i = 0; i + 1 < details.length; i += 2) {
			this.details.put(details[i], details[i + 1] == null ? "" : details[i + 1]);
		}
	}

	public String getReason() {
		return reason;
	}

	public Map<String, String> getDetails() {
		return details;
	}
}
