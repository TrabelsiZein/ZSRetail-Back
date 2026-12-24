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
		put("overruns.max", "Autorisé", "Allowed", "المسموح");
		put("overruns.actual", "Compté", "Counted", "المحتسب");
		put("overruns.over", "Dépassement", "Over by", "التجاوز");
		put("overruns.stores", "Part des magasins", "Stores' share", "حصة المتاجر");
		put("overruns.USES_PER_DAY", "Utilisations par jour", "Uses per day", "الاستعمالات في اليوم");
		put("overruns.USES_PER_MONTH", "Utilisations par mois", "Uses per month", "الاستعمالات في الشهر");
		put("overruns.AMOUNT_PER_MONTH", "Montant par mois", "Amount per month", "المبلغ في الشهر");
		// ─── 3.12.0: the discounts per item (the result of a preview) ─
		put("itemDiscount.sheet", "Remises", "Discounts", "التخفيضات");
		put("itemDiscount.title",
				"Remises par article : résultat du contrôle",
				"Discounts per item: result of the check",
				"تخفيضات المواد: نتيجة الفحص");
		put("itemDiscount.file", "Fichier", "File", "الملف");
		put("itemDiscount.fileName", "remises-articles-controle", "item-discounts-check", "remises-articles-controle");
		put("itemDiscount.permanent", "Permanente", "Permanent", "دائم");
		put("itemDiscount.mode", "Mode", "Mode", "الطريقة");
		put("itemDiscount.mode.ADD",
				"Ajouter : les autres articles gardent leur remise",
				"Add: the other items keep their discount",
				"إضافة: تحتفظ بقية المواد بتخفيضها");
		put("itemDiscount.mode.REPLACE",
				"Remplacer : les autres remises s'arrêtent",
				"Replace: the other discounts stop",
				"استبدال: تتوقف بقية التخفيضات");
		put("itemDiscount.notInFile", "Pas dans le fichier", "Not in the file", "غير موجود في الملف");
		put("itemDiscount.status.NEW", "Nouvelle", "New", "جديد");
		put("itemDiscount.status.CHANGED", "Modifiée", "Changed", "معدّل");
		put("itemDiscount.status.UNCHANGED", "Inchangée", "Unchanged", "دون تغيير");
		put("itemDiscount.status.REMOVED", "Enlevée", "Removed", "محذوف");
		put("itemDiscount.status.REFUSED", "Refusée", "Refused", "مرفوض");
		put("itemDiscount.status.REPEATED", "Répétée", "Repeated", "مكرر");
		put("itemDiscount.row", "Ligne", "Row", "السطر");
		put("itemDiscount.reference", "Numéro écrit", "Number written", "الرقم المكتوب");
		put("itemDiscount.code", "Article", "Item", "المادة");
		put("itemDiscount.name", "Désignation", "Name", "التسمية");
		put("itemDiscount.variant", "Variante", "Variant", "المتغير");
		put("itemDiscount.variants", "Nb articles", "Items", "عدد المواد");
		put("itemDiscount.priceMin", "Prix actuel TTC", "Current price incl. VAT", "السعر الحالي مع الضريبة");
		put("itemDiscount.priceMax", "Prix actuel max", "Highest current price", "أعلى سعر حالي");
		put("itemDiscount.oldMin", "Remise actuelle %", "Present discount %", "التخفيض الحالي %");
		put("itemDiscount.oldMax", "Remise actuelle max", "Highest present discount", "أعلى تخفيض حالي");
		put("itemDiscount.newMin", "Nouvelle remise %", "New discount %", "التخفيض الجديد %");
		put("itemDiscount.newMax", "Nouvelle remise max", "Highest new discount", "أعلى تخفيض جديد");
		put("itemDiscount.finalMin", "Prix à payer TTC", "Price to pay incl. VAT", "السعر للدفع مع الضريبة");
		put("itemDiscount.finalMax", "Prix à payer max", "Highest price to pay", "أعلى سعر للدفع");
		put("itemDiscount.status", "Résultat", "Result", "النتيجة");
		put("itemDiscount.reason", "Motif du refus", "Reason of the refusal", "سبب الرفض");
		put("itemDiscount.warnings", "Avertissements", "Warnings", "تنبيهات");
		put("itemDiscount.reason.EMPTY", "Pas de numéro d'article", "No item number", "لا يوجد رقم مادة");
		put("itemDiscount.reason.CHANGED_BY_EXCEL",
				"Numéro changé par Excel : mettez la colonne en texte",
				"Number changed by Excel: format the column as text",
				"رقم غيّره إكسل: اجعل العمود نصًا");
		put("itemDiscount.reason.NOT_FOUND", "Article introuvable", "Item not found", "المادة غير موجودة");
		put("itemDiscount.reason.NOT_AVAILABLE",
				"Article inactif ou pack",
				"Inactive item or pack",
				"مادة غير نشطة أو حزمة");
		put("itemDiscount.reason.NO_VALUE",
				"Ni remise ni nouveau prix. Si la cellule contient une formule, ouvrez le fichier dans Excel, enregistrez-le, puis"
						+ " choisissez-le de nouveau",
				"Neither a discount nor a new price. If the cell holds a formula, open the file in Excel, save it, then choose it"
						+ " again",
				"لا تخفيض ولا سعر جديد. إذا كانت الخلية تحتوي على صيغة، فافتح الملف في إكسل واحفظه ثم اختره من جديد");
		put("itemDiscount.reason.PERCENTAGE_UNREADABLE", "Remise illisible", "Unreadable discount", "تخفيض غير مقروء");
		put("itemDiscount.reason.PERCENTAGE_DOUBTFUL",
				"Remise entre 0 et 1 sans le signe % : à préciser",
				"Discount between 0 and 1 without the % sign: not clear",
				"تخفيض بين 0 و1 دون علامة %: غير واضح");
		put("itemDiscount.reason.PERCENTAGE_OUT_OF_RANGE",
				"La remise doit aller de 0 à moins de 100",
				"The discount must be from 0 to below 100",
				"يجب أن يكون التخفيض من 0 إلى أقل من 100");
		put("itemDiscount.reason.PRICE_UNREADABLE", "Nouveau prix illisible", "Unreadable new price", "سعر جديد غير مقروء");
		put("itemDiscount.reason.PRICE_NOT_ABOVE_ZERO",
				"Le nouveau prix doit être au-dessus de 0",
				"The new price must be above 0",
				"يجب أن يكون السعر الجديد أكبر من 0");
		put("itemDiscount.reason.NO_PRICE",
				"Article sans prix ({code})",
				"Item without a price ({code})",
				"مادة دون سعر ({code})");
		put("itemDiscount.reason.PRICE_NOT_BELOW",
				"Le nouveau prix n'est pas plus bas que le prix actuel ({code} : {currentPrice})",
				"The new price is not below the current price ({code}: {currentPrice})",
				"السعر الجديد ليس أقل من السعر الحالي ({code}: {currentPrice})");
		put("itemDiscount.reason.PRICE_NOT_REACHED",
				"Aucune remise ne donne exactement ce prix ({code})",
				"No discount gives exactly this price ({code})",
				"لا يوجد تخفيض يعطي هذا السعر بالضبط ({code})");
		put("itemDiscount.reason.VALUES_DISAGREE",
				"La remise et le nouveau prix ne donnent pas le même prix ({code} : {percentage} %)",
				"The discount and the new price do not agree ({code}: {percentage} %)",
				"التخفيض والسعر الجديد غير متطابقين ({code}: {percentage} %)");
		put("itemDiscount.reason.DUPLICATE_DIFFERENT",
				"Même article avec une autre valeur, ligne(s) {rows}",
				"Same item with another value, row(s) {rows}",
				"نفس المادة بقيمة أخرى، السطر {rows}");
		put("itemDiscount.warning.HIGH_PERCENTAGE",
				"Remise élevée ({percentage} %)",
				"High discount ({percentage} %)",
				"تخفيض مرتفع ({percentage} %)");
		put("itemDiscount.warning.STILL_DISCOUNTED_BY_NUMBER",
				"Garde la remise de {percentage} % de son numéro d'article {number}",
				"Still has the {percentage} % of its item number {number}",
				"يحتفظ بتخفيض {percentage} % الخاص برقم المادة {number}");
		put("itemDiscount.warning.TAKES_NUMBER_PERCENTAGE",
				"Ligne refusée : l'article prend la remise de son numéro ({percentage} %)",
				"Refused line: the item takes its item number's discount ({percentage} %)",
				"سطر مرفوض: تأخذ المادة تخفيض رقمها ({percentage} %)");
		put("itemDiscount.warning.KEEPS_PRESENT_PERCENTAGE",
				"Ligne refusée : l'article garde sa remise actuelle ({percentage} %)",
				"Refused line: the item keeps its present discount ({percentage} %)",
				"سطر مرفوض: تحتفظ المادة بتخفيضها الحالي ({percentage} %)");
		put("itemDiscount.warning.PERMANENT_LOST",
				"La remise permanente de {percentage} % ne reviendra pas après la date de fin",
				"The permanent discount of {percentage} % will not come back after the end date",
				"لن يعود التخفيض الدائم {percentage} % بعد تاريخ النهاية");
		put("itemDiscount.warning.PLANNED_AFTER",
				"Une remise de {percentage} % est déjà prévue le {startDate} (supprimée : {deleted})",
				"A discount of {percentage} % is already planned on {startDate} (deleted: {deleted})",
				"تخفيض {percentage} % مبرمج في {startDate} (محذوف: {deleted})");
		put("itemDiscount.warning.IN_CLEARANCE",
				"En déstockage dans certains points de vente : le client paie le plus bas des deux prix",
				"In clearance at some points of sale: the customer pays the lower of the two prices",
				"في التصفية في بعض نقاط البيع: يدفع الزبون أقل السعرين");
	}
}
