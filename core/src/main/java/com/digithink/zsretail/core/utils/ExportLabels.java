package com.digithink.zsretail.core.utils;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 3.6.0, conventions step 5, part B4: the labels of the back end's Excel files in the three languages of the front
 * (French, English, Arabic), in one place so every back-end export can use them. The front sends its current
 * language ({@code lang}); an unknown or missing one is French, never an error. A label: {@link #get}; one with
 * values ({0}, {1}...): {@link #format}. An Arabic sheet reads right to left ({@link Lang#rightToLeft}).
 * <p>
 * Used by the convention Relevé and overruns files (B4); the older back-end exports (event log, Journal, cash
 * differences, convention cards) are still French only.
 */
public final class ExportLabels {

	public enum Lang {
		FR, EN, AR;

		public boolean rightToLeft() {
			return this == AR;
		}
	}

	private static final Map<String, String[]> LABELS = new HashMap<>();

	private ExportLabels() {
	}

	/** "fr", "en", "ar", any case, a region allowed ("ar-TN", "en_GB"); anything else (or none): French. */
	public static Lang lang(String code) {
		if (code == null) {
			return Lang.FR;
		}
		String c = code.trim().toLowerCase(Locale.ROOT);
		if (c.startsWith("en")) {
			return Lang.EN;
		}
		if (c.startsWith("ar")) {
			return Lang.AR;
		}
		return Lang.FR;
	}

	public static String get(Lang lang, String key) {
		String[] texts = LABELS.get(key);
		if (texts == null) {
			throw new IllegalArgumentException("No export label " + key);
		}
		return texts[(lang == null ? Lang.FR : lang).ordinal()];
	}

	/** The label with {0}, {1}... replaced by the values, in order. */
	public static String format(Lang lang, String key, Object... values) {
		String text = get(lang, key);
		for (int i = 0; i < values.length; i++) {
			text = text.replace("{" + i + "}", String.valueOf(values[i]));
		}
		return text;
	}

	/** Every key (the tests: each has its three texts). */
	static Map<String, String[]> all() {
		return LABELS;
	}

	private static void put(String key, String fr, String en, String ar) {
		LABELS.put(key, new String[] { fr, en, ar });
	}

	static {
		// ─── Common ──────────────────────────────────────────────────
		put("common.from", "Du", "From", "من");
		put("common.to", "Au", "To", "إلى");
		put("common.month", "Mois", "Month", "الشهر");
		put("common.store", "Magasin", "Store", "المتجر");
		put("common.storeCode", "Code magasin", "Store code", "رمز المتجر");
		put("common.allStores", "Tous les magasins", "Every store", "كل المتاجر");
		put("common.search", "Recherche", "Search", "البحث");
		put("common.none", "—", "—", "—");
		put("common.exportedAt", "Exporté le", "Exported on", "تاريخ التصدير");
		put("common.total", "Total", "Total", "المجموع");
		put("common.yes", "Oui", "Yes", "نعم");
		put("common.no", "Non", "No", "لا");
		put("common.cut", "Fichier limité à {0} lignes : les {0} premières sur {1}. Resserrez les filtres pour avoir le"
				+ " reste.", "File limited to {0} rows: the first {0} of {1}. Narrow the filters to get the rest.",
				"الملف محدود بـ {0} سطر: أول {0} من {1}. ضيّق المرشحات للحصول على الباقي.");
		// ─── Conventions ─────────────────────────────────────────────
		put("convention.convention", "Convention", "Convention", "الاتفاقية");
		put("convention.code", "Code convention", "Convention code", "رمز الاتفاقية");
		put("convention.card", "Carte", "Card", "البطاقة");
		put("convention.holder", "Titulaire", "Holder", "صاحب البطاقة");
		put("convention.uses", "Utilisations", "Uses", "الاستعمالات");
		put("convention.public", "Prix public", "Public price", "السعر العام");
		put("convention.discount", "Remise", "Discount", "الخصم");
		put("convention.paid", "Payé", "Paid", "المدفوع");
		put("convention.withoutFigures", "Tickets sans montants", "Tickets without amounts", "تذاكر بدون مبالغ");
		put("convention.cards", "Cartes : {0}", "Cards: {0}", "البطاقات: {0}");
		put("convention.stores", "Magasins : {0}", "Stores: {0}", "المتاجر: {0}");
		// The Relevé
		put("statement.file", "releve-convention", "convention-statement", "releve-convention");
		put("statement.title", "Relevé de la convention {0} — {1}", "Statement of the convention {0} — {1}",
				"كشف الاتفاقية {0} — {1}");
		put("statement.sheet", "Relevé", "Statement", "الكشف");
		put("statement.ticketsSheet", "Tickets", "Tickets", "التذاكر");
		put("statement.view", "Vue", "View", "العرض");
		put("statement.byCard", "Par carte", "By card", "حسب البطاقة");
		put("statement.byStore", "Par magasin", "By store", "حسب المتجر");
		put("statement.mayChange", "Une période passée peut encore changer : un retour fait plus tard revient à la"
				+ " période de sa vente.", "A past period can still change: a later return goes back to the period of"
				+ " its sale.", "قد تتغيّر فترة سابقة: يعود الإرجاع اللاحق إلى فترة بيعه.");
		put("statement.date", "Date", "Date", "التاريخ");
		put("statement.number", "N° ticket", "Ticket no.", "رقم التذكرة");
		put("statement.cashier", "Caissier", "Cashier", "أمين الصندوق");
		put("statement.use", "Utilisation", "Use", "استعمال");
		put("statement.returns", "Retours", "Returns", "المرتجعات");
		put("statement.returnedPublic", "Prix public retourné", "Public price returned", "السعر العام المُرجع");
		put("statement.returnedPaid", "Payé retourné", "Paid returned", "المدفوع المُرجع");
		put("statement.returnedInFull", "Rendu", "Returned in full", "مُرجع بالكامل");
		put("statement.netPublic", "Prix public net", "Net public price", "السعر العام الصافي");
		put("statement.netDiscount", "Remise nette", "Net discount", "الخصم الصافي");
		put("statement.netPaid", "Payé net", "Net paid", "المدفوع الصافي");
		put("statement.figuresMissing", "Sans montants", "Without amounts", "بدون مبالغ");
		// The overruns
		put("overruns.file", "depassements-conventions", "convention-overruns", "depassements-conventions");
		put("overruns.title", "Dépassements des conventions", "Convention overruns", "تجاوزات الاتفاقيات");
		put("overruns.sheet", "Dépassements", "Overruns", "التجاوزات");
		put("overruns.allConventions", "Toutes les conventions", "Every convention", "كل الاتفاقيات");
		put("overruns.limit", "Limite", "Limit", "الحدّ");
		put("overruns.day", "Jour", "Day", "اليوم");
		put("overruns.max", "Plafond", "Cap", "السقف");
		put("overruns.actual", "Compté", "Counted", "المحسوب");
		put("overruns.over", "Dépassement", "Overrun", "التجاوز");
		put("overruns.stores", "Part de chaque magasin", "Each store's share", "حصة كل متجر");
		put("overruns.USES_PER_DAY", "Utilisations par jour", "Uses per day", "الاستعمالات في اليوم");
		put("overruns.USES_PER_MONTH", "Utilisations par mois", "Uses per month", "الاستعمالات في الشهر");
		put("overruns.AMOUNT_PER_MONTH", "Montant par mois", "Amount per month", "المبلغ في الشهر");
	}
}
