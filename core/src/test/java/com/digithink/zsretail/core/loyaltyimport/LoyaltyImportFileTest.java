package com.digithink.zsretail.core.loyaltyimport;

import static com.digithink.zsretail.core.loyaltyimport.ImportFiles.header;
import static com.digithink.zsretail.core.loyaltyimport.ImportFiles.line;
import static com.digithink.zsretail.core.loyaltyimport.ImportFiles.simple;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.digithink.zsretail.core.loyaltyimport.ImportFiles.Formatted;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportFile.Line;

/**
 * 3.7.0, loyalty members step 2b: the import file read as a stream: the header (a contract), the sheet "Adhérents"
 * alone, the cells as ZEN may type them (a card or a phone as a number, a date as a date), the limits.
 */
class LoyaltyImportFileTest {

	@TempDir
	Path dir;

	private Path file(List<List<Object>> rows) throws Exception {
		return ImportFiles.write(dir.resolve("f" + System.nanoTime() + ".xlsx"), rows);
	}

	@SafeVarargs
	private static List<List<Object>> rows(List<Object>... rows) {
		return new ArrayList<>(Arrays.asList(rows));
	}

	private static List<Line> read(Path file) {
		List<Line> lines = new ArrayList<>();
		LoyaltyImportFile.read(file.toFile(), lines::add);
		return lines;
	}

	private static LoyaltyImportException refusal(Path file) {
		return assertThrows(LoyaltyImportException.class, () -> LoyaltyImportFile.read(file.toFile(), l -> {
		}));
	}

	@Test
	@DisplayName("Each line after the header, in order, with its Excel row; empty rows skipped; texts kept as typed")
	void linesInOrder() throws Exception {
		Path f = file(rows(header(), simple("ZEN0001", "22123456", 10), null,
				line("0000123", "Ben Ali", "Sami", "02123456", "s@x.tn", "05/03/1990", "01/01/2020", "0", "Oui")));
		List<Line> lines = read(f);
		assertEquals(2, lines.size());
		assertEquals(2, lines.get(0).row);
		assertEquals("ZEN0001", lines.get(0).get(LoyaltyImportFile.CARD));
		assertEquals(4, lines.get(1).row, "the empty row 3 skipped, the row's own number kept");
		assertEquals("0000123", lines.get(1).get(LoyaltyImportFile.CARD), "leading zeros of a text cell kept");
		assertEquals("02123456", lines.get(1).get(LoyaltyImportFile.PHONE));
		assertEquals("05/03/1990", lines.get(1).get(LoyaltyImportFile.BIRTH_DATE));
		assertEquals("Oui", lines.get(1).get(LoyaltyImportFile.CONVERTED));
		assertEquals("", lines.get(0).get(LoyaltyImportFile.EMAIL));
	}

	@Test
	@DisplayName("A card or a phone typed as a number: its plain digits (never 1.2E+9), padded as a format of zeros shows")
	void numbersAsDigits() throws Exception {
		Path f = file(rows(header(),
				line(1200000000d, "A", "B", 22123456, "", "", "", 1500, ""),
				line(new Formatted(12345, "0000000000"), "A", "B", new Formatted(2123456, "00000000"), "", "", "", 0, ""),
				line(123456789012345d, "A", "B", "22123457", "", "", "", 12.5, true)));
		List<Line> lines = read(f);
		assertEquals("1200000000", lines.get(0).get(LoyaltyImportFile.CARD));
		assertEquals("22123456", lines.get(0).get(LoyaltyImportFile.PHONE));
		assertEquals("1500", lines.get(0).get(LoyaltyImportFile.BALANCE));
		assertFalse(lines.get(0).cardChangedByExcel);
		assertEquals("0000012345", lines.get(1).get(LoyaltyImportFile.CARD));
		assertEquals("02123456", lines.get(1).get(LoyaltyImportFile.PHONE));
		assertEquals("123456789012345", lines.get(2).get(LoyaltyImportFile.CARD), "15 digits: Excel keeps them");
		assertFalse(lines.get(2).cardChangedByExcel);
		assertEquals("12.5", lines.get(2).get(LoyaltyImportFile.BALANCE), "the decimals kept: the check refuses them");
		assertEquals("Oui", lines.get(2).get(LoyaltyImportFile.CONVERTED), "a boolean cell");
	}

	@Test
	@DisplayName("A card number cell of more than 15 digits: Excel already changed it, the line says so")
	void cardOverFifteenDigits() throws Exception {
		Path f = file(rows(header(), line(1234567890123456d, "A", "B", "22123456", "", "", "", "0", "")));
		assertTrue(read(f).get(0).cardChangedByExcel);
	}

	@Test
	@DisplayName("A date cell is read JJ/MM/AAAA; a date typed as text is kept as typed")
	void dates() throws Exception {
		Path f = file(rows(header(), line("C1", "A", "B", "22123456", "", LocalDate.of(1985, 7, 9),
				LocalDate.of(2021, 12, 31), "0", ""), line("C2", "A", "B", "22123457", "", "9/7/1985", "31/12/2021", "0",
						"")));
		List<Line> lines = read(f);
		assertEquals("09/07/1985", lines.get(0).get(LoyaltyImportFile.BIRTH_DATE));
		assertEquals("31/12/2021", lines.get(0).get(LoyaltyImportFile.ENROLLED_AT));
		assertEquals("9/7/1985", lines.get(1).get(LoyaltyImportFile.BIRTH_DATE));
	}

	@Test
	@DisplayName("The sheet Adhérents is found in any case and accents; the Instructions sheet is ignored")
	void instructionsIgnored() throws Exception {
		Map<String, List<List<Object>>> sheets = new LinkedHashMap<>();
		sheets.put("Instructions", rows(Arrays.asList("Lisez-moi", "x"), Arrays.asList("rien", "y")));
		sheets.put("ADHERENTS", rows(header(), simple("C1", "22123456", 0)));
		Path f = ImportFiles.write(dir.resolve("two.xlsx"), sheets);
		assertEquals(1, read(f).size());
	}

	@Test
	@DisplayName("The header in another case, without accents, a column after the ninth: accepted")
	void headerLoose() throws Exception {
		List<Object> h = new ArrayList<>(Arrays.asList("NUMERO DE CARTE", "nom", "prenom", "Telephone", "EMAIL",
				"date de naissance", "Date d’adhesion", "solde de points", "a deja converti des points", "Remarque"));
		Path f = file(rows(h, simple("C1", "22123456", 0)));
		assertEquals(1, read(f).size());
	}

	@Test
	@DisplayName("A wrong header stops the import at once: its column, what was expected, what was found")
	void headerWrong() throws Exception {
		List<Object> h = header();
		h.set(3, "Tél");
		LoyaltyImportException e = refusal(file(rows(h, simple("C1", "22123456", 0))));
		assertEquals(LoyaltyImportException.HEADER, e.getCode());
		assertEquals(400, e.getStatus());
		assertEquals(4, e.getParams().get("column"));
		assertEquals("Téléphone", e.getParams().get("expected"));
		assertEquals("Tél", e.getParams().get("found"));

		List<Object> swapped = header();
		swapped.set(1, "Prénom");
		swapped.set(2, "Nom");
		assertEquals(2, refusal(file(rows(swapped))).getParams().get("column"), "the order is the contract");
	}

	@Test
	@DisplayName("A missing column, or no header at all, stops the import")
	void headerMissing() throws Exception {
		List<Object> h = header();
		h.remove(8);
		LoyaltyImportException e = refusal(file(rows(h)));
		assertEquals(9, e.getParams().get("column"));
		assertEquals("—", e.getParams().get("found"));
		assertEquals(LoyaltyImportException.HEADER, refusal(file(rows())).getCode());
	}

	@Test
	@DisplayName("checkHeader reads the header only: a good one passes, a wrong one is refused")
	void checkHeader() throws Exception {
		LoyaltyImportFile.checkHeader(file(rows(header(), simple("C1", "22123456", 0))).toFile());
		List<Object> h = header();
		h.set(0, "Carte");
		Path wrong = file(rows(h));
		assertEquals(LoyaltyImportException.HEADER,
				assertThrows(LoyaltyImportException.class, () -> LoyaltyImportFile.checkHeader(wrong.toFile())).getCode());
	}

	@Test
	@DisplayName("No sheet Adhérents, an empty file, a file that is not .xlsx: each refused with its code")
	void wrongFiles() throws Exception {
		Map<String, List<List<Object>>> sheets = new LinkedHashMap<>();
		sheets.put("Feuil1", rows(header()));
		LoyaltyImportException noSheet = refusal(ImportFiles.write(dir.resolve("nosheet.xlsx"), sheets));
		assertEquals(LoyaltyImportException.NO_SHEET, noSheet.getCode());
		assertEquals("Adhérents", noSheet.getParams().get("sheet"));

		Path empty = Files.createFile(dir.resolve("empty.xlsx"));
		assertEquals(LoyaltyImportException.EMPTY, refusal(empty).getCode());

		Path csv = Files.write(dir.resolve("members.xlsx"), "Numéro de carte;Nom\n1;A\n".getBytes(StandardCharsets.UTF_8));
		assertEquals(LoyaltyImportException.NOT_XLSX, refusal(csv).getCode());
	}

	@Test
	@DisplayName("More lines than the limit: refused, with the limit (500,000) said; the lines read before stand")
	void tooManyRows() throws Exception {
		Path f = file(rows(header(), simple("C1", "22123451", 0), simple("C2", "22123452", 0),
				simple("C3", "22123453", 0), simple("C4", "22123454", 0)));
		List<Line> lines = new ArrayList<>();
		LoyaltyImportException e = assertThrows(LoyaltyImportException.class,
				() -> LoyaltyImportFile.read(f.toFile(), lines::add, 3));
		assertEquals(LoyaltyImportException.TOO_MANY_ROWS, e.getCode());
		assertEquals(500_000, e.getParams().get("max"));
		assertEquals(3, lines.size());
		assertEquals(4, LoyaltyImportFile.read(f.toFile(), l -> {
		}, 4));
	}

	@Test
	@DisplayName("The template: the sheet Adhérents with the header the import expects, no line; an Instructions sheet")
	void template() throws Exception {
		Path f = dir.resolve("template.xlsx");
		try (OutputStream out = Files.newOutputStream(f)) {
			LoyaltyImportFile.template(out);
		}
		LoyaltyImportFile.checkHeader(f.toFile());
		assertEquals(0, read(f).size());
		try (org.apache.poi.xssf.usermodel.XSSFWorkbook book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(f.toFile())) {
			assertEquals("Instructions", book.getSheetAt(1).getSheetName());
		}
	}

	@Test
	void columnOf() {
		assertEquals(0, LoyaltyImportFile.columnOf("A1"));
		assertEquals(8, LoyaltyImportFile.columnOf("I200000"));
		assertEquals(27, LoyaltyImportFile.columnOf("AB12"));
	}
}
