package com.digithink.zsretail.core.loyaltyimport;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 3.7.0, loyalty members step 2b: the texts of the import (fr, en, ar): each refusal and warning of a line, each
 * refusal of a whole import, the levels and the columns. The API sends the code with its values (the front may say it
 * itself) and this text in the language asked; the report file is written with them. A value is put in its place:
 * {card}, {max}...
 */
public final class LoyaltyImportTexts {

	public static final String REFUSED = "REFUSED";
	public static final String WARNING = "WARNING";

	// a line's refusals (a mandatory field)
	public static final String CARD_REQUIRED = "LOYALTY_IMPORT_CARD_REQUIRED";
	public static final String CARD_CHANGED_BY_EXCEL = "LOYALTY_IMPORT_CARD_CHANGED_BY_EXCEL";
	public static final String LAST_NAME_REQUIRED = "LOYALTY_IMPORT_LAST_NAME_REQUIRED";
	public static final String LAST_NAME_TOO_LONG = "LOYALTY_IMPORT_LAST_NAME_TOO_LONG";
	public static final String FIRST_NAME_REQUIRED = "LOYALTY_IMPORT_FIRST_NAME_REQUIRED";
	public static final String FIRST_NAME_TOO_LONG = "LOYALTY_IMPORT_FIRST_NAME_TOO_LONG";
	public static final String PHONE_REQUIRED = "LOYALTY_IMPORT_PHONE_REQUIRED";
	public static final String PHONE_INVALID = "LOYALTY_IMPORT_PHONE_INVALID";
	public static final String PHONE_TAKEN = "LOYALTY_IMPORT_PHONE_TAKEN";
	public static final String PHONE_DUPLICATE = "LOYALTY_IMPORT_PHONE_DUPLICATE";
	public static final String BALANCE_REQUIRED = "LOYALTY_IMPORT_BALANCE_REQUIRED";
	public static final String BALANCE_INVALID = "LOYALTY_IMPORT_BALANCE_INVALID";
	public static final String ALREADY_IMPORTED = "LOYALTY_IMPORT_ALREADY_IMPORTED";
	// a line's warnings (an optional field left empty)
	public static final String EMAIL_INVALID = "LOYALTY_IMPORT_EMAIL_INVALID";
	public static final String EMAIL_TOO_LONG = "LOYALTY_IMPORT_EMAIL_TOO_LONG";
	public static final String BIRTH_DATE_INVALID = "LOYALTY_IMPORT_BIRTH_DATE_INVALID";
	public static final String BIRTH_DATE_FUTURE = "LOYALTY_IMPORT_BIRTH_DATE_FUTURE";
	public static final String ENROLLED_AT_INVALID = "LOYALTY_IMPORT_ENROLLED_AT_INVALID";
	public static final String ENROLLED_AT_FUTURE = "LOYALTY_IMPORT_ENROLLED_AT_FUTURE";
	public static final String CONVERTED_INVALID = "LOYALTY_IMPORT_CONVERTED_INVALID";

	private static final Map<String, String[]> TEXTS = new HashMap<>();
	private static final List<String> LANGUAGES = Arrays.asList("fr", "en", "ar");

	private static void put(String code, String fr, String en, String ar) {
		TEXTS.put(code, new String[] { fr, en, ar });
	}

	static {
		put(REFUSED, "Refusée", "Refused", "مرفوض");
		put(WARNING, "Avertissement", "Warning", "تنبيه");
		// the columns, in the file's order (their French names are the header itself)
		put("COLUMN_1", LoyaltyImportFile.HEADER.get(0), "Card number", "رقم البطاقة");
		put("COLUMN_2", LoyaltyImportFile.HEADER.get(1), "Last name", "اللقب");
		put("COLUMN_3", LoyaltyImportFile.HEADER.get(2), "First name", "الاسم");
		put("COLUMN_4", LoyaltyImportFile.HEADER.get(3), "Phone", "الهاتف");
		put("COLUMN_5", LoyaltyImportFile.HEADER.get(4), "Email", "البريد الإلكتروني");
		put("COLUMN_6", LoyaltyImportFile.HEADER.get(5), "Birth date", "تاريخ الميلاد");
		put("COLUMN_7", LoyaltyImportFile.HEADER.get(6), "Enrolment date", "تاريخ الانخراط");
		put("COLUMN_8", LoyaltyImportFile.HEADER.get(7), "Points balance", "رصيد النقاط");
		put("COLUMN_9", LoyaltyImportFile.HEADER.get(8), "Already converted points", "سبق تحويل النقاط");
		// the report's headings
		put("REPORT_ROW", "Ligne", "Row", "السطر");
		put("REPORT_LEVEL", "Niveau", "Level", "المستوى");
		put("REPORT_CARD", "Numéro de carte", "Card number", "رقم البطاقة");
		put("REPORT_COLUMN", "Colonne", "Column", "العمود");
		put("REPORT_REASON", "Raison", "Reason", "السبب");
		put("REPORT_SHEET", "Lignes", "Lines", "الأسطر");
		put("REPORT_SUMMARY", "Résumé", "Summary", "ملخص");
		put("REPORT_FILE", "Fichier", "File", "الملف");
		put("REPORT_RUN", "Import n°", "Import no.", "رقم الاستيراد");
		put("REPORT_DRY_RUN", "Simulation (rien n'a été enregistré)", "Dry run (nothing was saved)",
				"محاكاة (لم يُحفظ أي شيء)");
		put("REPORT_STATUS", "Statut", "Status", "الحالة");
		put("REPORT_BY", "Par", "By", "بواسطة");
		put("REPORT_STARTED", "Début", "Started", "البداية");
		put("REPORT_ENDED", "Fin", "Ended", "النهاية");
		put("REPORT_READ", "Lignes lues", "Lines read", "الأسطر المقروءة");
		put("REPORT_IMPORTED", "Adhérents importés", "Members imported", "الأعضاء المستوردون");
		put("REPORT_TO_IMPORT", "Adhérents à importer", "Members to import", "الأعضاء الذين سيتم استيرادهم");
		put("REPORT_REFUSED", "Lignes refusées", "Lines refused", "الأسطر المرفوضة");
		put("REPORT_WARNINGS", "Lignes avec avertissement", "Lines with a warning", "الأسطر التي بها تنبيه");
		put("REPORT_FUNCTION", "Fonction", "Function", "الوظيفة");

		// a line refused
		put(CARD_REQUIRED, "Le numéro de carte est obligatoire.", "The card number is required.", "رقم البطاقة إلزامي.");
		put(CARD_CHANGED_BY_EXCEL, "Le numéro de carte {card} a plus de 15 chiffres dans une cellule nombre : Excel en a"
				+ " déjà changé les derniers. Mettez la colonne au format texte et saisissez-le de nouveau.",
				"The card number {card} has more than 15 digits in a number cell: Excel has already changed its last ones."
						+ " Format the column as text and type it again.",
				"رقم البطاقة {card} يحتوي على أكثر من 15 رقمًا في خلية رقمية: غيّر Excel أرقامه الأخيرة. اجعل العمود"
						+ " بتنسيق نص وأعد كتابته.");
		put(LAST_NAME_REQUIRED, "Le nom est obligatoire.", "The last name is required.", "اللقب إلزامي.");
		put(LAST_NAME_TOO_LONG, "Le nom compte plus de {max} caractères.", "The last name has more than {max}"
				+ " characters.", "اللقب يتجاوز {max} حرفًا.");
		put(FIRST_NAME_REQUIRED, "Le prénom est obligatoire.", "The first name is required.", "الاسم إلزامي.");
		put(FIRST_NAME_TOO_LONG, "Le prénom compte plus de {max} caractères.", "The first name has more than {max}"
				+ " characters.", "الاسم يتجاوز {max} حرفًا.");
		put(PHONE_REQUIRED, "Le téléphone est obligatoire.", "The phone is required.", "الهاتف إلزامي.");
		put(PHONE_INVALID, "Le téléphone « {value} » n'a pas 8 chiffres.", "The phone “{value}” does not have 8 digits.",
				"الهاتف «{value}» لا يتكون من 8 أرقام.");
		put(PHONE_TAKEN, "Le téléphone {phone} est déjà celui de la carte {card}.", "The phone {phone} is already card"
				+ " {card}'s.", "الهاتف {phone} مستخدم بالفعل من طرف البطاقة {card}.");
		put(PHONE_DUPLICATE, "Le téléphone {phone} figure déjà à la ligne {firstRow} du fichier.", "The phone {phone}"
				+ " is already on row {firstRow} of the file.", "الهاتف {phone} موجود بالفعل في السطر {firstRow} من الملف.");
		put(BALANCE_REQUIRED, "Le solde de points est obligatoire (0 s'il n'y en a pas).", "The points balance is"
				+ " required (0 when none).", "رصيد النقاط إلزامي (0 إن لم يوجد).");
		put(BALANCE_INVALID, "Le solde « {value} » n'est pas un nombre entier de 0 ou plus.", "The balance “{value}” is"
				+ " not a whole number of 0 or more.", "الرصيد «{value}» ليس عددًا صحيحًا يساوي 0 أو أكثر.");
		put(ALREADY_IMPORTED, "La carte {card} a déjà été importée (import n° {run} du {date}).", "The card {card} was"
				+ " already imported (import no. {run} of {date}).", "البطاقة {card} مستوردة بالفعل (الاستيراد رقم {run}"
						+ " بتاريخ {date}).");
		// a line's warnings
		put(EMAIL_INVALID, "L'email « {value} » est mal formé : laissé vide.", "The email “{value}” is badly formed:"
				+ " left empty.", "البريد الإلكتروني «{value}» غير صحيح: تُرك فارغًا.");
		put(EMAIL_TOO_LONG, "L'email compte plus de {max} caractères : laissé vide.", "The email has more than {max}"
				+ " characters: left empty.", "البريد الإلكتروني يتجاوز {max} حرفًا: تُرك فارغًا.");
		put(BIRTH_DATE_INVALID, "La date de naissance « {value} » n'est pas une date JJ/MM/AAAA : laissée vide.",
				"The birth date “{value}” is not a DD/MM/YYYY date: left empty.",
				"تاريخ الميلاد «{value}» ليس تاريخًا بصيغة يي/شش/سسسس: تُرك فارغًا.");
		put(BIRTH_DATE_FUTURE, "La date de naissance {value} est dans le futur : laissée vide.", "The birth date {value}"
				+ " is in the future: left empty.", "تاريخ الميلاد {value} في المستقبل: تُرك فارغًا.");
		put(ENROLLED_AT_INVALID, "La date d'adhésion « {value} » n'est pas une date JJ/MM/AAAA : date du jour.",
				"The enrolment date “{value}” is not a DD/MM/YYYY date: today's date used.",
				"تاريخ الانخراط «{value}» ليس تاريخًا بصيغة يي/شش/سسسس: استُعمل تاريخ اليوم.");
		put(ENROLLED_AT_FUTURE, "La date d'adhésion {value} est dans le futur : date du jour.", "The enrolment date"
				+ " {value} is in the future: today's date used.", "تاريخ الانخراط {value} في المستقبل: استُعمل تاريخ اليوم.");
		put(CONVERTED_INVALID, "« {value} » n'est ni Oui ni Non : lu Non.", "“{value}” is neither Oui nor Non: read"
				+ " Non.", "«{value}» ليست Oui ولا Non: قُرئت Non.");
		// the card check (LoyaltyCardCheck, the same codes as the member form)
		put("LOYALTY_CARD_TOO_LONG", "Le numéro de carte compte plus de {max} caractères.", "The card number has more"
				+ " than {max} characters.", "رقم البطاقة يتجاوز {max} حرفًا.");
		put("LOYALTY_CARD_INVALID", "Le numéro de carte « {card} » contient un espace ou un caractère invisible.",
				"The card number “{card}” holds a space or an invisible character.",
				"رقم البطاقة «{card}» يحتوي على فراغ أو حرف غير مرئي.");
		put("LOYALTY_CARD_LOYALTY_RANGE", "Le numéro {card} commence par LYL- : réservé à la numérotation automatique.",
				"The number {card} starts with LYL-: kept for automatic numbering.",
				"الرقم {card} يبدأ بـ LYL-: محجوز للترقيم التلقائي.");
		put("LOYALTY_CARD_SELLER_RANGE", "Le numéro {card} commence par VND- : réservé aux cartes vendeur.",
				"The number {card} starts with VND-: kept for seller cards.", "الرقم {card} يبدأ بـ VND-: محجوز لبطاقات البائعين.");
		put("LOYALTY_CARD_DUPLICATE", "Le numéro de carte {card} figure plus haut dans le fichier.", "The card number"
				+ " {card} is higher up in the file.", "رقم البطاقة {card} موجود في سطر سابق من الملف.");
		put("LOYALTY_CARD_TAKEN", "Le numéro {card} est déjà la carte d'un membre fidélité.", "The number {card} is"
				+ " already a loyalty member's card.", "الرقم {card} هو بالفعل بطاقة عضو في برنامج الولاء.");
		put("LOYALTY_CARD_MERGED", "Le numéro {card} est déjà une carte fusionnée dans celle d'un autre membre.",
				"The number {card} is already a card merged into another member's card.",
				"الرقم {card} هو بالفعل بطاقة مدمجة في بطاقة عضو آخر.");
		put("LOYALTY_CARD_CONVENTION", "Le numéro {card} est déjà une carte de convention.", "The number {card} is"
				+ " already a convention card.", "الرقم {card} هو بالفعل بطاقة اتفاقية.");
		put("LOYALTY_CARD_ITEM_CODE", "Le numéro {card} est déjà un code article.", "The number {card} is already an"
				+ " item code.", "الرقم {card} هو بالفعل رمز صنف.");
		put("LOYALTY_CARD_BARCODE", "Le numéro {card} est déjà un code-barres d'article.", "The number {card} is"
				+ " already an item barcode.", "الرقم {card} هو بالفعل رمز شريطي لصنف.");
		put("LOYALTY_CARD_BADGE", "Le numéro {card} est déjà le badge d'un utilisateur.", "The number {card} is"
				+ " already a user's badge.", "الرقم {card} هو بالفعل شارة مستخدم.");
		// a whole import refused
		put(LoyaltyImportException.EMPTY, "Le fichier est vide.", "The file is empty.", "الملف فارغ.");
		put(LoyaltyImportException.NOT_XLSX, "Le fichier n'est pas un classeur Excel .xlsx.", "The file is not an"
				+ " Excel .xlsx workbook.", "الملف ليس مصنف Excel بصيغة ‎.xlsx.");
		put(LoyaltyImportException.NO_SHEET, "Le classeur n'a pas de feuille « {sheet} ».", "The workbook has no sheet"
				+ " “{sheet}”.", "المصنف لا يحتوي على ورقة «{sheet}».");
		put(LoyaltyImportException.HEADER, "En-tête incorrect, colonne {column} : « {expected} » attendu, « {found} »"
				+ " trouvé. L'en-tête doit être celui du modèle, dans le même ordre.", "Wrong header, column {column}:"
						+ " “{expected}” expected, “{found}” found. The header must be the template's, in the same order.",
				"رأس الجدول غير صحيح، العمود {column}: المتوقع «{expected}»، الموجود «{found}». يجب أن يكون رأس الجدول"
						+ " مطابقًا للنموذج وبنفس الترتيب.");
		put(LoyaltyImportException.TOO_BIG, "Le fichier dépasse {maxMb} Mo : découpez-le en plusieurs fichiers.",
				"The file is over {maxMb} MB: split it into several files.", "الملف يتجاوز {maxMb} ميغابايت: قسّمه إلى عدة ملفات.");
		put(LoyaltyImportException.TOO_MANY_ROWS, "Le fichier dépasse {max} lignes : découpez-le en plusieurs fichiers.",
				"The file has more than {max} lines: split it into several files.",
				"الملف يتجاوز {max} سطر: قسّمه إلى عدة ملفات.");
		put(LoyaltyImportException.BUSY, "Un import d'adhérents est déjà en cours (n° {run}) : attendez sa fin.",
				"A members import is already running (no. {run}): wait for it to end.",
				"استيراد للأعضاء قيد التنفيذ بالفعل (رقم {run}): انتظر انتهاءه.");
		put(LoyaltyImportException.FUNCTION_REQUIRED, "Choisissez la fonction des adhérents importés.", "Choose the"
				+ " function of the imported members.", "اختر وظيفة الأعضاء المستوردين.");
		put(LoyaltyImportException.FUNCTION_UNKNOWN, "La fonction choisie n'existe pas ou n'est plus active.",
				"The chosen function does not exist or is no longer active.", "الوظيفة المختارة غير موجودة أو لم تعد نشطة.");
		put(LoyaltyImportException.FORBIDDEN, "Il vous manque le droit « {permission} » pour importer des adhérents.",
				"You lack the right “{permission}” to import members.", "ينقصك الحق «{permission}» لاستيراد الأعضاء.");
		put(LoyaltyImportException.RUN_NOT_FOUND, "Import n° {run} introuvable.", "Import no. {run} not found.",
				"الاستيراد رقم {run} غير موجود.");
		put(LoyaltyImportException.FAILED, "L'import s'est arrêté sur une erreur ({detail}) : les adhérents déjà"
				+ " enregistrés le restent, relancez le même fichier pour la suite.", "The import stopped on an error"
						+ " ({detail}): the members already saved stay, run the same file again for the rest.",
				"توقف الاستيراد بسبب خطأ ({detail}): الأعضاء المحفوظون يبقون، أعد تشغيل الملف نفسه للباقي.");
		put("LOYALTY_IMPORT_INTERRUPTED", "L'import a été interrompu (arrêt du serveur) : relancez le même fichier, les"
				+ " lignes déjà importées seront refusées.", "The import was interrupted (server stopped): run the same"
						+ " file again, the lines already imported will be refused.",
				"انقطع الاستيراد (توقف الخادم): أعد تشغيل الملف نفسه، وستُرفض الأسطر المستوردة سابقًا.");
	}

	private LoyaltyImportTexts() {
	}

	/** fr (default), en or ar. */
	public static String language(String lang) {
		String l = lang == null ? "" : lang.trim().toLowerCase();
		if (l.length() > 2) {
			l = l.substring(0, 2);
		}
		return LANGUAGES.contains(l) ? l : "fr";
	}

	/** The code's text in that language, its values in their places; an unknown code: the code itself. */
	public static String text(String lang, String code, Map<String, ?> params) {
		String[] texts = TEXTS.get(code);
		if (texts == null) {
			return code;
		}
		String text = texts[LANGUAGES.indexOf(language(lang))];
		for (Map.Entry<String, ?> p : (params == null ? Collections.<String, Object>emptyMap() : params).entrySet()) {
			text = text.replace("{" + p.getKey() + "}", String.valueOf(p.getValue()));
		}
		return text;
	}

	public static String text(String lang, String code) {
		return text(lang, code, null);
	}

	/** The name of a column (1 to 9) in that language. */
	public static String column(String lang, int column) {
		return text(lang, "COLUMN_" + column);
	}

	/** Every code that has a text (the tests: each in the three languages). */
	static Map<String, String[]> all() {
		return Collections.unmodifiableMap(TEXTS);
	}
}
