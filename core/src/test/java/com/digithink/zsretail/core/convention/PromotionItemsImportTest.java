package com.digithink.zsretail.core.convention;

import static com.digithink.zsretail.core.convention.ConventionCardExcelTest.xlsx;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.PromotionItemsImportAPI;
import com.digithink.zsretail.core.dto.ItemLookupLineDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemBarcode;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.repository.ItemBarcodeRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.service.PromotionItemsImport;

/**
 * 3.10.0: PromotionItemsImport and its API over the real repositories (ConventionTestBed: H2): the order ERP item number,
 * item code, barcode; each reason of a refused line; the files refused whole; nothing written.
 */
class PromotionItemsImportTest {

	private static final Object[] HEADER = { "Désignation", "N° d'article" };

	private final ConventionTestBed bed = new ConventionTestBed();
	private PromotionItemsImport itemsImport;

	@BeforeEach
	void items() {
		bed.tx(() -> {
			item("70061~S", "70061", "Taille S", true, ItemType.PRODUCT, "6190000000001");
			item("70061~M", "70061", "Taille M", true, ItemType.PRODUCT, "6190000000002");
			item("70061~X", "70061", "Taille X", false, ItemType.PRODUCT, "6190000000003");
			item("OLD~S", "OLDNAV", "Taille S", false, ItemType.PRODUCT, null);
			// the code of one item is the ERP number of another: the ERP number first
			item("CLASH", null, null, true, ItemType.PRODUCT, "CLASH-BAR");
			item("CLASH~1", "CLASH", null, true, ItemType.PRODUCT, null);
			// the code of one item is the barcode of another: the code first
			item("6190000000009", null, null, true, ItemType.PRODUCT, "00042");
			item("OTHER", null, null, null, null, "6190000000009");
			item("PACK-1", null, null, true, ItemType.PACKAGE, null);
			return null;
		});
		itemsImport = with(false);
	}

	@AfterEach
	void close() {
		bed.close();
	}

	private PromotionItemsImport with(boolean ownedByHeadOffice) {
		JpaRepositoryFactory repositories = new JpaRepositoryFactory(bed.session);
		return new PromotionItemsImport(repositories.getRepository(ItemRepository.class),
				repositories.getRepository(ItemBarcodeRepository.class), new ApplicationModeService() {
					@Override
					public boolean isPromotionsOwnedByHeadOffice() {
						return ownedByHeadOffice;
					}
				});
	}

	private void item(String code, String nav, String variant, Boolean active, ItemType type, String barcode) {
		Item item = new Item();
		item.setItemCode(code);
		item.setNavItemNo(nav);
		item.setName("Article " + code);
		item.setVariantDescription(variant);
		item.setActive(active);
		item.setType(type);
		bed.session.persist(item);
		if (barcode != null) {
			ItemBarcode row = new ItemBarcode();
			row.setItem(item);
			row.setBarcode(barcode);
			bed.session.persist(row);
		}
	}

	private Map<String, Object> read(Object... values) {
		Object[][] rows = new Object[values.length + 1][];
		rows[0] = HEADER;
		for (int i = 0; i < values.length; i++) {
			rows[i + 1] = new Object[] { "x", values[i] };
		}
		return bed.tx(() -> itemsImport.read(xlsx(rows)));
	}

	@SuppressWarnings("unchecked")
	private static List<String> accepted(Map<String, Object> answer) {
		return ((List<ItemLookupLineDTO>) answer.get("items")).stream()
				.map(l -> l.getKind() + " " + l.getCode() + " " + l.getVariantCount()).collect(Collectors.toList());
	}

	@SuppressWarnings("unchecked")
	private static List<String> refused(Map<String, Object> answer) {
		return ((List<Map<String, Object>>) answer.get("refused")).stream().map(r -> r.get("row") + " " + r.get("number")
				+ " " + r.get("reason") + (r.containsKey("firstRow") ? " " + r.get("firstRow") : ""))
				.collect(Collectors.toList());
	}

	private static void refusedWhole(String code, byte[] file, PromotionItemsImport itemsImport) {
		ConventionException e = assertThrows(ConventionException.class, () -> itemsImport.read(file));
		assertEquals(code, e.getCode(), e.getMessage());
	}

	@Test
	@DisplayName("An ERP item number is every active variant of it, then an item code, then a barcode; a text or a number")
	void order() {
		Map<String, Object> answer = read("70061", "70061~M", 6190000000001.0, "CLASH", "CLASH-BAR", 6190000000009.0,
				"00042 ", "OTHER");
		assertEquals(Arrays.asList("NAV_ITEM 70061 2", "ROW 70061~M 1", "ROW 70061~S 1", "NAV_ITEM CLASH 1", "ROW CLASH 1",
				"ROW 6190000000009 1", "ROW OTHER 1"), accepted(answer));
		// 00042 is the barcode of the item of line 7
		assertEquals(Collections.singletonList("8 00042 DUPLICATE_IN_FILE 7"), refused(answer));
		assertEquals(8, answer.get("lines"));
		assertEquals(7, answer.get("accepted"));
	}

	@Test
	@DisplayName("Each reason of a refused line; the first of two equal values is kept")
	void reasons() {
		Map<String, Object> answer = read("CLASH-BAR", "", 1234567890123456.0, "1,23E+15", "nowhere", "NOWHERE", "clash-bar",
				"6190000000003", "OLDNAV", "PACK-1", 42);
		assertEquals(Collections.singletonList("ROW CLASH 1"), accepted(answer));
		assertEquals(Arrays.asList("3  EMPTY", "4 1234567890123456 CHANGED_BY_EXCEL", "5 1,23E+15 CHANGED_BY_EXCEL",
				"6 nowhere NOT_FOUND", "7 NOWHERE DUPLICATE_IN_FILE 6", "8 clash-bar DUPLICATE_IN_FILE 2",
				"9 6190000000003 NOT_AVAILABLE", "10 OLDNAV NOT_AVAILABLE", "11 PACK-1 NOT_AVAILABLE", "12 42 NOT_FOUND"),
				refused(answer));
	}

	@Test
	@DisplayName("2,000 lines are read, 2,001 refused whole; an empty file, only a header, another format, no header, too big")
	void files() {
		Object[] values = new Object[PromotionItemsImport.MAX_ROWS];
		for (int i = 0; i < values.length; i++) {
			values[i] = "X" + i;
		}
		assertEquals(2000, read(values).get("lines"));

		Object[][] rows = new Object[2002][];
		Arrays.setAll(rows, i -> i == 0 ? HEADER : new Object[] { null, "X" + i });
		refusedWhole("PROMOTION_IMPORT_TOO_MANY_ROWS", xlsx(rows), itemsImport);
		refusedWhole("PROMOTION_IMPORT_EMPTY", new byte[0], itemsImport);
		refusedWhole("PROMOTION_IMPORT_EMPTY", xlsx(), itemsImport);
		refusedWhole("PROMOTION_IMPORT_EMPTY", xlsx(HEADER, null, new Object[] { " " }), itemsImport);
		refusedWhole("PROMOTION_IMPORT_NOT_XLSX", "Article;1".getBytes(), itemsImport);
		refusedWhole("PROMOTION_IMPORT_NO_HEADER", xlsx(new Object[] { "70061" }, new Object[] { "CLASH" }), itemsImport);
		refusedWhole("PROMOTION_IMPORT_TOO_BIG", new byte[PromotionItemsImport.MAX_BYTES + 1], itemsImport);
	}

	@Test
	@DisplayName("The template in French and English is recognised, its column formatted as text")
	void template() throws Exception {
		for (boolean english : new boolean[] { false, true }) {
			try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(PromotionItemsImport.template(english)))) {
				Sheet sheet = workbook.getSheetAt(0);
				String header = sheet.getRow(0).getCell(0).getStringCellValue();
				assertEquals(english ? "Item number" : "Numéro d'article", header);
				assertEquals("@", sheet.getColumnStyle(0).getDataFormatString());
				assertEquals(1, accepted(bed.tx(() -> itemsImport.read(xlsx(new Object[] { header }, new Object[] { "OTHER" }))))
						.size());
			}
		}
	}

	@Test
	@DisplayName("The API: {error, code, params} of a refusal; 409 when the promotions are the head office's")
	void api() throws Exception {
		MockMultipartFile file = new MockMultipartFile("file", "a.xlsx", null, xlsx(HEADER, new Object[] { null, "OTHER" }));
		assertEquals(200, new PromotionItemsImportAPI(itemsImport).read(file).getStatusCodeValue());

		ResponseEntity<?> bad = new PromotionItemsImportAPI(itemsImport).read(new MockMultipartFile("file", new byte[] { 1 }));
		assertEquals(400, bad.getStatusCodeValue());
		assertEquals("PROMOTION_IMPORT_NOT_XLSX", ((Map<?, ?>) bad.getBody()).get("code"));
		assertTrue(((Map<?, ?>) bad.getBody()).containsKey("params"));

		ResponseEntity<?> owned = new PromotionItemsImportAPI(with(true)).read(file);
		assertEquals(409, owned.getStatusCodeValue());
		assertEquals("PROMOTION_OWNED_BY_HEAD_OFFICE", ((Map<?, ?>) owned.getBody()).get("code"));
	}
}
