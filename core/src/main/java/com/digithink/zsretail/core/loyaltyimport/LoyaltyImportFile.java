package com.digithink.zsretail.core.loyaltyimport;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import javax.xml.parsers.ParserConfigurationException;

import org.apache.poi.ooxml.util.SAXHelper;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.BuiltinFormats;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/**
 * 3.7.0, loyalty members step 2b: the members import file (.xlsx), read as a stream (POI's SAX reader: the sheet's XML
 * is never held whole; a whole XSSFWorkbook of 200,000 lines does not fit in memory). No Spring, no database.
 * <ul>
 * <li>The sheet {@value #SHEET} (its name in any case, accents or not); any other sheet ("Instructions") is ignored.</li>
 * <li>Its first row with content is the header: the nine columns of {@link #HEADER}, in that order (any case, accents
 * or not, spaces and apostrophes as typed); a column after the ninth is ignored. Anything else stops the import
 * ({@link LoyaltyImportException#header}).</li>
 * <li>Each row after it with a value in the nine columns is a {@link Line}: its Excel row and nine texts. A text cell
 * is read as typed (leading zeros kept); a number cell as its plain digits (1.2E+9 read 1200000000, never the
 * exponent; a number shown with a format of zeros, "00012345", padded as shown; more than 15 digits: Excel already
 * changed it, {@link Line#cardChangedByExcel}); a date cell as JJ/MM/AAAA; a boolean as Oui / Non.</li>
 * </ul>
 */
public final class LoyaltyImportFile {

	public static final String CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
	public static final String SHEET = "Adhérents";
	public static final List<String> HEADER = Collections.unmodifiableList(Arrays.asList("Numéro de carte", "Nom",
			"Prénom", "Téléphone", "Email", "Date de naissance", "Date d'adhésion", "Solde de points",
			"A déjà converti des points"));
	public static final int COLUMNS = 9;
	public static final int CARD = 0;
	public static final int LAST_NAME = 1;
	public static final int FIRST_NAME = 2;
	public static final int PHONE = 3;
	public static final int EMAIL = 4;
	public static final int BIRTH_DATE = 5;
	public static final int ENROLLED_AT = 6;
	public static final int BALANCE = 7;
	public static final int CONVERTED = 8;

	/** Lines per file (decision of 2026-12-08: ZEN's volume is not known yet; more: split the file). */
	public static final int MAX_ROWS = 500_000;
	/** A file's size. */
	public static final long MAX_BYTES = 100L * 1024 * 1024;
	/** Excel keeps 15 significant digits of a number. */
	static final int EXCEL_DIGITS = 15;

	static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

	private LoyaltyImportFile() {
	}

	/** One line of the file: its Excel row (1-based) and its nine texts, trimmed ("" when empty). */
	public static final class Line {
		public final int row;
		private final String[] values;
		/** The card was a number cell of more than 15 digits: Excel already changed its last ones. */
		public final boolean cardChangedByExcel;

		public Line(int row, String[] values, boolean cardChangedByExcel) {
			this.row = row;
			this.values = values;
			this.cardChangedByExcel = cardChangedByExcel;
		}

		public String get(int column) {
			return values[column];
		}
	}

	/** Reads the header only (the upload's answer): a wrong one throws, as {@link #read}. */
	public static void checkHeader(File file) {
		parse(file, null, MAX_ROWS);
	}

	/** Every line to the sink, in the file's order. Above {@link #MAX_ROWS} lines: throws, the lines given stand. */
	public static int read(File file, Consumer<Line> sink) {
		return parse(file, sink, MAX_ROWS);
	}

	/** {@link #read} with another limit (the tests). */
	static int read(File file, Consumer<Line> sink, int maxRows) {
		return parse(file, sink, maxRows);
	}

	private static final class Stop extends RuntimeException {
		private static final long serialVersionUID = 1L;

		Stop() {
			super(null, null, false, false);
		}
	}

	private static int parse(File file, Consumer<Line> sink, int maxRows) {
		if (file.length() == 0) {
			throw LoyaltyImportException.empty();
		}
		if (!isZip(file)) { // POI keeps a handle on a file it cannot read as a zip: the file could not be deleted
			throw LoyaltyImportException.notXlsx();
		}
		try (OPCPackage pkg = OPCPackage.open(file, PackageAccess.READ)) {
			XSSFReader reader = new XSSFReader(pkg);
			XSSFReader.SheetIterator sheets = (XSSFReader.SheetIterator) reader.getSheetsData();
			while (sheets.hasNext()) {
				try (InputStream sheet = sheets.next()) {
					if (!normalised(sheets.getSheetName()).equals(normalised(SHEET))) {
						continue;
					}
					SheetHandler handler = new SheetHandler(new ReadOnlySharedStringsTable(pkg), reader.getStylesTable(),
							sink, maxRows);
					XMLReader xml = SAXHelper.newXMLReader();
					xml.setContentHandler(handler);
					try {
						xml.parse(new InputSource(sheet));
					} catch (Stop stop) {
						// the header was the only thing asked
					}
					if (!handler.headerSeen) {
						throw LoyaltyImportException.header(1, HEADER.get(0), "");
					}
					return handler.lines;
				}
			}
		} catch (LoyaltyImportException e) {
			throw e;
		} catch (InvalidFormatException | IllegalArgumentException e) { // NotOfficeXmlFileException among them
			throw LoyaltyImportException.notXlsx();
		} catch (IOException | OpenXML4JException | SAXException | ParserConfigurationException e) {
			throw LoyaltyImportException.notXlsx();
		}
		throw LoyaltyImportException.noSheet();
	}

	/** A .xlsx is a zip: its first bytes are 50 4B 03 04 (an old .xls, a .csv renamed are not). */
	static boolean isZip(File file) {
		byte[] start = new byte[4];
		try (InputStream in = java.nio.file.Files.newInputStream(file.toPath())) {
			int n = in.read(start);
			return n == 4 && start[0] == 'P' && start[1] == 'K' && start[2] == 3 && start[3] == 4;
		} catch (IOException e) {
			return false;
		}
	}

	/** Lower case, no accents, one space, the apostrophes alike: how a header and the sheet's name are compared. */
	static String normalised(String s) {
		if (s == null) {
			return "";
		}
		String plain = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
		return plain.replace('’', '\'').replace(' ', ' ').replaceAll("\\s+", " ").trim()
				.toLowerCase(Locale.ROOT);
	}

	/** The sheet's XML: rows of cells (r="B5", t, s), their values in v, an inline string in is/t. */
	private static final class SheetHandler extends DefaultHandler {
		private final ReadOnlySharedStringsTable strings;
		private final StylesTable styles;
		private final Consumer<Line> sink;
		private final int maxRows;
		boolean headerSeen;
		int lines;

		private String[] row = new String[COLUMNS];
		private boolean cardChanged;
		private int rowNumber;
		private int nextColumn;
		private int column;
		private String type;
		private int style;
		private boolean inValue;
		private final StringBuilder value = new StringBuilder();

		SheetHandler(ReadOnlySharedStringsTable strings, StylesTable styles, Consumer<Line> sink, int maxRows) {
			this.strings = strings;
			this.styles = styles;
			this.sink = sink;
			this.maxRows = maxRows;
		}

		@Override
		public void startElement(String uri, String localName, String qName, Attributes attributes) {
			String name = localName == null || localName.isEmpty() ? qName : localName;
			if ("row".equals(name)) {
				Arrays.fill(row, "");
				cardChanged = false;
				nextColumn = 0;
				String r = attributes.getValue("r");
				rowNumber = r == null ? rowNumber + 1 : Integer.parseInt(r);
			} else if ("c".equals(name)) {
				String ref = attributes.getValue("r");
				column = ref == null ? nextColumn : columnOf(ref);
				nextColumn = column + 1;
				type = attributes.getValue("t");
				String s = attributes.getValue("s");
				style = s == null ? -1 : Integer.parseInt(s);
				value.setLength(0);
			} else if ("v".equals(name) || "t".equals(name)) {
				inValue = true;
			}
		}

		@Override
		public void characters(char[] ch, int start, int length) {
			if (inValue) {
				value.append(ch, start, length);
			}
		}

		@Override
		public void endElement(String uri, String localName, String qName) {
			String name = localName == null || localName.isEmpty() ? qName : localName;
			if ("v".equals(name) || "t".equals(name)) {
				inValue = false;
			} else if ("c".equals(name)) {
				if (column < COLUMNS) {
					row[column] = cellText(column).trim();
				}
			} else if ("row".equals(name)) {
				endRow();
			}
		}

		private void endRow() {
			boolean empty = true;
			for (String v : row) {
				if (!v.isEmpty()) {
					empty = false;
					break;
				}
			}
			if (empty) {
				return;
			}
			if (!headerSeen) {
				for (int i = 0; i < COLUMNS; i++) {
					if (!normalised(row[i]).equals(normalised(HEADER.get(i)))) {
						throw LoyaltyImportException.header(i + 1, HEADER.get(i), row[i]);
					}
				}
				headerSeen = true;
				if (sink == null) {
					throw new Stop();
				}
				return;
			}
			lines++;
			if (lines > maxRows) {
				throw LoyaltyImportException.tooManyRows();
			}
			sink.accept(new Line(rowNumber, row, cardChanged));
			row = new String[COLUMNS];
			Arrays.fill(row, "");
		}

		private String cellText(int col) {
			String raw = value.toString();
			if (type == null || "n".equals(type)) {
				return raw.isEmpty() ? "" : number(raw, col);
			}
			switch (type) {
				case "s":
					return raw.isEmpty() ? "" : strings.getItemAt(Integer.parseInt(raw.trim())).getString();
				case "b":
					return "1".equals(raw.trim()) ? "Oui" : "Non";
				case "e":
					return "#" + raw;
				default: // inlineStr, str (a formula's text)
					return raw;
			}
		}

		/** A number cell: a date as JJ/MM/AAAA, otherwise its plain digits (padded as a format of zeros shows them). */
		private String number(String raw, int col) {
			BigDecimal number;
			try {
				number = new BigDecimal(raw.trim());
			} catch (NumberFormatException e) {
				return raw;
			}
			String format = null;
			if (style >= 0 && style < styles.getNumCellStyles()) {
				XSSFCellStyle cellStyle = styles.getStyleAt(style);
				format = cellStyle.getDataFormatString();
				if (DateUtil.isADateFormat(cellStyle.getDataFormat(), format)
						&& DateUtil.isValidExcelDate(number.doubleValue())) {
					LocalDateTime when = DateUtil.getLocalDateTime(number.doubleValue());
					return when.toLocalDate().format(DAY);
				}
			}
			String plain = number.stripTrailingZeros().toPlainString();
			if (col == CARD && number.signum() > 0 && number.setScale(0, BigDecimal.ROUND_DOWN).precision() > EXCEL_DIGITS) {
				cardChanged = true;
			}
			if (format != null && format.matches("0+") && plain.matches("\\d+") && plain.length() < format.length()) {
				StringBuilder padded = new StringBuilder();
				for (int i = plain.length(); i < format.length(); i++) {
					padded.append('0');
				}
				return padded.append(plain).toString();
			}
			return plain;
		}
	}

	/** "AB12" → 27 (0-based). */
	static int columnOf(String ref) {
		int col = 0;
		for (int i = 0; i < ref.length(); i++) {
			char c = ref.charAt(i);
			if (c < 'A' || c > 'Z') {
				break;
			}
			col = col * 26 + (c - 'A' + 1);
		}
		return col - 1;
	}

	/**
	 * The empty file: the sheet {@value #SHEET} with its header, the card and phone columns formatted as text (a number
	 * keeps its leading zeros), the dates as JJ/MM/AAAA; and the sheet "Instructions" (ignored by the import).
	 */
	public static void template(OutputStream out) throws IOException {
		try (SXSSFWorkbook book = new SXSSFWorkbook(100)) {
			DataFormat formats = book.createDataFormat();
			CellStyle text = book.createCellStyle();
			text.setDataFormat((short) BuiltinFormats.getBuiltinFormat("@"));
			CellStyle day = book.createCellStyle();
			day.setDataFormat(formats.getFormat("dd/mm/yyyy"));
			CellStyle bold = book.createCellStyle();
			Font font = book.createFont();
			font.setBold(true);
			bold.setFont(font);
			Sheet sheet = book.createSheet(SHEET);
			Row header = sheet.createRow(0);
			for (int i = 0; i < COLUMNS; i++) {
				header.createCell(i).setCellValue(HEADER.get(i));
				header.getCell(i).setCellStyle(bold);
				sheet.setColumnWidth(i, 22 * 256);
			}
			for (int col : new int[] { CARD, PHONE, EMAIL, LAST_NAME, FIRST_NAME, CONVERTED }) {
				sheet.setDefaultColumnStyle(col, text);
			}
			sheet.setDefaultColumnStyle(BIRTH_DATE, day);
			sheet.setDefaultColumnStyle(ENROLLED_AT, day);
			Sheet help = book.createSheet("Instructions");
			String[] lines = { "Import des adhérents fidélité (feuille « " + SHEET + " », cette feuille est ignorée).",
					"Une ligne par adhérent, les colonnes dans cet ordre, l'en-tête tel quel.",
					"Obligatoires : Numéro de carte, Nom, Prénom, Téléphone (8 chiffres), Solde de points (entier, 0 ou plus).",
					"Facultatives : Email, Date de naissance, Date d'adhésion (JJ/MM/AAAA), A déjà converti des points (Oui / Non, vide = Non).",
					"Une valeur facultative invalide est laissée vide (avertissement), l'adhérent est importé.",
					"Une ligne obligatoire invalide est refusée avec sa raison ; les autres lignes sont importées.",
					"Au plus " + MAX_ROWS + " lignes et " + (MAX_BYTES / 1024 / 1024) + " Mo par fichier : au-delà, découpez le fichier." };
			for (int i = 0; i < lines.length; i++) {
				help.createRow(i).createCell(0).setCellValue(lines[i]);
			}
			help.setColumnWidth(0, 120 * 256);
			book.write(out);
			book.dispose();
		}
	}
}
