package com.digithink.zsretail.core.posaccess;

import java.util.function.Function;

import com.digithink.zsretail.core.dto.PosManagementConfigDTO;

/**
 * 3.6.0, "Gestion" from a POS machine (docs/modules/pos-management-access.md): the three General setup rows of a store
 * (seeded by ZZDataInitializer on a store only, never on a head office) and how each is read. One reading for
 * GET /config (AppConfigAPI) and for the store's POST /pos-access: a row absent or unreadable is its default.
 */
public final class PosManagementSettings {

	/**
	 * The till's "Gestion" button is shown to a cashier too ("true"); anything else, or the row absent: only to a user
	 * whose role is not a cashier role, as the "Admin" button of before.
	 */
	public static final String FOR_CASHIERS = "POS_MANAGEMENT_FOR_CASHIERS";

	/** A badge alone opens the access ("false": the password only; anything else, or the row absent: accepted). */
	public static final String BADGE = "POS_MANAGEMENT_BADGE";

	/** Minutes without activity before a visit gives the POS back; not a positive whole number: 5. */
	public static final String IDLE_MINUTES = "POS_MANAGEMENT_IDLE_MINUTES";

	public static final String FOR_CASHIERS_DEFAULT = "false";
	public static final String BADGE_DEFAULT = "true";
	public static final int DEFAULT_IDLE_MINUTES = 5;

	// general_setup.description is varchar(255): the full text is the page's help
	public static final String FOR_CASHIERS_DESCRIPTION = "If true, the POS \"Gestion\" button is shown to cashiers too:"
			+ " a responsible enters the admin pages from the POS with his own badge or password, the cashier's session"
			+ " stays open. If false, only a user who is not a cashier sees it.";
	public static final String BADGE_DESCRIPTION = "If true, the POS \"Gestion\" access accepts a badge alone; if false,"
			+ " the password only.";
	public static final String IDLE_MINUTES_DESCRIPTION = "Minutes without activity before a visit of the admin pages"
			+ " opened from the POS (\"Gestion\") gives the POS back to its cashier. Not a positive whole number: 5.";

	private PosManagementSettings() {
	}

	/**
	 * The three settings as they apply now.
	 * @param valueOf a General setup row's value by its code (null: the row absent)
	 */
	public static PosManagementConfigDTO read(Function<String, String> valueOf) {
		return new PosManagementConfigDTO(forCashiers(valueOf.apply(FOR_CASHIERS)), badge(valueOf.apply(BADGE)),
				idleMinutes(valueOf.apply(IDLE_MINUTES)));
	}

	/** True only for "true" (any case, spaces around ignored). */
	static boolean forCashiers(String value) {
		return value != null && "true".equalsIgnoreCase(value.trim());
	}

	/** False only for "false" (any case, spaces around ignored): the row absent accepts the badge, as its default. */
	static boolean badge(String value) {
		return value == null || !"false".equalsIgnoreCase(value.trim());
	}

	/** A positive whole number of minutes, else 5. */
	static int idleMinutes(String value) {
		try {
			int minutes = value == null ? DEFAULT_IDLE_MINUTES : Integer.parseInt(value.trim());
			return minutes > 0 ? minutes : DEFAULT_IDLE_MINUTES;
		} catch (NumberFormatException e) {
			return DEFAULT_IDLE_MINUTES;
		}
	}
}
