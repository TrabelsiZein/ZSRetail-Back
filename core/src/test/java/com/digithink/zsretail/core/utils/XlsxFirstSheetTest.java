package com.digithink.zsretail.core.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.SheetVisibility;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.convention.service.ConventionCardExcel;

/** 3.12.0: the first visible sheet read as a stream gives what the whole workbook gives, and a huge file is not kept. */
class XlsxFirstSheetTest {

	@Test
	@DisplayName("100 drawn sheets: every cell as the whole workbook gives it (texts, numbers, formats, formulas, empty rows); a formula"
			+ " never calculated says so")
	void asTheWholeWorkbook() throws Exception {
		Random random = new Random(3125);
		String[] formats = { "General", "0%", "0.00%", "0.00\" %\"", "#,##0.000", "@", "dd/mm/yyyy", "[Red]0.0%;-0%" };
		Object[] values = { "70061", " 0070061\u00A0", "20 %", "20,5", "", "  ", "é_x0041_\n_x000D_b", "_x00", 0.2, 20.0, 0.0, -1.5,
				33.38898164, 1234567890123456.0, 6191234567890.0, 1e-9, 1.23e20, true, false, "1,23E+15" };
		for (int n = 0; n < 100; n++) {
			byte[] bytes;
			try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
				Sheet sheet = workbook.createSheet("one");
				workbook.createSheet("two").createRow(0).createCell(0).setCellValue("never read");
				for (int r = random.nextInt(3); r < 12; r += 1 + random.nextInt(3)) {
					Row row = sheet.createRow(r);
					for (int c = random.nextInt(2); c < 30; c += 1 + random.nextInt(9)) {
						Cell cell = row.createCell(c);
						CellStyle style = workbook.createCellStyle();
						style.setDataFormat(workbook.createDataFormat().getFormat(formats[random.nextInt(formats.length)]));
						if (random.nextBoolean()) {
							cell.setCellStyle(style);
						}
						Object value = values[random.nextInt(values.length)];
						boolean formula = random.nextInt(4) == 0;
						if (formula) {
							cell.setCellFormula(random.nextBoolean() ? "A1*2" : "CONCATENATE(\"a\",B2)");
							if (random.nextInt(5) == 0) {
								continue; // never calculated
							}
						}
						if (value instanceof Double) {
							cell.setCellValue((Double) value);
						} else if (value instanceof Boolean) {
							cell.setCellValue((Boolean) value);
						} else if (!formula && random.nextInt(4) == 0) {
							XSSFRichTextString rich = new XSSFRichTextString(value + "rich");
							rich.applyFont(0, 2, workbook.createFont());
							cell.setCellValue(rich);
						} else {
							cell.setCellValue((String) value);
						}
					}
				}
				workbook.write(out);
				bytes = out.toByteArray();
			}
			assertEquals(whole(bytes), streamed(bytes), "sheet " + n);
		}
	}

	private static Map<String, String> whole(byte[] bytes) throws IOException {
		Map<String, String> cells = new LinkedHashMap<>();
		try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
			for (Row row : workbook.getSheetAt(0)) {
				for (Cell cell : row) {
					String text = ConventionCardExcel.cellText(cell);
					if (cell.getCellType() == CellType.FORMULA && !((XSSFCell) cell).getCTCell().isSetV()) {
						cells.put(row.getRowNum() + 1 + ":" + cell.getColumnIndex(), "not calculated");
					} else if (!text.isEmpty()) {
						CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
						cells.put(row.getRowNum() + 1 + ":" + cell.getColumnIndex(), text + "|" + ConventionCardExcel.tooLongForExcel(cell)
								+ "|" + (type == CellType.NUMERIC ? cell.getCellStyle().getDataFormatString() : null));
					}
				}
			}
		}
		return cells;
	}

	private static Map<String, String> streamed(byte[] bytes) throws XlsxFirstSheet.NotXlsx {
		Map<String, String> cells = new LinkedHashMap<>();
		XlsxFirstSheet.read(bytes, (row, found) -> found.forEach(
				(column, cell) -> cells.put(row + ":" + column, cell.notCalculated ? "not calculated"
						: cell.text + "|" + cell.tooLong + "|" + cell.format)));
		return cells;
	}

	@Test
	@DisplayName("The first sheet hidden, or very hidden: the first one the user sees is read, in the order of the tabs; none visible: no"
			+ " row")
	void hiddenSheets() throws Exception {
		SheetVisibility shown = SheetVisibility.VISIBLE;
		SheetVisibility hidden = SheetVisibility.HIDDEN;
		SheetVisibility veryHidden = SheetVisibility.VERY_HIDDEN;
		assertEquals("{1:0=sheet 0|false|null}", streamed(sheets(shown, hidden, shown)).toString());
		assertEquals("{1:0=sheet 1|false|null}", streamed(sheets(hidden, shown, shown)).toString());
		assertEquals("{1:0=sheet 2|false|null}", streamed(sheets(veryHidden, hidden, shown)).toString());
		assertEquals("{}", streamed(sheets(hidden, veryHidden)).toString());
		// A tab moved to the front: its part keeps its number in the file
		try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(sheets(hidden, shown, shown)));
				ByteArrayOutputStream out = new ByteArrayOutputStream()) {
			workbook.setSheetOrder("tab 2", 0);
			workbook.write(out);
			assertEquals("{1:0=sheet 2|false|null}", streamed(out.toByteArray()).toString());
		}
	}

	/** Sheets "tab 0", "tab 1"... in these states, each with its name in A1. */
	private static byte[] sheets(SheetVisibility... states) throws IOException {
		try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
			for (int i = 0; i < states.length; i++) {
				workbook.createSheet("tab " + i).createRow(0).createCell(0).setCellValue("sheet " + i);
				workbook.setSheetVisibility(i, states[i]);
			}
			workbook.write(out);
			return out.toByteArray();
		}
	}

	@Test
	@DisplayName("Texts in the cells themselves, an error, rows and cells without their reference: read; the reader stops where it is told")
	void otherWriters() throws Exception {
		byte[] file = with("xl/worksheets/sheet1.xml", out -> out.write(("<worksheet xmlns=\"http://schemas.openxmlformats.org/"
				+ "spreadsheetml/2006/main\"><sheetData><row><c t=\"inlineStr\"><is><t>A</t></is></c><c><v>2</v></c></row>"
				+ "<row r=\"4\"><c r=\"C4\" t=\"e\"><f>1/0</f><v>#DIV/0!</v></c><c t=\"str\"><v>x</v></c></row></sheetData></worksheet>")
						.getBytes(StandardCharsets.UTF_8)));
		assertEquals("{1:0=A|false|null, 1:1=2|false|General, 4:2=#DIV/0!|false|null, 4:3=x|false|null}", streamed(file).toString());
		List<Integer> rows = new ArrayList<>();
		IllegalArgumentException stop = new IllegalArgumentException("enough");
		assertEquals(stop, assertThrows(IllegalArgumentException.class, () -> XlsxFirstSheet.read(file, (row, cells) -> {
			rows.add(row);
			throw stop;
		})));
		assertEquals(Arrays.asList(1), rows);
	}

	@Test
	@DisplayName("A formula without its value, whatever the program that wrote it: not calculated; its 0 or its empty text calculated:"
			+ " read; an empty value without a formula: empty")
	void formulas() throws Exception {
		String[] written = { "<c><f>B1*2</f></c>", "<c><f>B1*2</f><v></v></c>", "<c><f>B1*2</f><v/></c>", "<c t=\"str\"><f>B1</f></c>",
				"<c><f>B1*2</f><v>0</v></c>", "<c><v>0</v></c>", "<c t=\"str\"><f>\"\"</f><v></v></c>", "<c><v></v></c>", "<c s=\"0\"/>" };
		byte[] file = with("xl/worksheets/sheet1.xml", out -> out.write(("<worksheet xmlns=\"http://schemas.openxmlformats.org/"
				+ "spreadsheetml/2006/main\"><sheetData><row>" + String.join("", written) + "</row></sheetData></worksheet>")
						.getBytes(StandardCharsets.UTF_8)));
		assertEquals("{1:0=not calculated, 1:1=not calculated, 1:2=not calculated, 1:3=not calculated, 1:4=0|false|General,"
				+ " 1:5=0|false|General}", streamed(file).toString());
	}

	@Test
	@DisplayName("A small file made to fill the server: a sheet, texts or styles far too large once unzipped, refused within seconds")
	void bombs() throws Exception {
		for (String part : new String[] { "xl/worksheets/sheet1.xml", "xl/sharedStrings.xml", "xl/styles.xml", "[Content_Types].xml",
				"xl/media/image1.png" }) {
			int size = part.contains("sheet") || part.contains("shared") ? 210 : 20;
			byte[] file = with(part, out -> {
				byte[] spaces = new byte[1024 * 1024];
				Arrays.fill(spaces, (byte) ' ');
				for (int mb = 0; mb < size; mb++) {
					out.write(spaces);
				}
			});
			assertTrue(file.length < 1024 * 1024, part);
			assertTimeout(Duration.ofSeconds(10), () -> assertThrows(XlsxFirstSheet.NotXlsx.class,
					() -> XlsxFirstSheet.read(file, (row, cells) -> { })), part);
		}
		byte[] entities = with("xl/worksheets/sheet1.xml", out -> out.write(("<!DOCTYPE x [<!ENTITY a \"aaaaaaaaaa\"><!ENTITY b \"&a;&a;"
				+ "&a;&a;&a;&a;&a;&a;&a;&a;\">]><worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"str\"><v>&b;</v></c></row></sheetData>"
				+ "</worksheet>").getBytes(StandardCharsets.UTF_8)));
		assertThrows(XlsxFirstSheet.NotXlsx.class, () -> XlsxFirstSheet.read(entities, (row, cells) -> { }));
	}

	private interface Content {
		void write(OutputStream out) throws IOException;
	}

	/** An ordinary file with one part replaced, or added. */
	private static byte[] with(String part, Content content) throws IOException {
		ByteArrayOutputStream plain = new ByteArrayOutputStream();
		try (XSSFWorkbook workbook = new XSSFWorkbook()) {
			workbook.createSheet().createRow(0).createCell(0).setCellValue("A");
			workbook.write(plain);
		}
		Map<String, byte[]> parts = new TreeMap<>();
		try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(plain.toByteArray()))) {
			for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
				parts.put(entry.getName(), in.readAllBytes());
			}
		}
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		try (ZipOutputStream out = new ZipOutputStream(file)) {
			for (Map.Entry<String, byte[]> entry : parts.entrySet()) {
				if (!entry.getKey().equals(part)) {
					out.putNextEntry(new ZipEntry(entry.getKey()));
					out.write(entry.getValue());
				}
			}
			out.putNextEntry(new ZipEntry(part));
			content.write(out);
		}
		return file.toByteArray();
	}
}
