package com.digithink.zsretail.headoffice.itemdiscount;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.service.ConventionCardExcel;
import com.digithink.zsretail.core.model.ItemDiscount;

/**
 * 3.12.0 (ZEN): the .xlsx file of the discounts per item, no Spring, no database (docs/modules/pricing.md, "The import of the
 * discounts per item"). Its first sheet; the first row with content is the header, its columns found by name in French or
 * English, the others ignored: the item number, and at least one of the percentage and the new price with VAT. A row empty in
 * these columns is skipped.
 * <p>
 * Refused whole: ITEM_DISCOUNT_FILE_EMPTY, _TOO_BIG (maxKb), _NOT_XLSX, _NO_HEADER (expected), _TOO_MANY_ROWS (max).
 */
public final class ItemDiscountFile {

	public static final int MAX_ROWS = 20_000;
	public static final int MAX_BYTES = 5 * 1024 * 1024;

	private static final List<String> HEADER_FR = Arrays.asList("Numéro d'article", "Remise %", "Nouveau prix TTC");
	private static final List<String> HEADER_EN = Arrays.asList("Item number", "Discount %", "New price incl. VAT");

	/** The names recognised, as ConventionCardExcel.normalised gives them ("Remise %" is "remise"). */
	private static final Set<String> NUMBER = names("numero d article", "numero article", "n d article", "n article",
			"no article", "numero", "article", "code article", "code", "code barres", "code a barres", "reference",
			"item number", "item no", "item", "item code", "barcode", "number");
	private static final Set<String> PERCENTAGE = names("remise", "remise en", "pourcentage", "pourcentage de remise",
			"taux de remise", "discount", "discount percent", "discount percentage", "percentage");
	private static final Set<String> NEW_PRICE = names("nouveau prix ttc", "nouveau prix", "new price incl vat",
			"new price including vat", "new price with vat", "new price vat included", "new price");

	/** "1,23E+15": a long number a spreadsheet saved as it showed it. */
	private static final Pattern SCIENTIFIC = Pattern.compile("\\d([.,]\\d+)?E\\+\\d+", Pattern.CASE_INSENSITIVE);
	private static final Pattern DECIMAL = Pattern.compile("[+-]?\\d+([.,]\\d+)?");
	/** What a number format shows as it is ("%" in quotes or after a backslash): not a percentage format. */
	private static final Pattern LITERAL = Pattern.compile("\"[^\"]*\"|\\\\.");
	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private ItemDiscountFile() {
	}

	/** One line: what was read, and why its percentage or its price is refused when they cannot be used. */
	static final class Line {
		/** As Excel shows it; null: no file (one item set by hand). */
		final Integer row;
		final String number;
		/** Excel changed the number: more than 15 digits in a number cell, or saved as 1.2E+15. */
		final boolean changedByExcel;
		/** 8 decimals; 0: remove the discount; null: not given. */
		final BigDecimal percentage;
		/** With VAT, to the millime; null: not given. */
		final BigDecimal newPrice;
		/** Why the values are refused; null: they are usable. */
		final String reason;

		Line(Integer row, String number, boolean changedByExcel, Value percentage, Value newPrice) {
			this.row = row;
			this.number = number;
			this.changedByExcel = changedByExcel;
			this.percentage = percentage.value;
			this.newPrice = newPrice.value;
			this.reason = percentage.reason != null ? percentage.reason : newPrice.reason != null ? newPrice.reason
					: percentage.value == null && newPrice.value == null ? "NO_VALUE" : null;
		}
	}

	/** A value read, or why it is refused; neither: nothing written. */
	static final class Value {
		static final Value NONE = new Value(null, null);
		final BigDecimal value;
		final String reason;

		private Value(BigDecimal value, String reason) {
			this.value = value;
			this.reason = reason;
		}

		static Value refused(String reason) {
			return new Value(null, reason);
		}

		/** A percentage: 0 (remove) or more, below 100, 8 decimals kept. */
		static Value percentage(BigDecimal read) {
			BigDecimal kept = read.setScale(ItemDiscount.DECIMALS, RoundingMode.HALF_UP);
			boolean lost = read.signum() != 0 && kept.signum() == 0; // too small for the 8 decimals: it would remove
			return read.signum() < 0 || kept.compareTo(HUNDRED) >= 0 || lost ? refused("PERCENTAGE_OUT_OF_RANGE")
					: new Value(kept, null);
		}

		/** A new price with VAT, to the millime. */
		static Value price(BigDecimal read) {
			BigDecimal kept = read.setScale(3, RoundingMode.HALF_UP);
			return kept.signum() <= 0 ? refused("PRICE_NOT_ABOVE_ZERO") : new Value(kept, null);
		}
	}

	// ─── Reading ─────────────────────────────────────────────────────

	static List<Line> read(byte[] bytes) {
		if (bytes == null || bytes.length == 0) {
			throw ConventionException.refused("ITEM_DISCOUNT_FILE_EMPTY", "The file is empty.");
		}
		if (bytes.length > MAX_BYTES) {
			throw ConventionException.refused("ITEM_DISCOUNT_FILE_TOO_BIG", "The file is over " + MAX_BYTES / 1024 + " KB.",
					"maxKb", MAX_BYTES / 1024);
		}
		Workbook workbook;
		try {
			workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes));
		} catch (IOException | RuntimeException notXlsx) {
			throw ConventionException.refused("ITEM_DISCOUNT_FILE_NOT_XLSX", "The file is not an Excel .xlsx file.");
		}
		try (Workbook opened = workbook) {
			return lines(opened.getNumberOfSheets() == 0 ? null : opened.getSheetAt(0));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static List<Line> lines(Sheet sheet) {
		List<Line> lines = new ArrayList<>();
		int[] columns = null; // number, percentage, new price (-1: absent)
		for (int r = sheet == null ? 0 : sheet.getFirstRowNum(); sheet != null && r <= sheet.getLastRowNum(); r++) {
			Row row = sheet.getRow(r);
			if (row == null || ConventionCardExcel.empty(row)) {
				continue;
			}
			if (columns == null) {
				columns = header(row);
				continue;
			}
			Cell number = row.getCell(columns[0]);
			String text = ConventionCardExcel.cellText(number);
			Cell percentage = columns[1] < 0 ? null : row.getCell(columns[1]);
			Cell price = columns[2] < 0 ? null : row.getCell(columns[2]);
			if (text.isEmpty() && ConventionCardExcel.cellText(percentage).isEmpty()
					&& ConventionCardExcel.cellText(price).isEmpty()) {
				continue;
			}
			if (lines.size() >= MAX_ROWS) {
				throw ConventionException.refused("ITEM_DISCOUNT_FILE_TOO_MANY_ROWS", "The file has more than " + MAX_ROWS
						+ " lines: split it.", "max", MAX_ROWS);
			}
			lines.add(new Line(r + 1, text, ConventionCardExcel.tooLongForExcel(number) || SCIENTIFIC.matcher(text).matches(),
					percentage(percentage), price(price)));
		}
		if (lines.isEmpty()) { // nothing at all, or the header only
			throw ConventionException.refused("ITEM_DISCOUNT_FILE_EMPTY", "The file has no item line.");
		}
		return lines;
	}

	private static int[] header(Row row) {
		int[] columns = { -1, -1, -1 };
		for (Cell cell : row) {
			String name = ConventionCardExcel.normalised(ConventionCardExcel.cellText(cell));
			int which = NUMBER.contains(name) ? 0 : PERCENTAGE.contains(name) ? 1 : NEW_PRICE.contains(name) ? 2 : -1;
			if (which >= 0 && columns[which] < 0) {
				columns[which] = cell.getColumnIndex();
			}
		}
		if (columns[0] < 0 || columns[1] < 0 && columns[2] < 0) {
			throw ConventionException.refused("ITEM_DISCOUNT_FILE_NO_HEADER", "The first line of the file is not a header with"
					+ " a column \"" + HEADER_FR.get(0) + "\" and \"" + HEADER_FR.get(1) + "\" or \"" + HEADER_FR.get(2)
					+ "\": start from the template.", "expected", String.join(", ", HEADER_FR));
		}
		return columns;
	}

	/** 20, "20 %", "20,5", a cell of a percentage format (0.2 shown 20 %). A plain number between 0 and 1 is doubtful. */
	static Value percentage(Cell cell) {
		String text = compact(cell);
		if (text.isEmpty()) {
			return Value.NONE;
		}
		boolean percent = text.endsWith("%");
		BigDecimal read = decimal(percent ? text.substring(0, text.length() - 1) : text);
		if (read == null) {
			return Value.refused("PERCENTAGE_UNREADABLE");
		}
		if (!percent && percentageFormat(cell)) {
			read = read.multiply(HUNDRED);
		} else if (!percent && read.signum() > 0 && read.compareTo(BigDecimal.ONE) < 0) {
			return Value.refused("PERCENTAGE_DOUBTFUL");
		}
		return Value.percentage(read);
	}

	static Value price(Cell cell) {
		String text = compact(cell);
		BigDecimal read = decimal(text);
		return text.isEmpty() ? Value.NONE : read == null ? Value.refused("PRICE_UNREADABLE") : Value.price(read);
	}

	private static String compact(Cell cell) {
		return ConventionCardExcel.cellText(cell).replaceAll("[\\s\\u00A0\\u202F]", "");
	}

	private static BigDecimal decimal(String text) {
		return DECIMAL.matcher(text).matches() ? new BigDecimal(text.replace(',', '.')) : null;
	}

	private static boolean percentageFormat(Cell cell) {
		CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
		String format = cell.getCellStyle() == null ? null : cell.getCellStyle().getDataFormatString();
		return type == CellType.NUMERIC && format != null && LITERAL.matcher(format).replaceAll("").contains("%");
	}

	private static Set<String> names(String... names) {
		return new HashSet<>(Arrays.asList(names));
	}

	/** A code as SQL Server compares it: any case, no space around. */
	static String key(String code) {
		return code == null ? null : code.trim().toLowerCase(Locale.ROOT);
	}

	// ─── The template ────────────────────────────────────────────────

	private static final String[][] HELP_FR = { { "Colonne", "Ce qu'il faut écrire" },
			{ "Numéro d'article", "Obligatoire. Un numéro d'article ERP (toutes ses variantes), un code article ou un"
					+ " code-barres (cet article seul)." },
			{ "Remise %", "20 ou 20 % ou 20,5. Écrire 0 pour enlever la remise. Un nombre entre 0 et 1 sans le signe % est"
					+ " refusé." },
			{ "Nouveau prix TTC", "Le prix à payer, TTC, plus bas que le prix actuel. La remise est calculée ; le prix de"
					+ " l'article ne change pas." },
			{ "", "Remplir une des deux colonnes. Si les deux sont remplies, elles doivent donner le même prix." },
			{ "", "Les dates et le mode (ajouter ou remplacer) se choisissent à l'écran, pour tout le fichier." },
			{ "", "20 000 lignes au plus. Les autres colonnes sont ignorées." } };
	private static final String[][] HELP_EN = { { "Column", "What to write" },
			{ "Item number", "Required. An ERP item number (all its variants), an item code or a barcode (that item only)." },
			{ "Discount %", "20 or 20 % or 20.5. Write 0 to remove the discount. A number between 0 and 1 without the % sign is"
					+ " refused." },
			{ "New price incl. VAT", "The price to pay, VAT included, below the current price. The discount is calculated; the"
					+ " item's price does not change." },
			{ "", "Fill one of the two columns. If both are filled, they must give the same price." },
			{ "", "The dates and the mode (add or replace) are chosen on the screen, for the whole file." },
			{ "", "20,000 lines at most. The other columns are ignored." } };

	/** The empty file: its header, the item number's column as text (its leading zeros stay), and a help sheet. */
	static byte[] template(boolean english) {
		try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
			CellStyle bold = workbook.createCellStyle();
			Font font = workbook.createFont();
			font.setBold(true);
			bold.setFont(font);
			CellStyle text = workbook.createCellStyle();
			text.setDataFormat(workbook.createDataFormat().getFormat("@"));
			CellStyle wrapped = workbook.createCellStyle();
			wrapped.setWrapText(true);
			Sheet sheet = workbook.createSheet(english ? "Discounts" : "Remises");
			Row header = sheet.createRow(0);
			List<String> names = english ? HEADER_EN : HEADER_FR;
			for (int c = 0; c < names.size(); c++) {
				cell(header, c, names.get(c), bold);
				sheet.setColumnWidth(c, (c == 0 ? 26 : 20) * 256);
			}
			sheet.setDefaultColumnStyle(0, text);
			sheet.createFreezePane(0, 1);
			Sheet help = workbook.createSheet(english ? "Help" : "Aide");
			help.setColumnWidth(0, 22 * 256);
			help.setColumnWidth(1, 90 * 256);
			String[][] lines = english ? HELP_EN : HELP_FR;
			for (int r = 0; r < lines.length; r++) {
				Row row = help.createRow(r);
				cell(row, 0, lines[r][0], bold);
				cell(row, 1, lines[r][1], r == 0 ? bold : wrapped);
			}
			workbook.write(out);
			return out.toByteArray();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static void cell(Row row, int column, String value, CellStyle style) {
		Cell cell = row.createCell(column);
		cell.setCellValue(value);
		cell.setCellStyle(style);
	}
}
