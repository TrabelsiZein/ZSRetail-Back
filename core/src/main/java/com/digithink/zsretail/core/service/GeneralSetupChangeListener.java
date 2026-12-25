package com.digithink.zsretail.core.service;

/**
 * 3.4.0, event log step 8: told when an administrator changed a General setup row (GeneralSetupService.updateFromAdmin,
 * after the save, the value different), inside the save's transaction. Used by EventLogSettingsChange (the event and the
 * settings read again). A listener that throws refuses the save.
 */
public interface GeneralSetupChangeListener {

	void changed(String code, String oldValue, String newValue);

	/** 3.12.0 (ZEN): the same, the value sent by the head office (GeneralSetupService.updateFromHeadOffice): the same work. */
	default void changedByHeadOffice(String code, String oldValue, String newValue) {
		changed(code, oldValue, newValue);
	}

	/**
	 * 3.12.0: an administrator is about to save this row, inside the save's transaction and before anything is written:
	 * for a lock that must come first (HoPaymentMethods). Called also when the value turns out to be the same.
	 */
	default void changing(String code) {
	}
}
