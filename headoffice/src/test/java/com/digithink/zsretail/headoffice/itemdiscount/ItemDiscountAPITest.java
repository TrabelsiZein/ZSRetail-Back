package com.digithink.zsretail.headoffice.itemdiscount;

import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.TODAY;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.add;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.file;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.service.ConventionCardExcel;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/** 3.12.0 (ZEN): the API of the discounts per item: its rights, the shape of its answers, the Excel files. */
class ItemDiscountAPITest {

	private final CurrentUserProvider users = mock(CurrentUserProvider.class);
	private final StoreRepository stores = mock(StoreRepository.class);
	private ItemDiscountBed bed;
	private ItemDiscountAPI api;

	@BeforeEach
	void setUp() {
		bed = new ItemDiscountBed("itemdiscountapi");
		bed.item("A", null, "100");
		bed.item("B", null, "100");
		bed.item("V~1", "V", "100");
		bed.item("V~2", "V", "80");
		UserAccount user = new UserAccount();
		user.setUsername("zen");
		user.setFullName("Responsable ZEN");
		when(users.getCurrentUser()).thenReturn(user);
		when(users.currentUserHasPermission("write:admin-item-discounts")).thenReturn(true);
		when(users.currentUserHasPermission("read:admin-headoffice-items")).thenReturn(true);
		api = new ItemDiscountAPI(bed.changes, users, stores);
	}

	@AfterEach
	void tearDown() {
		bed.close();
	}

	private static MockMultipartFile upload(Object[]... lines) {
		return new MockMultipartFile("file", "remises.xlsx", ConventionCardExcel.CONTENT_TYPE, file(lines));
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> body(ResponseEntity<?> answer) {
		return (Map<String, Object>) answer.getBody();
	}

	@Test
	@DisplayName("Without the right write:admin-item-discounts nothing is imported, changed or removed; the history asks for the Items page's")
	void rights() throws Exception {
		when(users.currentUserHasPermission("write:admin-item-discounts")).thenReturn(false);
		MockMultipartFile file = upload(line("A", 20));
		List<ResponseEntity<Object>> refused = new ArrayList<>();
		refused.add(api.preview(file, null, null, null));
		refused.add(api.export(file, null, null, null, null, new MockHttpServletResponse()));
		refused.add(api.confirm(file, TODAY, null, null, "x", false));
		refused.add(api.set(new ItemDiscountAPI.OneItem()));
		refused.add(api.remove("A", null, false));
		refused.add(api.storesWithout());
		refused.add(api.cancel(1, true));
		refused.add(api.cancelPlanned("A", TODAY.plusDays(1), true));
		refused.add(api.stores());
		assertEquals(200, api.changes(0, 10).getStatusCodeValue());
		when(users.currentUserHasPermission("read:admin-headoffice-items")).thenReturn(false);
		refused.add(api.changes(0, 10));
		refused.add(api.changeLines(1, 0, 10));
		refused.add(api.changesOf("A", 0, 10));
		for (ResponseEntity<Object> answer : refused) {
			assertEquals(403, answer.getStatusCodeValue());
			assertEquals("ITEM_DISCOUNT_FORBIDDEN", body(answer).get("code"));
		}
		assertTrue(bed.rows().isEmpty());
	}

	@Test
	@DisplayName("The preview gives the counts and 200 lines per status at most, the confirmation takes its date and fingerprint")
	void previewThenImport() throws Exception {
		Object[][] lines = new Object[250][];
		for (int i = 0; i < lines.length; i++) {
			lines[i] = i == 0 ? line("A", 20) : line("ZZ" + i, 20);
		}
		MockMultipartFile file = upload(lines);
		Map<String, Object> preview = body(api.preview(file, null, null, null));
		assertEquals(250, preview.get("lines"));
		assertEquals(249, preview.get("unknown"));
		assertEquals("ADD", preview.get("mode"));
		Map<?, ?> content = (Map<?, ?>) preview.get("content");
		assertEquals(200, ((List<?>) content.get("REFUSED")).size());
		assertEquals(1, ((List<?>) content.get("NEW")).size());
		Map<String, Object> written = body(api.confirm(file, TODAY, null, "ADD", (String) preview.get("fingerprint"), false));
		assertNotNull(written.get("changeId"));
		assertEquals(1, written.get("codesChanged"));
		assertEquals("ITEM_DISCOUNT_PREVIEW_CHANGED",
				body(api.confirm(file, TODAY, null, "ADD", (String) preview.get("fingerprint"), false)).get("code"),
				"confirmed twice by mistake");
	}

	@Test
	@DisplayName("The active stores that will not receive the discounts: an older or unknown version, or their own promotions")
	void storesWithout() throws Exception {
		when(stores.findAll()).thenReturn(Arrays.asList(store("F", "3.12.0", "LOCAL", true), store("A", "3.12.0", "HEAD_OFFICE", true),
				store("B", "3.11.0", "HEAD_OFFICE", true), store("C", null, null, true), store("D", "3.11.0", "LOCAL", false),
				store("E", "3.13.1", "HEAD_OFFICE", null)));
		List<?> answer = (List<?>) (Object) api.storesWithout().getBody();
		assertEquals(Arrays.asList("B 3.11.0 VERSION_TOO_OLD", "C null VERSION_UNKNOWN", "F 3.12.0 PROMOTIONS_NOT_HEAD_OFFICE"),
				answer.stream().map(s -> (Map<?, ?>) s).map(s -> s.get("code") + " " + s.get("appVersion") + " " + s.get("reason"))
						.collect(Collectors.toList()));
	}

	@Test
	@DisplayName("The Stores page: each store has the last change (since when), waits for it, is too old, decides itself or never"
			+ " called; [] while there never was a discount, and without a look at the stores")
	void stores() throws Exception {
		when(users.currentUserHasPermission("read:admin-headoffice-stores")).thenReturn(true);
		assertEquals(Collections.emptyList(), api.stores().getBody());
		verifyNoInteractions(stores);
		bed.imports(add(), line("A", 20));
		LocalDateTime at = LocalDateTime.of(2026, 12, 24, 10, 5, 11);
		Store received = store("B", "3.12.0", "HEAD_OFFICE", true);
		received.setItemDiscountsVersion(bed.feed.lastVersion(DataDomain.ITEM_DISCOUNTS));
		received.setItemDiscountsReceivedAt(at);
		Store before = store("A", "3.12.0", "HEAD_OFFICE", true);
		before.setItemDiscountsVersion(received.getItemDiscountsVersion() - 1);
		before.setItemDiscountsReceivedAt(at);
		when(stores.findAll()).thenReturn(Arrays.asList(store("F", null, null, true), received, before,
				store("C", "3.12.0", "HEAD_OFFICE", true), store("D", "3.11.0", "HEAD_OFFICE", true),
				store("E", "3.12.0", "LOCAL", true)));
		List<?> answer = (List<?>) (Object) api.stores().getBody();
		assertEquals("[A WAITING null, B RECEIVED 2026-12-24T10:05:11, C WAITING null, D TOO_OLD null, E NOT_FOLLOWING null,"
				+ " F UNKNOWN null]", answer.stream().map(s -> (StoreItemDiscountsState) s)
						.map(s -> s.getCode() + " " + s.getState() + " " + s.getReceivedAt()).collect(Collectors.toList()).toString());
		verify(stores).findAll();
	}

	private static Store store(String code, String version, String promotions, Boolean active) {
		Store store = new Store();
		store.setCode(code);
		store.setName("Magasin " + code);
		store.setAppVersion(version);
		store.setOwnerPromotions(promotions);
		store.setActive(active);
		return store;
	}

	@Test
	@DisplayName("One item: set, then removed; a refusal is 400 with the reason of the import")
	void oneItem() throws Exception {
		ItemDiscountAPI.OneItem item = new ItemDiscountAPI.OneItem();
		item.setCode("V");
		item.setNewPrice(new BigDecimal("50"));
		assertEquals(2, body(api.set(item)).get("codesChanged"));
		assertEquals("50.000", bed.pays("V~2"));
		assertEquals("REMOVED", ((ItemDiscountLineDTO) body(api.remove("V~1", null, false)).get("line")).getStatus().name());
		item.setNewPrice(new BigDecimal("80"));
		ResponseEntity<Object> refused = api.set(item);
		assertEquals(400, refused.getStatusCodeValue());
		assertEquals("PRICE_NOT_BELOW", body(refused).get("code"));
	}

	@Test
	@DisplayName("Cancelled: a planned discount, a change of the history; a refusal is its status with the codes concerned")
	void cancelled() throws Exception {
		ItemDiscountAPI.OneItem item = new ItemDiscountAPI.OneItem();
		item.setCode("A");
		item.setPercentage(new BigDecimal("20"));
		Object first = body(api.set(item)).get("changeId");
		item.setPercentage(new BigDecimal("30"));
		item.setStartDate(TODAY.plusDays(9));
		api.set(item);
		ResponseEntity<Object> refused = api.cancel((Long) first, true);
		assertEquals(409, refused.getStatusCodeValue());
		assertEquals("ITEM_DISCOUNT_CHANGED_SINCE", body(refused).get("code"));
		assertEquals(Arrays.asList("A"), ((Map<?, ?>) body(refused).get("params")).get("codes"));
		assertEquals(1, body(api.cancelPlanned("A", TODAY.plusDays(9), false)).get("codesChanged"));
		Map<String, Object> done = body(api.cancel((Long) first, false));
		assertNotNull(done.get("changeId"));
		assertEquals(first, done.get("cancelsId"));
		assertTrue(bed.rows().isEmpty());
	}

	@Test
	@DisplayName("The complete result as an Excel file, in the three languages; one more row per variant of different prices")
	void export() throws Exception {
		MockMultipartFile file = upload(line("A", 20), line("V", null, 50), line("B", 100), line("ZZ", 1), line("A", 20));
		for (String lang : new String[] { "fr", "en", "ar" }) {
			MockHttpServletResponse response = new MockHttpServletResponse();
			api.export(file, null, null, "REPLACE", lang, response);
			try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
				Sheet sheet = workbook.getSheetAt(0);
				int last = sheet.getLastRowNum();
				Row header = sheet.getRow(last - 7);
				assertEquals(17, header.getLastCellNum());
				assertEquals("A", sheet.getRow(last - 6).getCell(1).getStringCellValue());
				assertEquals("V~2", sheet.getRow(last - 3).getCell(2).getStringCellValue());
				assertEquals(37.5, sheet.getRow(last - 3).getCell(10).getNumericCellValue());
				if ("fr".equals(lang)) {
					assertEquals("La remise doit aller de 0 à moins de 100",
							sheet.getRow(last - 2).getCell(15).getStringCellValue());
					assertEquals("Ligne 2", sheet.getRow(last).getCell(15).getStringCellValue());
				}
			}
		}
	}

	@Test
	@DisplayName("The template is read back by the import: its header, its help sheet; a file without the columns, empty, or not Excel is refused")
	void files() throws Exception {
		for (String lang : new String[] { "fr", "en" }) {
			byte[] template = api.template(lang).getBody();
			assertEquals("ITEM_DISCOUNT_FILE_EMPTY", refusal(template), "the header is known, no line under it");
			try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(template))) {
				assertEquals(2, workbook.getNumberOfSheets());
			}
		}
		try (XSSFWorkbook workbook = new XSSFWorkbook(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
			ItemDiscountBed.row(workbook.createSheet().createRow(0), null, "Article", "Prix TTC");
			workbook.write(out);
			assertEquals("ITEM_DISCOUNT_FILE_NO_HEADER", refusal(out.toByteArray()));
		}
		assertEquals("ITEM_DISCOUNT_FILE_NOT_XLSX", refusal("a;b".getBytes()));
		assertEquals("ITEM_DISCOUNT_FILE_EMPTY", refusal(new byte[0]));
		assertEquals("ITEM_DISCOUNT_FILE_TOO_BIG", refusal(new byte[ItemDiscountFile.MAX_BYTES + 1]));
	}

	@Test
	@DisplayName("20,000 lines are read, empty rows and rows of other columns not counted; 20,001 refused; 600,000 refused at once")
	void tooManyLines() throws Exception {
		List<ItemDiscountFile.Line> lines = ItemDiscountFile.read(sheet(20_000, true));
		assertEquals(20_000, lines.size());
		assertEquals(40_000, lines.get(19_999).row, "the row as Excel shows it");
		assertEquals("ITEM_DISCOUNT_FILE_TOO_MANY_ROWS", refusal(sheet(20_001, false)));
		byte[] far = sheet(600_000, false);
		org.junit.jupiter.api.Assertions.assertTimeout(java.time.Duration.ofSeconds(10),
				() -> assertEquals("ITEM_DISCOUNT_FILE_TOO_MANY_ROWS", refusal(far)));
	}

	/** So many lines at 20 %, written in the file itself; apart: a row of another column between two of them. */
	static byte[] sheet(int lines, boolean apart) throws Exception {
		java.io.ByteArrayOutputStream plain = new java.io.ByteArrayOutputStream();
		plain.write(ItemDiscountBed.file());
		java.io.ByteArrayOutputStream file = new java.io.ByteArrayOutputStream();
		try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(plain.toByteArray()));
				java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(file)) {
			out.setLevel(9);
			for (java.util.zip.ZipEntry part = in.getNextEntry(); part != null; part = in.getNextEntry()) {
				String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
				out.putNextEntry(new java.util.zip.ZipEntry(part.getName()));
				if (part.getName().endsWith("sheet1.xml")) {
					int end = text.indexOf("</sheetData>");
					StringBuilder rows = new StringBuilder(text.substring(0, end));
					for (int i = 1, r = 2; i <= lines; i++, r++) {
						if (apart && i > 1) {
							rows.append("<row r=\"").append(r).append("\"><c r=\"F").append(r++).append("\"><v>1</v></c></row>");
						}
						rows.append("<row r=\"").append(r).append("\"><c><v>").append(700_000 + i % 1_000)
								.append("</v></c><c><v>20</v></c></row>");
					}
					text = rows.append(text.substring(end)).toString();
				}
				out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
			}
		}
		return file.toByteArray();
	}

	private static String refusal(byte[] file) {
		try {
			ItemDiscountFile.read(file);
			return null;
		} catch (ConventionException e) {
			return e.getCode();
		}
	}

	@Test
	@DisplayName("The columns in any order and in English, other columns ignored, empty rows skipped")
	void columns() throws Exception {
		try (XSSFWorkbook workbook = new XSSFWorkbook(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
			Sheet sheet = workbook.createSheet();
			ItemDiscountBed.row(sheet.createRow(1), null, "Comment", "New price incl. VAT", "ITEM NUMBER");
			ItemDiscountBed.row(sheet.createRow(2), null, "only a comment");
			ItemDiscountBed.row(sheet.createRow(4), null, "x", "1 234,5", "A");
			workbook.write(out);
			List<ItemDiscountFile.Line> lines = ItemDiscountFile.read(out.toByteArray());
			assertEquals(1, lines.size());
			assertEquals(5, lines.get(0).row);
			assertEquals(new BigDecimal("1234.500"), lines.get(0).newPrice);
		}
	}
}
