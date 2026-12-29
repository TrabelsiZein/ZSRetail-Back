package com.digithink.zsretail.core.storesetting;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.eventlog.service.EventLogSettings;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.returns.ReturnSettings;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.core.service.PosCatalogueService;
import com.digithink.zsretail.core.posaccess.PosManagementSettings;
import com.digithink.zsretail.core.service.QuantityPolicy;

import lombok.Getter;

/**
 * 3.12.0 (ZEN), the settings a head office may send to its stores (docs/modules/store-settings.md): the one list, read by the
 * head office (what its page offers, what it accepts) and by a store (what it applies: a code that is not here is never written,
 * whatever the head office sends). Each with the type and the values of its general_setup row, as ZZDataInitializer creates it on
 * a store (StoreSettingCatalogueTest).
 * <p>
 * Never here: the store's own (DEFAULT_LOCATION, PASSENGER_CUSTOMER, RESPONSIBILITY_CENTER), the technical and state rows
 * (ERP_SYNC_*, markers, POS_AMOUNTS_3_DECIMALS) and the four settings of the payment methods' cards
 * (PaymentMethodService.settingCodes()). 3.13.0: the three rules a session locks ({@link #SESSION_RULES}) are sent too: a store
 * with an open session keeps them waiting.
 */
public final class StoreSettingCatalogue {

	private static final int LARGEST = 999_999;
	/** general_setup.valeur. */
	private static final int TEXT_LENGTH = 255;

	/** One setting: its tab on the General setup page, its type, the values it takes. */
	@Getter
	public static final class Setting {
		private final String code;
		/** The tab of the store's page: posBehavior, returns, tillAndClosing, taxStamp, loyalty, stock, eventLog. */
		private final String section;
		private final ConfigType type;
		/** SELECT only. */
		private List<String> options = Collections.emptyList();
		/** NUMBER only; null for the amount of FIXED_OPENING_AMOUNT. */
		private Integer min;
		private Integer max;
		/** NUMBER only: how many decimals. */
		private int decimals;
		/** Whether an empty value means something (no limit, for ever, none). */
		private boolean emptyAllowed;

		private Setting(String section, String code, ConfigType type) {
			this.section = section;
			this.code = code;
			this.type = type;
		}
	}

	/** 3.13.0: the rules of the drawer: never changed in a store while a session is open there, and one needs another. */
	public static final List<String> SESSION_RULES = Collections.unmodifiableList(Arrays.asList(AppConfigAPI.CASH_DRAWER_OWNER,
			AppConfigAPI.CASHIER_CHANGE, AppConfigAPI.CASHIER_CHANGE_COUNT));

	private static final Map<String, Setting> SETTINGS = new LinkedHashMap<>();

	static {
		on("posBehavior", "POS_SHOW_IMAGES", "POS_SHOW_STOCK", PosCatalogueService.HIDE_EMPTY_FAMILIES,
				PosCatalogueService.HIDE_EMPTY_SUB_FAMILIES, AppConfigAPI.POS_CATALOGUE_VISIBLE, AppConfigAPI.POS_GROUP_VARIANTS);

		on("returns", "ENABLE_SIMPLE_RETURN", ReturnSettings.VOUCHER, ReturnSettings.EXCHANGE);
		number("returns", "MAX_DAYS_FOR_RETURN", 0, LARGEST).emptyAllowed = true; // empty: no limit
		on("returns", "BLOCK_RETURN_FOR_PROMOTION");

		number("tillAndClosing", "TILL_GRANT_MAX_MINUTES", 1, LARGEST);
		choice("tillAndClosing", AppConfigAPI.CASHIER_CLOSING_TICKET, "Z,DECLARED");
		choice("tillAndClosing", AppConfigAPI.CASH_COUNT_INPUT, AppConfigAPI.CASH_COUNT_INPUT_OPTIONS);
		choice("tillAndClosing", AppConfigAPI.CASH_DRAWER_OWNER, "CASHIER,POS_MACHINE");
		choice("tillAndClosing", AppConfigAPI.CASHIER_CHANGE, "OFF,WITHOUT_COUNT");
		choice("tillAndClosing", AppConfigAPI.CASHIER_CHANGE_COUNT, "NEVER,OPTIONAL,MANDATORY");
		Setting opening = add("tillAndClosing", AppConfigAPI.FIXED_OPENING_AMOUNT, ConfigType.NUMBER);
		opening.decimals = 3;
		opening.emptyAllowed = true; // none
		on("tillAndClosing", AppConfigAPI.DRAWER_OPEN_BUTTON, AppConfigAPI.PENDING_TICKETS_ENABLED,
				AppConfigAPI.WITHDRAWAL_NOTE_REQUIRED);
		choice("tillAndClosing", AppConfigAPI.WITHDRAWAL_AUTHORISATION_NUMBER, AppConfigAPI.WITHDRAWAL_AUTHORISATION_OPTIONS);
		on("tillAndClosing", AppConfigAPI.VERIFY_PREVIOUS_SESSION_BEFORE_OPENING, "ENABLE_PAYMENT_METHOD_CHANGE",
				PosManagementSettings.FOR_CASHIERS, PosManagementSettings.BADGE);
		number("tillAndClosing", PosManagementSettings.IDLE_MINUTES, 1, 60); // the range of the store's page
		choice("tillAndClosing", SellerSettings.MODE, SellerSettings.MODE_OPTIONS);

		on("taxStamp", "ENABLE_TAX_STAMP");
		number("taxStamp", "TAX_STAMP_VALUE_MILLIMES", 0, LARGEST);
		add("taxStamp", "TAX_STAMP_ERP_ITEM_CODE", ConfigType.STRING).emptyAllowed = true;

		on("loyalty", "LOYALTY_ENABLED", "TOMBOLA_ENABLED");

		on("stock", "ALLOW_NEGATIVE_STOCK", QuantityPolicy.SETTING);

		choice("eventLog", EventLogSettings.STORE_FROM, EventLogSettings.LEVEL_STEP + "," + EventLogSettings.LEVEL_NOTABLE);
		on("eventLog", EventLogSettings.AUTO_CLEANUP);
		for (String months : Arrays.asList(EventLogSettings.KEEP_STEP_MONTHS, EventLogSettings.KEEP_NOTABLE_MONTHS,
				EventLogSettings.KEEP_ALERT_MONTHS)) {
			number("eventLog", months, 1, EventLogSettings.MAX_MONTHS).emptyAllowed = true; // kept for ever
		}
	}

	private StoreSettingCatalogue() {
	}

	private static Setting add(String section, String code, ConfigType type) {
		Setting setting = new Setting(section, code, type);
		SETTINGS.put(code, setting);
		return setting;
	}

	private static void on(String section, String... codes) {
		for (String code : codes) {
			add(section, code, ConfigType.BOOLEAN);
		}
	}

	private static Setting number(String section, String code, int min, int max) {
		Setting setting = add(section, code, ConfigType.NUMBER);
		setting.min = min;
		setting.max = max;
		return setting;
	}

	private static void choice(String section, String code, String options) {
		add(section, code, ConfigType.SELECT).options = Collections.unmodifiableList(Arrays.asList(options.split(",")));
	}

	/** In the order of the store's page. */
	public static Collection<Setting> all() {
		return Collections.unmodifiableCollection(SETTINGS.values());
	}

	public static List<String> codes() {
		return new ArrayList<>(SETTINGS.keySet());
	}

	public static Optional<Setting> find(String code) {
		return Optional.ofNullable(SETTINGS.get(code));
	}

	/**
	 * The value as it is stored, without the spaces around it. {@link StoreSettingRefusal}: UNKNOWN_SETTING for a code that is
	 * not in this list, INVALID_VALUE for a value the setting does not take.
	 */
	public static String checked(String code, String value) {
		Setting setting = find(code).orElseThrow(() -> new StoreSettingRefusal(StoreSettingRefusal.UNKNOWN_SETTING,
				"The setting " + code + " is not one a head office sends to its stores.", "setting", code));
		String text = value == null ? "" : value.trim();
		if (text.isEmpty() ? !setting.emptyAllowed : !takes(setting, text)) {
			throw new StoreSettingRefusal(StoreSettingRefusal.INVALID_VALUE, "The setting " + code + " does not take the value '"
					+ text + "'.", "setting", code).with("value", text);
		}
		return text;
	}

	private static boolean takes(Setting setting, String text) {
		switch (setting.type) {
			case BOOLEAN:
				return "true".equals(text) || "false".equals(text);
			case SELECT:
				return setting.options.contains(text);
			case NUMBER:
				if (setting.decimals > 0) { // an amount above 0, as FixedOpeningAmount reads it
					return text.matches("\\d{1,9}(\\.\\d{1," + setting.decimals + "})?") && new BigDecimal(text).signum() > 0;
				}
				return text.matches("\\d{1,6}") && Integer.parseInt(text) >= setting.min && Integer.parseInt(text) <= setting.max;
			default:
				return text.length() <= TEXT_LENGTH;
		}
	}

	/** Whether two values of a setting say the same thing: "10" and "010", "true" and " True", nothing and an empty text. */
	public static boolean same(String code, String one, String other) {
		String a = one == null ? "" : one.trim();
		String b = other == null ? "" : other.trim();
		if (a.equals(b)) {
			return true;
		}
		ConfigType type = find(code).map(Setting::getType).orElse(ConfigType.STRING);
		if (type == ConfigType.BOOLEAN) {
			return a.equalsIgnoreCase(b);
		}
		if (type == ConfigType.NUMBER) {
			try {
				return new BigDecimal(a).compareTo(new BigDecimal(b)) == 0;
			} catch (NumberFormatException e) {
				return false;
			}
		}
		return false;
	}
}
