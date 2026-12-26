package com.digithink.zsretail.connector.zen.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import com.digithink.zsretail.connector.zen.client.ZenCatalogueSource;
import com.digithink.zsretail.connector.zen.client.ZenReadException;
import com.digithink.zsretail.connector.zen.client.ZenRestClient;
import com.digithink.zsretail.connector.zen.config.ZenConfig;
import com.digithink.zsretail.connector.zen.config.ZenProperties;
import com.digithink.zsretail.connector.zen.connector.ZenConnector;
import com.digithink.zsretail.connector.zen.dto.ZenBarcodeRow;
import com.digithink.zsretail.connector.zen.mapper.ZenMapper;
import com.digithink.zsretail.erp.api.ErpStoreLocation;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;
import com.digithink.zsretail.erp.api.dto.ErpCustomerDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemBarcodeDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemFamilyDTO;
import com.digithink.zsretail.erp.api.dto.ErpLocationDTO;
import com.digithink.zsretail.erp.api.dto.ErpSyncFilter;
import com.digithink.zsretail.erp.api.dto.PullOperationResult;

/**
 * 3.7.0, ZEN own stores (steps Z2 and Z3): the reads of a ZEN own store against a mock server (no live call, GET only):
 * the locations, the store's customer (its location's customerNo), the catalogue of IMPORT_CATALOGUE (the tree, the rows
 * of the store's location with the head office's rules, the barcodes from a checkpoint and those of the run's items),
 * and the connector delegating to them; without them (the franchise head office) the connector answers none, as
 * before.
 */
class ZenStoreReadsTest {

	static final String COMPANY_ID = "89c8b192-3f2e-f111-9f24-7ced8db3f120";
	static final String ROOT = "http://bc.test:7048/ZEN/api/sat/zsretail/v1.0/companies(" + COMPANY_ID + ")/";
	static final OffsetDateTime SINCE = OffsetDateTime.parse("2026-12-01T10:00:00Z");

	private RestTemplate template;
	private MockRestServiceServer server;
	private ZenRestClient client;
	private String defaultLocation = "MAG01";
	private ZenStoreReads reads;
	private final List<PullOperationResult<?>> reported = new ArrayList<>();

	@BeforeEach
	void setUp() {
		ZenProperties properties = new ZenProperties();
		properties.setBaseUrl("http://bc.test:7048/ZEN");
		properties.setCompany("ESP");
		properties.setCompanyId(COMPANY_ID);
		properties.setUsername("user");
		properties.setPassword("secret");
		properties.setDefaultVat(19);
		template = ZenConfig.restTemplate(properties);
		server = MockRestServiceServer.bindTo(template).build();
		client = new ZenRestClient(template, properties);
		ErpStoreLocation location = new ErpStoreLocation() {
			@Override
			public String defaultLocationCode() {
				return defaultLocation;
			}

			@Override
			public List<String> defaultResponsibilityCenters() {
				return Collections.emptyList();
			}

			@Override
			public String lastItemsReference() {
				return savedReference;
			}

			@Override
			public void saveLastItemsReference(String locationCode) {
				savedReference = locationCode;
				referenceSaves.add(locationCode);
			}
		};
		reads = new ZenStoreReads(client, location, properties);
	}

	/** 3.7.0: ERP_SYNC_ITEMS_REFERENCE of the test (null: empty row) and every save. */
	private String savedReference;
	private final List<String> referenceSaves = new ArrayList<>();

	/** 3.7.0: the read of the store's own row of locations with its reference. */
	static String referenceUri(String code) {
		return ROOT + "locations?$filter=code%20eq%20'" + code + "'"
				+ "&$select=code,name,customerNo,lastModifiedDateTime,stockPointLocationCode";
	}

	/** 3.7.0: the store's row of locations answering its reference (null: the field absent). */
	private void expectReference(String code, String reference) {
		server.expect(requestTo(referenceUri(code))).andExpect(method(HttpMethod.GET)).andRespond(withSuccess(
				json("{\"code\":\"" + code + "\",\"name\":\"ZEN Lac\",\"customerNo\":\"C0001\""
						+ (reference == null ? "" : ",\"stockPointLocationCode\":\"" + reference + "\"") + "}"),
				MediaType.APPLICATION_JSON));
	}

	@AfterEach
	void forgetRun() {
		ZenStoreReads.clearItemsOfThisRun();
	}

	private static String json(String rows) {
		return "{\"value\":[" + rows + "]}";
	}

	private static String stockPoint(String variant, String unitPrice, boolean clearance, String clearancePrice,
			String modified) {
		return "{\"locationCode\":\"MAG01\",\"itemNo\":\"14ZDU05\",\"variantCode\":\"" + variant
				+ "\",\"itemDescription\":\"CRAVATE\",\"familyCode\":\"ACC\",\"vatPercent\":19,\"unitPrice\":" + unitPrice
				+ ",\"clearance\":" + clearance + ",\"clearancePriceExclVAT\":" + clearancePrice
				+ ",\"stockPointBlocked\":false,\"itemBlocked\":false,\"variantBlocked\":false,"
				+ "\"lastModifiedDateTime\":\"" + modified + "\"}";
	}

	private static String barcode(String id, String itemNo, String variant, String value, String modified) {
		return "{\"id\":\"" + id + "\",\"itemNo\":\"" + itemNo + "\",\"variantCode\":\"" + variant + "\",\"barCode\":\""
				+ value + "\",\"lastModifiedDateTime\":\"" + modified + "\"}";
	}

	@Test
	@DisplayName("Items: the rows of the store's location (DEFAULT_LOCATION) mapped as on the head office, a row in"
			+ " clearance sold at its clearance price with its public price kept; the read in the communications log")
	void items() {
		expectReference("MAG01", "MAG01");
		server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'MAG01'")).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(json(stockPoint("001", "16.38655", true, "5.88235", "2026-12-02T08:00:00Z") + ","
						+ stockPoint("002", "16.38655", true, "0", "2026-12-02T09:00:00Z") + ","
						+ stockPoint("003", "16.38655", false, "5.88235", "2026-12-02T09:30:00Z")),
						MediaType.APPLICATION_JSON));

		List<ErpItemDTO> items = reads.items(null, reported::add);

		server.verify();
		assertEquals(Arrays.asList("14ZDU05~001", "14ZDU05~002", "14ZDU05~003"),
				items.stream().map(ErpItemDTO::getCode).collect(Collectors.toList()), "itemNo~variantCode");
		ErpItemDTO sale = items.get(0);
		assertEquals(0, new BigDecimal("5.88235").compareTo(sale.getUnitPrice()), "the clearance price before VAT");
		assertEquals(0, new BigDecimal("16.38655").compareTo(sale.getPublicPrice()), "the public price before VAT");
		assertEquals(19, sale.getDefaultVAT());
		assertEquals(0, new BigDecimal("16.38655").compareTo(items.get(1).getUnitPrice()), "a clearance price of 0: own");
		assertNull(items.get(1).getPublicPrice());
		assertEquals(0, new BigDecimal("16.38655").compareTo(items.get(2).getUnitPrice()), "not in clearance: own");
		assertNull(items.get(2).getPublicPrice());
		assertEquals(OffsetDateTime.parse("2026-12-02T09:30:00Z"), items.get(2).getLastModifiedAt());
		PullOperationResult<?> last = reported.get(reported.size() - 1);
		assertEquals(ROOT + "stockPoints?$filter=locationCode%20eq%20'MAG01'", last.getUrl());
		assertEquals("MAG01", ((Map<?, ?>) last.getRawResponse()).get("location"));
		assertEquals("MAG01", ((Map<?, ?>) last.getRawResponse()).get("reference"));
		assertEquals(false, ((Map<?, ?>) last.getRawResponse()).get("newReference"));
		assertEquals(3, ((Map<?, ?>) last.getRawResponse()).get("kept"));
		assertEquals(referenceUri("MAG01"), reported.get(0).getUrl(), "the reference's address reported first");
		assertTrue(referenceSaves.isEmpty(), "the store's own code, as the empty row: nothing saved");
	}

	@Test
	@DisplayName("3.13.0, a ZEN own store: no choice, first or second, is in the variant description; it stays on the item")
	void choiceNotShown() {
		expectReference("MAG01", "MAG01");
		String variant = "\"unitPrice\":10,\"sizeDescription\":\"Taille STD\",\"colorDescription\":\"Gris\",";
		server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'MAG01'")).andExpect(method(HttpMethod.GET))
				.andRespond(withSuccess(json(stockPoint("001", "10", false, "0", "2026-12-02T08:00:00Z").replace(
						"\"unitPrice\":10,", variant + "\"choiceCode\":\"001\",\"choiceDescription\":\"Premier choix\",") + ","
						+ stockPoint("002", "10", false, "0", "2026-12-02T08:00:00Z").replace("\"unitPrice\":10,",
								variant + "\"choiceCode\":\"002\",\"choiceDescription\":\"Second choix\",")),
						MediaType.APPLICATION_JSON));

		List<ErpItemDTO> items = reads.items(null, reported::add);

		assertEquals("Taille STD / Gris", items.get(0).getVariantDescription());
		assertEquals("001", items.get(0).getChoiceCode());
		assertEquals("Premier choix", items.get(0).getChoiceDescription());
		assertEquals("Taille STD / Gris", items.get(1).getVariantDescription());
		assertEquals("Second choix", items.get(1).getChoiceDescription());
	}

	@Test
	@DisplayName("Items: no DEFAULT_LOCATION is a warning, nothing read; a row of the old page (publicPrice, no"
			+ " unitPrice) fails the read as on the head office")
	void itemsRefused() {
		defaultLocation = "  ";
		assertThrows(ErpSyncWarningException.class, () -> reads.items(null, reported::add));
		server.verify();
		server.reset();

		defaultLocation = "MAG01";
		expectReference("MAG01", "MAG01");
		server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'MAG01'%20and%20lastModifiedDateTime%20ge"
				+ "%202026-12-01T10:00:00Z")).andRespond(withSuccess(
						json("{\"locationCode\":\"MAG01\",\"itemNo\":\"A\",\"variantCode\":\"1\",\"publicPrice\":19.5}"),
						MediaType.APPLICATION_JSON));
		ZenReadException failed = assertThrows(ZenReadException.class, () -> reads.items(SINCE, reported::add));
		assertEquals(ZenCatalogueSource.NO_UNIT_PRICE, failed.getMessage());
		server.verify();
	}

	@Test
	@DisplayName("Barcodes, first run: every row of barCodes, the item code with its variant, its date for the"
			+ " checkpoint (none for NAV's empty date), a blank barCode left out")
	void barcodesFirstRun() {
		server.expect(requestTo(ROOT + "barCodes?$select=id,itemNo,variantCode,barCode,lastModifiedDateTime"))
				.andRespond(withSuccess(json(barcode("b1", "14ZDU05", "001", "6191234500017", "2026-12-02T08:00:00Z")
						+ "," + barcode("b2", "14ZDU05", "002", "6191234500024", "0001-01-01T00:00:00Z") + ","
						+ barcode("b3", "14ZDU05", "003", " ", "2026-12-02T08:00:00Z")), MediaType.APPLICATION_JSON));

		List<ErpItemBarcodeDTO> barcodes = reads.barcodes(null, reported::add);

		server.verify();
		assertEquals(2, barcodes.size());
		assertEquals("14ZDU05~001", barcodes.get(0).getItemExternalId());
		assertEquals("6191234500017", barcodes.get(0).getBarcode());
		assertEquals(OffsetDateTime.parse("2026-12-02T08:00:00Z"), barcodes.get(0).getLastModifiedAt());
		assertNull(barcodes.get(1).getLastModifiedAt(), "NAV's empty date: no date");
		Map<?, ?> summary = (Map<?, ?>) reported.get(reported.size() - 1).getRawResponse();
		assertEquals(Collections.singletonMap(ZenMapper.BLANK_BARCODE, 1), summary.get("leftOut"));
		assertEquals(0, summary.get("itemsAsked"));
	}

	@Test
	@DisplayName("Barcodes from a checkpoint: the rows changed since (ge, in UTC) and every barcode of the items the"
			+ " items part got, 20 codes per GET (by itemNo), a row read twice kept once")
	void barcodesFromCheckpoint() {
		List<String> codes = IntStream.rangeClosed(1, 21).mapToObj(i -> String.format("14ZDU05~%03d", i))
				.collect(Collectors.toList());
		StringBuilder rows = new StringBuilder();
		for (int i = 1; i <= 21; i++) {
			rows.append(rows.length() == 0 ? "" : ",").append(stockPoint(String.format("%03d", i), "16.38655", false,
					"0", "2026-12-02T08:00:00Z"));
		}
		expectReference("MAG01", null);
		server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'MAG01'%20and%20lastModifiedDateTime%20ge"
				+ "%202026-12-01T10:00:00Z")).andRespond(withSuccess(json(rows.toString()), MediaType.APPLICATION_JSON));
		assertEquals(21, reads.items(SINCE, reported::add).size());
		server.verify();
		server.reset();

		server.expect(requestTo(ROOT + "barCodes?$filter=lastModifiedDateTime%20ge%202026-12-01T10:00:00Z"
				+ "&$select=id,itemNo,variantCode,barCode,lastModifiedDateTime")).andRespond(withSuccess(
						json(barcode("b1", "14ZDU05", "001", "6191234500017", "2026-12-02T08:00:00Z")),
						MediaType.APPLICATION_JSON));
		// 3.7.0: by itemNo only, the codes of one item one term in each GET
		assertEquals(ONE_ITEM, ofItems(codes.subList(0, 20)));
		assertEquals(ONE_ITEM, ofItems(codes.subList(20, 21)));
		server.expect(requestTo(ONE_ITEM)).andRespond(withSuccess(
				json(barcode("b1", "14ZDU05", "001", "6191234500017", "2026-12-02T08:00:00Z") + ","
						+ barcode("b5", "14ZDU05", "005", "6191234500055", "2026-11-02T08:00:00Z")),
				MediaType.APPLICATION_JSON));
		server.expect(requestTo(ONE_ITEM)).andRespond(withSuccess(json(""),
				MediaType.APPLICATION_JSON));

		List<ErpItemBarcodeDTO> barcodes = reads.barcodes(SINCE, reported::add);

		server.verify();
		assertEquals(Arrays.asList("6191234500017", "6191234500055"),
				barcodes.stream().map(ErpItemBarcodeDTO::getBarcode).collect(Collectors.toList()));
		Map<?, ?> summary = (Map<?, ?>) reported.get(reported.size() - 1).getRawResponse();
		assertEquals(21, summary.get("itemsAsked"));
		assertEquals(1, summary.get("sameRowTwice"));
	}

	// ─── 3.7.0: one reference point de stock (stockPointLocationCode) ─

	private static final String WHOLE_BARCODES = ROOT + "barCodes?$select=id,itemNo,variantCode,barCode,lastModifiedDateTime";
	private static final String BARCODES_SINCE = ROOT + "barCodes?$filter=lastModifiedDateTime%20ge%202026-12-01T10:00:00Z"
			+ "&$select=id,itemNo,variantCode,barCode,lastModifiedDateTime";

	private static String stockPointOf(String location, String variant) {
		return stockPoint(variant, "16.38655", false, "0", "2026-12-02T08:00:00Z").replace("\"MAG01\"",
				"\"" + location + "\"");
	}

	@Test
	@DisplayName("A new reference: its stockPoints read whole (the checkpoint ignored), the barcodes whole too, the"
			+ " reference saved only once the barcodes are read; the summary names it")
	void newReference() {
		expectReference("MAG01", "ZREF");
		server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'ZREF'")).andRespond(withSuccess(
				json(stockPointOf("ZREF", "001") + "," + stockPointOf("MAG01", "002")), MediaType.APPLICATION_JSON));

		List<ErpItemDTO> items = reads.items(SINCE, reported::add);

		server.verify();
		assertEquals(Collections.singletonList("14ZDU05~001"),
				items.stream().map(ErpItemDTO::getCode).collect(Collectors.toList()), "the reference's rows only");
		Map<?, ?> summary = (Map<?, ?>) reported.get(reported.size() - 1).getRawResponse();
		assertEquals("MAG01", summary.get("location"));
		assertEquals("ZREF", summary.get("reference"));
		assertEquals("MAG01", summary.get("lastReference"), "the empty row: the store's own code");
		assertEquals(true, summary.get("newReference"));
		assertNull(summary.get("since"), "the checkpoint ignored");
		assertTrue(referenceSaves.isEmpty(), "not saved before the barcodes are read");

		server.reset();
		server.expect(requestTo(WHOLE_BARCODES)).andRespond(withSuccess(
				json(barcode("b1", "14ZDU05", "001", "6191234500017", "2025-01-02T08:00:00Z")), MediaType.APPLICATION_JSON));
		List<ErpItemBarcodeDTO> barcodes = reads.barcodes(SINCE, reported::add);
		server.verify();
		assertEquals(1, barcodes.size(), "an old barcode of an item new to the store");
		Map<?, ?> barcodeSummary = (Map<?, ?>) reported.get(reported.size() - 1).getRawResponse();
		assertNull(barcodeSummary.get("since"));
		assertEquals("ZREF", barcodeSummary.get("newReference"));
		assertEquals(0, barcodeSummary.get("itemsAsked"));
		assertEquals(Collections.singletonList("ZREF"), referenceSaves);
	}

	@Test
	@DisplayName("The saved reference again (case and spaces ignored): from the checkpoints as before, nothing saved")
	void sameReference() {
		savedReference = "ZREF";
		expectReference("MAG01", " zref ");
		server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'zref'%20and%20lastModifiedDateTime%20ge"
				+ "%202026-12-01T10:00:00Z")).andRespond(withSuccess(json(""), MediaType.APPLICATION_JSON));
		assertTrue(reads.items(SINCE, reported::add).isEmpty());
		server.verify();
		server.reset();
		server.expect(requestTo(BARCODES_SINCE)).andRespond(withSuccess(json(""), MediaType.APPLICATION_JSON));
		reads.barcodes(SINCE, reported::add);
		server.verify();
		assertTrue(referenceSaves.isEmpty());
	}

	@Test
	@DisplayName("A new reference whose barcodes read fails: nothing saved, the next run reads everything again")
	void newReferenceBarcodesFail() {
		for (int run = 0; run < 2; run++) {
			server.reset();
			expectReference("MAG01", "ZREF");
			server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'ZREF'")).andRespond(withSuccess(
					json(stockPointOf("ZREF", "001")), MediaType.APPLICATION_JSON));
			server.expect(requestTo(WHOLE_BARCODES)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
			reads.items(SINCE, reported::add);
			assertThrows(ZenReadException.class, () -> reads.barcodes(SINCE, reported::add));
			server.verify();
			assertTrue(referenceSaves.isEmpty(), "run " + run);
		}
	}

	@Test
	@DisplayName("Back to the store's own code (blank in BC) after a reference: read whole, the own code saved")
	void backToOwnCode() {
		savedReference = "ZREF";
		expectReference("MAG01", " ");
		server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'MAG01'")).andRespond(withSuccess(
				json(stockPointOf("MAG01", "001")), MediaType.APPLICATION_JSON));
		server.expect(requestTo(WHOLE_BARCODES)).andRespond(withSuccess(json(""), MediaType.APPLICATION_JSON));
		assertEquals(1, reads.items(SINCE, reported::add).size());
		reads.barcodes(SINCE, reported::add);
		server.verify();
		assertEquals(Collections.singletonList("MAG01"), referenceSaves);
	}

	@Test
	@DisplayName("An extension older than 1.0.0.4 (400 naming stockPointLocationCode), or the store not in locations:"
			+ " the store's own code from the checkpoint; another 400 fails the read")
	void olderExtension() {
		server.expect(requestTo(referenceUri("MAG01"))).andRespond(withStatus(HttpStatus.BAD_REQUEST)
				.contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"code\":\"BadRequest\",\"message\":\"Could not"
						+ " find a property named 'stockPointLocationCode' on type 'Microsoft.NAV.location'.\"}}"));
		server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'MAG01'%20and%20lastModifiedDateTime%20ge"
				+ "%202026-12-01T10:00:00Z")).andRespond(withSuccess(json(""), MediaType.APPLICATION_JSON));
		reads.items(SINCE, reported::add);
		server.verify();
		assertEquals("MAG01", ((Map<?, ?>) reported.get(reported.size() - 1).getRawResponse()).get("reference"));
		server.reset();

		server.expect(requestTo(referenceUri("MAG01"))).andRespond(withSuccess(json(""), MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'MAG01'%20and%20lastModifiedDateTime%20ge"
				+ "%202026-12-01T10:00:00Z")).andRespond(withSuccess(json(""), MediaType.APPLICATION_JSON));
		reads.items(SINCE, reported::add);
		server.verify();
		server.reset();

		server.expect(requestTo(referenceUri("MAG01"))).andRespond(withStatus(HttpStatus.BAD_REQUEST)
				.contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"message\":\"Something else\"}}"));
		assertThrows(ZenReadException.class, () -> reads.items(SINCE, reported::add));
		server.verify();
		assertTrue(referenceSaves.isEmpty());
	}

	/** 3.7.0: the barcodes of the item 14ZDU05, every variant (itemNo only: no variantCode in the filter). */
	private static final String ONE_ITEM = ROOT + "barCodes?$filter=itemNo%20eq%20'14ZDU05'"
			+ "&$select=id,itemNo,variantCode,barCode,lastModifiedDateTime";

	@Test
	@DisplayName("3.7.0: two variants of one item asked as one itemNo term; Business Central answers a variant not asked"
			+ " too: kept, the import puts it on its own variant or leaves it out (item not in this store)")
	void barcodesOfVariantNotAsked() {
		expectReference("MAG01", null);
		server.expect(requestTo(ROOT + "stockPoints?$filter=locationCode%20eq%20'MAG01'%20and%20lastModifiedDateTime%20ge"
				+ "%202026-12-01T10:00:00Z")).andRespond(withSuccess(json(stockPoint("001", "16.38655", false, "0",
						"2026-12-02T08:00:00Z") + "," + stockPoint("002", "16.38655", false, "0", "2026-12-02T08:00:00Z")),
						MediaType.APPLICATION_JSON));
		assertEquals(2, reads.items(SINCE, reported::add).size());
		server.verify();
		server.reset();
		server.expect(requestTo(BARCODES_SINCE)).andRespond(withSuccess(json(""), MediaType.APPLICATION_JSON));
		server.expect(requestTo(ONE_ITEM)).andRespond(withSuccess(json(barcode("b1", "14ZDU05", "001", "6191234500017",
				"2026-11-02T08:00:00Z") + "," + barcode("b2", "14ZDU05", "002", "6191234500024", "2026-11-02T08:00:00Z")
				+ "," + barcode("b3", "14ZDU05", "003", "6191234500031", "2026-11-02T08:00:00Z")),
				MediaType.APPLICATION_JSON));

		List<ErpItemBarcodeDTO> barcodes = reads.barcodes(SINCE, reported::add);

		server.verify();
		assertEquals(Arrays.asList("14ZDU05~001", "14ZDU05~002", "14ZDU05~003"),
				barcodes.stream().map(ErpItemBarcodeDTO::getItemExternalId).collect(Collectors.toList()));
		Map<?, ?> summary = (Map<?, ?>) reported.get(reported.size() - 1).getRawResponse();
		assertEquals(2, summary.get("itemsAsked"));
		assertEquals(3, summary.get("readForItems"));
	}

	private static String ofItems(List<String> codes) {
		return UriComponentsBuilder.fromHttpUrl(ROOT + "barCodes")
				.queryParam("$filter", ZenRestClient.barcodesOfItemsFilter(codes))
				.queryParam("$select", ZenBarcodeRow.FIELDS).build().encode().toUri().toString();
	}

	@Test
	@DisplayName("A level of the tree: itemCategories read whole, the families kept with their catégorie")
	void families() {
		server.expect(requestTo(ROOT + "itemCategories")).andRespond(withSuccess(json(
				"{\"code\":\"VET\",\"description\":\"Vetements\",\"parentCategory\":\"\",\"indentation\":0},"
						+ "{\"code\":\"ACC\",\"description\":\"Accessoires\",\"parentCategory\":\"VET\",\"indentation\":1}"),
				MediaType.APPLICATION_JSON));

		List<ErpItemFamilyDTO> families = reads.level("familles", c -> c.getFamilies(), reported::add);

		server.verify();
		assertEquals(1, families.size());
		assertEquals("ACC", families.get(0).getCode());
		assertEquals("VET", families.get(0).getCategoryExternalId());
		assertEquals(ROOT + "itemCategories", reported.get(reported.size() - 1).getUrl());
	}

	@Test
	@DisplayName("Locations: every store of the API, its fields selected; a blank code and the same code twice left out,"
			+ " none marked as the default")
	void locations() {
		server.expect(requestTo(ROOT + "locations?$select=code,name,customerNo,lastModifiedDateTime")).andRespond(
				withSuccess(json("{\"code\":\"MAG01\",\"name\":\"ZEN Lac\",\"customerNo\":\"C0001\"},"
						+ "{\"code\":\"mag01\",\"name\":\"double\"},{\"code\":\" \",\"name\":\"blank\"},"
						+ "{\"code\":\"MAG02\",\"name\":\"ZEN Menzah\"}"), MediaType.APPLICATION_JSON));

		List<ErpLocationDTO> locations = reads.locations(reported::add);

		server.verify();
		assertEquals(Arrays.asList("MAG01", "MAG02"),
				locations.stream().map(ErpLocationDTO::getCode).collect(Collectors.toList()));
		assertEquals("ZEN Lac", locations.get(0).getName());
	}

	@Test
	@DisplayName("The customer: customerNo of the store's row of locations, then customers by number; blocked All: not"
			+ " active")
	void customer() {
		server.expect(requestTo(ROOT + "locations?$filter=code%20eq%20'MAG01'"
				+ "&$select=code,name,customerNo,lastModifiedDateTime")).andRespond(withSuccess(
						json("{\"code\":\"MAG01\",\"name\":\"ZEN Lac\",\"customerNo\":\" C0001 \"}"),
						MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "customers?$filter=number%20eq%20'C0001'")).andRespond(withSuccess(
				json("{\"number\":\"C0001\",\"name\":\"ZEN LAC\",\"blocked\":\"_x0020_\","
						+ "\"lastModifiedDateTime\":\"2026-11-30T10:00:00Z\"}"), MediaType.APPLICATION_JSON));

		List<ErpCustomerDTO> customers = reads.customers(reported::add);

		server.verify();
		assertEquals(1, customers.size());
		assertEquals("C0001", customers.get(0).getCode());
		assertEquals("ZEN LAC", customers.get(0).getName());
		assertTrue(customers.get(0).getActive());
		assertEquals("C0001", ((Map<?, ?>) reported.get(reported.size() - 1).getRawResponse()).get("customerNo"));
	}

	@Test
	@DisplayName("The customer: no DEFAULT_LOCATION, or a location without customerNo: no row, nothing else read")
	void noCustomer() {
		defaultLocation = null;
		assertTrue(reads.customers(reported::add).isEmpty());
		server.verify();

		defaultLocation = "MAG09";
		server.expect(requestTo(ROOT + "locations?$filter=code%20eq%20'MAG09'"
				+ "&$select=code,name,customerNo,lastModifiedDateTime")).andRespond(withSuccess(
						json("{\"code\":\"MAG09\",\"name\":\"sans client\",\"customerNo\":\"\"}"),
						MediaType.APPLICATION_JSON));
		assertTrue(reads.customers(reported::add).isEmpty());
		server.verify();
	}

	@Test
	@DisplayName("The customer: Business Central refusing the filter on number (400 \"is not filterable\"), the page read"
			+ " whole and that number kept; another error thrown")
	void customerNotFilterable() {
		server.expect(requestTo(ROOT + "locations?$filter=code%20eq%20'MAG01'"
				+ "&$select=code,name,customerNo,lastModifiedDateTime")).andRespond(withSuccess(
						json("{\"code\":\"MAG01\",\"customerNo\":\"C0001\"}"), MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "customers?$filter=number%20eq%20'C0001'")).andRespond(
				withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
						.body("{\"error\":{\"message\":\"The property 'number' is not filterable.\"}}"));
		server.expect(requestTo(ROOT + "customers")).andRespond(withSuccess(json(
				"{\"number\":\"C0002\",\"name\":\"autre\"},{\"number\":\"C0001\",\"name\":\"ZEN LAC\",\"blocked\":\"All\"}"),
				MediaType.APPLICATION_JSON));

		List<ErpCustomerDTO> customers = reads.customers(reported::add);

		server.verify();
		assertEquals(1, customers.size());
		assertFalse(customers.get(0).getActive(), "blocked All");
		assertEquals(Boolean.TRUE, ((Map<?, ?>) reported.get(reported.size() - 1).getRawResponse()).get("wholePage"));

		server.reset();
		server.expect(requestTo(ROOT + "locations?$filter=code%20eq%20'MAG01'"
				+ "&$select=code,name,customerNo,lastModifiedDateTime")).andRespond(withSuccess(
						json("{\"code\":\"MAG01\",\"customerNo\":\"C0001\"}"), MediaType.APPLICATION_JSON));
		server.expect(requestTo(ROOT + "customers?$filter=number%20eq%20'C0001'"))
				.andRespond(withStatus(HttpStatus.UNAUTHORIZED));
		assertThrows(ZenReadException.class, () -> reads.customers(reported::add));
	}

	@Test
	@DisplayName("The connector: on a ZEN own store its fetches are the store's reads; without them (the franchise head"
			+ " office) every catalogue, location and customer fetch answers none, nothing read")
	void connector() {
		ZenConnector headOffice = new ZenConnector(null, null);
		ErpSyncFilter filter = new ErpSyncFilter();
		assertTrue(headOffice.fetchItemCategories(filter).isEmpty());
		assertTrue(headOffice.fetchItemFamilies(filter).isEmpty());
		assertTrue(headOffice.fetchItemSubFamilies(filter).isEmpty());
		assertTrue(headOffice.fetchItemSections(filter).isEmpty());
		assertTrue(headOffice.fetchItems(filter).isEmpty());
		assertTrue(headOffice.fetchItemBarcodes(filter).isEmpty());
		assertTrue(headOffice.fetchLocations(filter).isEmpty());
		assertTrue(headOffice.fetchCustomers(filter).isEmpty());
		assertNull(headOffice.getLastPullOperationResult());
		server.verify();
		server.reset();

		ZenConnector store = new ZenConnector(null, null, reads);
		server.expect(requestTo(ROOT + "locations?$select=code,name,customerNo,lastModifiedDateTime"))
				.andRespond(withSuccess(json("{\"code\":\"MAG01\",\"name\":\"ZEN Lac\"}"), MediaType.APPLICATION_JSON));
		assertEquals(1, store.fetchLocations(filter).size());
		assertEquals(ROOT + "locations?$select=code,name,customerNo,lastModifiedDateTime",
				store.getLastPullOperationResult().getUrl());
		store.clearLastPullOperationResult();
		server.verify();
	}
}
