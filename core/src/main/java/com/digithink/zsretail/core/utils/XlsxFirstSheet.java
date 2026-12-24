package com.digithink.zsretail.core.utils;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.Locale;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.ParserConfigurationException;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.utils.SeekableInMemoryByteChannel;
import org.apache.poi.ooxml.util.SAXHelper;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.util.ZipFileZipEntrySource;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.StylesTable;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

/**
 * 3.12.0: the first visible sheet of an .xlsx file read as a stream, row by row (POI's SAX reader, as LoyaltyImportFile). A
 * sheet hidden in Excel (hidden, very hidden) is skipped: the user does not see it. The sheet is never held whole, and a
 * reader that throws stops the reading there. The cells read as ConventionCardExcel.cellText reads
 * them on a whole workbook, a formula never calculated apart: its value is not known, it is not 0 (Cell.notCalculated). No
 * temporary file.
 * <p>
 * A small file can hold a huge one: its parts are unzipped once first, without being kept, and more than
 * {@value #MAX_UNZIPPED} bytes, or {@value #MAX_PART} in a part other than a sheet or the shared texts (POI loads those
 * whole), is not read.
 */
public final class XlsxFirstSheet {

	/** A file of 5 MB with its 20,000 lines is about 30 MB; one whose million rows are only formatted, about 100. */
	static final long MAX_UNZIPPED = 200L * 1024 * 1024;
	static final long MAX_PART = 10L * 1024 * 1024;
	/** The characters of a cell kept: the same text used by every line would else be copied as many times. */
	static final int MAX_TEXT = 1000;
	/** Excel keeps 15 significant digits of a number. */
	private static final double FIFTEEN_DIGITS = 1e15;
	/** A character written by its code in the file: _x000D_. */
	private static final Pattern CODED = Pattern.compile("_x([0-9A-Fa-f]{4})_");

	private XlsxFirstSheet() {
	}

	/** The file is not an .xlsx, or not one this reader accepts to open. */
	public static final class NotXlsx extends Exception {
		private static final long serialVersionUID = 1L;

		NotXlsx(Throwable cause) {
			super(cause);
		}

		NotXlsx(String message) {
			super(message);
		}
	}

	/** A cell: its text, and what a number was. */
	public static final class Cell {
		/** Trimmed (a non-breaking space as a space); a number as its plain digits; a formula's value; "" when empty. */
		public final String text;
		/** A number beyond Excel's 15 significant digits: Excel changed it. */
		public final boolean tooLong;
		/** A number: its format ("0.00%"); null for the others. */
		public final String format;
		/** A formula the file holds without its value (written by a program, never opened in Excel): its text is "". */
		public final boolean notCalculated;

		Cell(String text, boolean tooLong, String format) {
			this(text, tooLong, format, false);
		}

		private Cell(String text, boolean tooLong, String format, boolean notCalculated) {
			this.text = text;
			this.tooLong = tooLong;
			this.format = format;
			this.notCalculated = notCalculated;
		}

		static final Cell NOT_CALCULATED = new Cell("", false, null, true);
	}

	public interface Rows {
		/**
		 * A row with something in it: its number as Excel shows it, its cells that are not empty by column (from 0), a formula never
		 * calculated among them.
		 */
		void row(int number, SortedMap<Integer, Cell> cells);
	}

	/** What {@code rows} throws stops the reading and goes to the caller. A workbook without a visible sheet: no row. */
	public static void read(byte[] bytes, Rows rows) throws NotXlsx {
		RuntimeException[] stopped = { null };
		try (ZipFile zip = new ZipFile(new SeekableInMemoryByteChannel(bytes))) {
			measure(zip);
			try (OPCPackage file = OPCPackage.open(new ZipFileZipEntrySource(zip))) {
				XSSFReader reader = new XSSFReader(file);
				FirstVisible first = new FirstVisible();
				try (InputStream workbook = reader.getWorkbookData()) {
					parse(workbook, first);
				}
				if (first.id == null) {
					return;
				}
				Texts texts = new Texts();
				try (InputStream shared = reader.getSharedStringsData()) {
					if (shared != null) {
						parse(shared, texts);
					}
				}
				try (InputStream sheet = reader.getSheet(first.id)) {
					parse(sheet, new Sheet(reader, texts, (number, cells) -> {
						try {
							rows.row(number, cells);
						} catch (RuntimeException e) {
							stopped[0] = e;
							throw e;
						}
					}));
				}
			}
		} catch (IOException | OpenXML4JException | SAXException | ParserConfigurationException | RuntimeException e) {
			if (stopped[0] != null) {
				throw stopped[0];
			}
			throw new NotXlsx(e);
		}
	}

	private static void measure(ZipFile zip) throws IOException, NotXlsx {
		byte[] buffer = new byte[64 * 1024];
		long total = 0;
		for (Enumeration<ZipArchiveEntry> parts = zip.getEntries(); parts.hasMoreElements();) {
			ZipArchiveEntry part = parts.nextElement();
			String name = part.getName().toLowerCase(Locale.ROOT);
			boolean streamed = name.contains("/worksheets/") || name.endsWith("sharedstrings.xml");
			long size = 0;
			try (InputStream in = zip.getInputStream(part)) {
				for (int n = in == null ? -1 : in.read(buffer); n >= 0; n = in.read(buffer)) {
					size += n;
					if (total + size > MAX_UNZIPPED || !streamed && size > MAX_PART) {
						throw new NotXlsx("too large once unzipped: " + part.getName());
					}
				}
			}
			total += size;
		}
	}

	private static void parse(InputStream in, DefaultHandler handler) throws IOException, SAXException,
			ParserConfigurationException {
		XMLReader xml = SAXHelper.newXMLReader();
		xml.setContentHandler(handler);
		xml.parse(new InputSource(in));
	}

	private static String name(String localName, String qName) {
		return localName == null || localName.isEmpty() ? qName : localName;
	}

	/** The workbook: its sheets in the order of their tabs, each with its state (none: visible) and the id of its part. */
	private static final class FirstVisible extends DefaultHandler {
		private String id;

		@Override
		public void startElement(String uri, String localName, String qName, Attributes attributes) {
			String state = attributes.getValue("state");
			if (id != null || !"sheet".equals(name(localName, qName)) || state != null && !"visible".equals(state)) {
				return;
			}
			for (int i = 0; i < attributes.getLength(); i++) {
				if (attributes.getQName(i).endsWith(":id")) { // r:id, whatever the prefix
					id = attributes.getValue(i);
				}
			}
		}
	}

	/** The characters of an element, the first ones only. */
	private static void append(StringBuilder to, int from, char[] ch, int start, int length) {
		to.append(ch, start, Math.max(0, Math.min(length, MAX_TEXT - (to.length() - from))));
	}

	/** The texts the cells share, one after the other in a single buffer: hundreds of thousands stay small. */
	private static final class Texts extends DefaultHandler {
		private final StringBuilder all = new StringBuilder();
		private int[] ends = new int[1024];
		private int count;
		private int from;
		private boolean inText;
		private boolean phonetic;

		@Override
		public void startElement(String uri, String localName, String qName, Attributes attributes) {
			String name = name(localName, qName);
			if ("si".equals(name)) {
				from = all.length();
			} else if ("rPh".equals(name)) {
				phonetic = true;
			} else if ("t".equals(name)) {
				inText = !phonetic;
			}
		}

		@Override
		public void characters(char[] ch, int start, int length) {
			if (inText) {
				append(all, from, ch, start, length);
			}
		}

		@Override
		public void endElement(String uri, String localName, String qName) {
			String name = name(localName, qName);
			if ("t".equals(name)) {
				inText = false;
			} else if ("rPh".equals(name)) {
				phonetic = false;
			} else if ("si".equals(name)) {
				if (count == ends.length) {
					ends = Arrays.copyOf(ends, count * 2);
				}
				ends[count++] = all.length();
			}
		}

		String get(int index) {
			if (index < 0 || index >= count) {
				throw new IndexOutOfBoundsException("no shared text " + index);
			}
			return all.substring(index == 0 ? 0 : ends[index - 1], ends[index]);
		}
	}

	/** The sheet: rows of cells (r="B5", t, s, a formula f), their value in v, a text written in place in is/t. */
	private static final class Sheet extends DefaultHandler {
		private final XSSFReader reader;
		private final Texts texts;
		private final Rows rows;
		private StylesTable styles;

		private final SortedMap<Integer, Cell> cells = new TreeMap<>();
		private final StringBuilder value = new StringBuilder();
		private int row;
		private int column = -1;
		private String type;
		private int style;
		private boolean formula;
		private boolean valued;
		private boolean inValue;
		private boolean phonetic;

		Sheet(XSSFReader reader, Texts texts, Rows rows) {
			this.reader = reader;
			this.texts = texts;
			this.rows = rows;
		}

		@Override
		public void startElement(String uri, String localName, String qName, Attributes attributes) {
			switch (name(localName, qName)) {
			case "row":
				cells.clear();
				column = -1;
				row = attributes.getValue("r") == null ? row + 1 : whole(attributes.getValue("r"));
				break;
			case "c":
				column = attributes.getValue("r") == null ? column + 1 : columnOf(attributes.getValue("r"));
				type = attributes.getValue("t");
				style = attributes.getValue("s") == null ? 0 : whole(attributes.getValue("s"));
				value.setLength(0);
				formula = false;
				valued = false;
				break;
			case "f":
				formula = true;
				break;
			case "rPh":
				phonetic = true;
				break;
			case "v":
			case "t":
				inValue = !phonetic;
				valued = true;
				break;
			default:
			}
		}

		@Override
		public void characters(char[] ch, int start, int length) {
			if (inValue) {
				append(value, 0, ch, start, length);
			}
		}

		@Override
		public void endElement(String uri, String localName, String qName) {
			switch (name(localName, qName)) {
			case "v":
			case "t":
				inValue = false;
				break;
			case "rPh":
				phonetic = false;
				break;
			case "c":
				Cell cell = cell(value.toString());
				if (cell == null || cell.text.isEmpty() && !cell.notCalculated) {
					cells.remove(column);
				} else {
					cells.put(column, cell);
				}
				break;
			case "row":
				if (!cells.isEmpty()) {
					rows.row(row, cells);
				}
				break;
			default:
			}
		}

		/** Null: empty. */
		private Cell cell(String raw) {
			boolean number = type == null || "n".equals(type);
			if (raw.isEmpty() && (number || !valued)) { // a formula's empty text has its (empty) value
				return formula ? Cell.NOT_CALCULATED : null;
			}
			switch (number ? "n" : type) {
			case "n":
				double read = Double.parseDouble(raw.trim());
				return new Cell(BigDecimal.valueOf(read).stripTrailingZeros().toPlainString(), Math.abs(read) >= FIFTEEN_DIGITS,
						format());
			case "s":
				return raw.isEmpty() ? null : text(texts.get(whole(raw)));
			case "b":
				return new Cell("1".equals(raw.trim()) ? "TRUE" : "FALSE", false, null);
			default: // str (a formula's text), inlineStr, e (#N/A)
				return text(raw);
			}
		}

		private static Cell text(String raw) {
			String text = raw;
			if (raw.contains("_x")) {
				StringBuffer decoded = new StringBuffer();
				Matcher coded = CODED.matcher(raw);
				while (coded.find()) {
					coded.appendReplacement(decoded, Matcher.quoteReplacement(
							String.valueOf((char) Integer.parseInt(coded.group(1), 16))));
				}
				text = coded.appendTail(decoded).toString();
			}
			return new Cell(text.replace('\u00A0', ' ').trim(), false, null);
		}

		private String format() {
			try {
				if (styles == null) {
					styles = reader.getStylesTable();
				}
				return styles == null || style < 0 || style >= styles.getNumCellStyles() ? null
						: styles.getStyleAt(style).getDataFormatString();
			} catch (IOException | OpenXML4JException e) {
				throw new IllegalStateException(e);
			}
		}

		private static int whole(String raw) {
			return Integer.parseInt(raw.trim());
		}
	}

	/** "AB12" is 27 (from 0). */
	static int columnOf(String reference) {
		int column = 0;
		for (int i = 0; i < reference.length() && reference.charAt(i) >= 'A' && reference.charAt(i) <= 'Z'; i++) {
			column = column * 26 + reference.charAt(i) - 'A' + 1;
		}
		return column - 1;
	}
}
