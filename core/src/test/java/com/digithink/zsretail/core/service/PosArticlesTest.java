package com.digithink.zsretail.core.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.inject;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import javax.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.controller.ItemAPI;
import com.digithink.zsretail.core.dto.PosArticleDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemImage;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.enumeration.ImageSource;
import com.digithink.zsretail.core.repository.ItemBarcodeRepository;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository.ItemImageRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.ItemSubFamilyRepository;
import com.digithink.zsretail.core.repository.PosItemSearchRepository;
import com.digithink.zsretail.core.repository.PosItemSearchRepository.ArticleHit;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.13.0 (POS_GROUP_VARIANTS): one tile per article. The rule (PosArticles), the search by article and the variants of a
 * tile (ItemService), and the API: a request that does not ask for articles gets the answer of before.
 */
class PosArticlesTest {

	private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
	private final List<Item> items = new ArrayList<>();
	private final List<ItemImage> images = new ArrayList<>();
	private final List<String> calls = new ArrayList<>();
	private List<ArticleHit> hits = new ArrayList<>();
	private List<Long> wordMatches = new ArrayList<>();
	private ItemService service;
	private ItemAPI api;

	@BeforeEach
	void setUp() {
		service = new ItemService();
		inject(service, "itemRepository", proxy(ItemRepository.class, (method, args) -> {
			calls.add(method);
			switch (method) {
				case "findByItemSubFamily":
				case "findByItemFamilyAndItemSubFamilyIsNull": return new ArrayList<>(items);
				case "existsByNavItemNoIsNotNull": return items.stream().anyMatch(i -> i.getNavItemNo() != null);
				case "findAllById":
					return items.stream().filter(i -> ((Collection<?>) args[0]).contains(i.getId())).collect(Collectors.toList());
				case "findByItemCode": return items.stream().filter(i -> i.getItemCode().equalsIgnoreCase((String) args[0])).findFirst();
				case "findVariantsOfNavItems":
					return items.stream().filter(i -> i.getNavItemNo() != null && ((Collection<?>) args[0]).stream()
							.anyMatch(n -> i.getNavItemNo().trim().equalsIgnoreCase((String) n))).collect(Collectors.toList());
				case "findNavItemVariants":
					return items.stream().filter(i -> i.getNavItemNo() != null && i.getNavItemNo().trim().equalsIgnoreCase((String) args[0]))
							.collect(Collectors.toList());
				default: return UNHANDLED;
			}
		}));
		inject(service, "itemBarcodeRepository", proxy(ItemBarcodeRepository.class,
				(method, args) -> "findByBarcode".equals(method) ? Optional.empty() : UNHANDLED));
		inject(service, "itemSubFamilyRepository", proxy(ItemSubFamilyRepository.class,
				(method, args) -> "findById".equals(method) ? Optional.of(new ItemSubFamily()) : UNHANDLED));
		inject(service, "itemFamilyRepository", proxy(ItemFamilyRepository.class,
				(method, args) -> "findById".equals(method) ? Optional.of(new ItemFamily()) : UNHANDLED));
		inject(service, "posItemSearchRepository", new PosItemSearchRepository(null, null) {
			@Override
			public List<Long> findIds(List<String> words, int limit) {
				calls.add("findIds");
				return wordMatches.stream().limit(limit).collect(Collectors.toList());
			}

			@Override
			public List<ArticleHit> findArticles(List<String> words, int limit) {
				calls.add("findArticles");
				return hits.stream().limit(limit).collect(Collectors.toList());
			}
		});
		api = new ItemAPI();
		ReflectionTestUtils.setField(api, "service", service);
		ReflectionTestUtils.setField(api, "generalSetupService", new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return null; // images shown, as by default
			}
		});
		ReflectionTestUtils.setField(api, "posCatalogue", new PosCatalogueService() {
			@Override
			public Found search(String q) {
				return new Found(List.of(), List.of());
			}
		});
		ReflectionTestUtils.setField(api, "itemImageRepository", proxy(ItemImageRepository.class,
				(method, args) -> "findOfItems".equals(method) ? images.stream()
						.filter(i -> ((Collection<?>) args[0]).contains(i.getItemId())).collect(Collectors.toList()) : UNHANDLED));
		ReflectionTestUtils.setField(api, "entityManager",
				proxy(EntityManager.class, (method, args) -> "detach".equals(method) ? null : UNHANDLED));
	}

	private Item item(long id, String navItemNo, String code, double price) {
		Item item = new Item();
		item.setId(id);
		item.setItemCode(code);
		item.setName("Robe");
		item.setNavItemNo(navItemNo);
		item.setUnitPrice(price);
		item.setDefaultVAT(19);
		item.setActive(true);
		items.add(item);
		return item;
	}

	/** "R1 x2" for a tile of an article, the code of an item. */
	private static List<String> read(List<?> tiles) {
		return tiles.stream().map(tile -> tile instanceof Item ? ((Item) tile).getItemCode()
				: ((PosArticleDTO) tile).getArticleNo() + " x" + ((PosArticleDTO) tile).getVariantCount()).collect(Collectors.toList());
	}

	@SuppressWarnings("unchecked")
	private static List<Object> body(org.springframework.http.ResponseEntity<?> answer) {
		assertEquals(200, answer.getStatusCodeValue());
		return (List<Object>) answer.getBody();
	}

	@Test
	@DisplayName("One tile per article where its first variant is, whatever stands between; an article of one item and an item without number stay the very item")
	void tiles() {
		item(1, "R1", "R1~001", 10);
		Item alone = item(2, "R2", "R2~001", 10);
		Item plain = item(3, null, "STAMP", 1);
		Item blank = item(4, " ", "BLANK", 1);
		item(5, " r1 ", "R1~002", 10); // the same number for SQL Server
		item(6, "R1", "R1~003", 10);

		List<Object> tiles = PosArticles.tiles(items);
		assertEquals(Arrays.asList("R1 x3", "R2~001", "STAMP", "BLANK"), read(tiles));
		assertSame(alone, tiles.get(1));
		assertSame(plain, tiles.get(2));
		assertSame(blank, tiles.get(3));
	}

	@Test
	@DisplayName("A catalogue without item numbers (EMTOP, Happyness): the same items in the same order, 20,000 of them at once")
	void noVariants() {
		LongStream.rangeClosed(1, 20_000).forEach(id -> item(id, null, "C" + id, 1));
		long start = System.nanoTime();
		assertEquals(items, PosArticles.tiles(items));
		assertTrue(System.nanoTime() - start < 2_000_000_000L, "no search in the items for each item");
	}

	@Test
	@DisplayName("The price: the same amount with VAT is one price; else \"from\" the lowest, with its own VAT")
	void prices() {
		item(1, "R1", "R1~001", 100);
		item(2, "R1", "R1~002", 100.0001); // the same amount on the screen
		PosArticleDTO tile = (PosArticleDTO) PosArticles.tiles(items).get(0);
		assertFalse(tile.isPriceVaries());
		assertEquals(100, tile.getUnitPrice());

		item(3, "R1", "R1~003", 80);
		Item noVat = item(4, "R1", "R1~004", 90); // 90 without VAT is under 80 + 19 %
		noVat.setDefaultVAT(null);
		tile = (PosArticleDTO) PosArticles.tiles(items).get(0);
		assertTrue(tile.isPriceVaries());
		assertEquals(90, tile.getUnitPrice());
		assertNull(tile.getDefaultVAT());
	}

	@Test
	@DisplayName("The clearance is the tile's only when every variant has the same one")
	void clearance() {
		for (Item item : Arrays.asList(item(1, "R1", "R1~001", 50), item(2, "R1", "R1~002", 50))) {
			item.setClearance(true);
			item.setPublicPrice(100.0);
		}
		PosArticleDTO tile = (PosArticleDTO) PosArticles.tiles(items).get(0);
		assertEquals(true, tile.getClearance());
		assertEquals(100.0, tile.getPublicPrice());

		item(3, "R1", "R1~003", 50);
		tile = (PosArticleDTO) PosArticles.tiles(items).get(0);
		assertNull(tile.getClearance());
		assertNull(tile.getPublicPrice());
	}

	@Test
	@DisplayName("A list without articles asked: the very answer of before; asked: the inactive, hidden and unpriced variants are not counted")
	void lists() throws Exception {
		item(1, "R1", "R1~001", 10);
		item(2, "R1", "R1~002", 10);
		item(3, "R1", "R1~003", 10).setActive(false);
		item(4, "R1", "R1~004", 0);
		item(5, "R1", "R1~005", 10).setShowInPos(false);
		item(6, "R2", "R2~001", 10);
		item(7, "R2", "R2~002", 10).setActive(false);

		assertEquals(json.writeValueAsString(Arrays.asList(items.get(0), items.get(1), items.get(5))),
				json.writeValueAsString(api.getBySubFamily(1L, false).getBody()));
		assertEquals(Arrays.asList("R1 x2", "R2~001"), read(body(api.getBySubFamily(1L, true))));
		assertEquals(Arrays.asList("R1 x2", "R2~001"), read(body(api.getWithoutSubFamilyForPos(1L, true))));
		assertEquals(Arrays.asList("R1~001", "R1~002", "R2~001"), read(body(api.getWithoutSubFamilyForPos(1L, false))));
		assertEquals(Arrays.asList("R1~001", "R1~002"), read(body(api.getVariantsForPos(" r1 "))), "the popup holds what the tile counts");
		assertTrue(body(api.getVariantsForPos("")).isEmpty());
		assertTrue(body(api.getVariantsForPos("NONE")).isEmpty());
	}

	@Test
	@DisplayName("The tile in JSON: no id, no item code and no barcode of a variant; the picture of the first variant that has one")
	void tileJson() throws Exception {
		item(1, "R1", "R1~001", 10).setBarcode("619");
		item(2, "R1", "R1~002", 10);
		ItemImage image = new ItemImage();
		image.setItemId(2L);
		image.setSource(ImageSource.URL);
		image.setPath("https://img/r1.jpg");
		images.add(image);

		JsonNode tile = json.readTree(json.writeValueAsString(api.getBySubFamily(1L, true).getBody())).get(0);
		assertFalse(tile.has("id") || tile.has("itemCode") || tile.has("barcode") || tile.has("stockQuantity"), tile.toString());
		assertEquals("R1", tile.get("articleNo").asText());
		assertEquals(2, tile.get("variantCount").asInt());
		assertEquals(19, tile.get("defaultVAT").asInt());
		assertEquals("https://img/r1.jpg", tile.get("imageUrl").asText());
		assertEquals(2, tile.get("imageItemId").asLong());
	}

	@Test
	@DisplayName("The search: articles by name, whole, never cut; at most 30 tiles with more; an article under two names once")
	void search() {
		for (int article = 1; article <= 32; article++) {
			for (int variant = 1; variant <= 5; variant++) {
				item(article * 100 + variant, "R" + article, "R" + article + "~" + variant, 10);
			}
			hits.add(new ArticleHit("R" + article, null));
		}
		ItemService.PosSearch found = service.searchPosArticles("robe");
		List<String> tiles = read(PosArticles.tiles(found.getItems()));
		assertEquals(30, tiles.size());
		assertEquals("R1 x5", tiles.get(0));
		assertEquals("R30 x5", tiles.get(29));
		assertTrue(found.isMore());
		assertNull(found.getExactId());
		assertFalse(calls.contains("findIds"), "the variants are not searched one by one");

		hits = new ArrayList<>(Arrays.asList(new ArticleHit("R2", null), new ArticleHit("R1", null), new ArticleHit("r2", null)));
		found = service.searchPosArticles("robe");
		assertEquals(Arrays.asList("R2 x5", "R1 x5"), read(PosArticles.tiles(found.getItems())));
		assertFalse(found.isMore());
	}

	@Test
	@DisplayName("The search: a whole code typed gives that variant first, alone; an item without number stays itself")
	void searchExact() {
		item(1, "R1", "R1~001", 10);
		item(2, "R1", "R1~002", 10);
		item(3, null, "PLAIN", 10);
		hits = Arrays.asList(new ArticleHit("R1", null), new ArticleHit(null, 3L));

		ItemService.PosSearch found = service.searchPosArticles("r1~002");
		assertEquals(Arrays.asList("R1~002", "PLAIN"), read(PosArticles.tiles(found.getItems())));
		assertEquals(2L, found.getExactId());
		assertTrue(service.searchPosArticles("r").getItems().isEmpty(), "one character: nothing, as before");
	}

	@Test
	@DisplayName("The search of a catalogue without item numbers: the search of before, asked as before")
	void searchWithoutVariants() {
		item(1, null, "A", 10);
		item(2, null, "B", 10);
		wordMatches = Arrays.asList(2L, 1L);
		assertEquals(Arrays.asList("B", "A"), read(PosArticles.tiles(service.searchPosArticles("robe").getItems())));
		assertFalse(calls.contains("findArticles"));
	}

	@Test
	@DisplayName("GET /item/pos/search: articles only when asked")
	void searchApi() throws Exception {
		item(1, "R1", "R1~001", 10);
		item(2, "R1", "R1~002", 10);
		wordMatches = Arrays.asList(1L, 2L);
		hits = Arrays.asList(new ArticleHit("R1", null));
		JsonNode before = json.readTree(json.writeValueAsString(api.searchForPos("robe", false).getBody()));
		assertEquals(json.readTree(json.writeValueAsString(items)), before.get("content"));
		assertFalse(calls.contains("findArticles"));
		JsonNode grouped = json.readTree(json.writeValueAsString(api.searchForPos("robe", true).getBody()));
		assertEquals(1, grouped.get("content").size());
		assertEquals(2, grouped.get("content").get(0).get("variantCount").asInt());
	}
}
