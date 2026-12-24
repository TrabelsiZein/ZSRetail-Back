package com.digithink.zsretail.headoffice.itemdiscount;

import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.TODAY;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.ZEN;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.add;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.line;
import static com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountBed.replace;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.hibernate.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.repository.ItemDiscountRepository;
import com.digithink.zsretail.core.service.ItemDiscounts;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.support.InMemoryStock;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Options;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.LinkJobRun;
import com.digithink.zsretail.store.holink.dto.PullAnswer;
import com.digithink.zsretail.store.holink.enumeration.HeadOfficeLinkState;
import com.digithink.zsretail.store.holink.enumeration.LinkJobResult;
import com.digithink.zsretail.store.holink.model.DownCursor;
import com.digithink.zsretail.store.holink.model.LinkExchange;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.scheduler.CopiesDownJob;
import com.digithink.zsretail.store.holink.scheduler.HeartbeatJob;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.ItemDiscountDownHandler;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;

/**
 * 3.12.0 (ZEN): a discount per item from the import at the head office to the price at the store (docs/modules/head-office.md,
 * "The discounts per item in the stores"). Both sides are real, each with its own H2 database: the import, the change rows,
 * their feed; the heartbeat, the puller, the handler, the prices. Only the HTTP between them is a mock calling the feed.
 */
class ItemDiscountsRoundTripTest {

	private ItemDiscountBed office;
	private ItemDiscountBed shop; // a store has the same tables for its items and discounts
	private final Map<DataDomain, DownCursor> cursors = new EnumMap<>(DataDomain.class);
	private final List<LinkExchange> exchanges = new ArrayList<>();
	private PricingService prices;
	private ItemDiscountDownHandler handler;
	private CopiesDownPuller puller;
	private HeartbeatJob heartbeat;
	private CopiesDownJob copiesDown;
	private int pulls;
	private boolean olderHeadOffice;
	/** What the last heartbeat told of the discounts the store has. */
	private Long told;
	/** The head office refuses the store: 401. */
	private boolean closed;
	/** The writes the store's database refuses: the insert of a page, after its other rows. */
	private int failures;

	@BeforeEach
	void setUp() {
		office = new ItemDiscountBed("roundtripoffice");
		shop = new ItemDiscountBed("roundtripshop");
		for (ItemDiscountBed bed : new ItemDiscountBed[] { office, shop }) {
			bed.item("A", null, "100");
			bed.item("C", null, "100");
			bed.item("N~S", "N", "100");
			bed.item("N~M", "N", "100");
		}
		// The store's prices, over its own database
		prices = new PricingService();
		InMemoryStock.set(prices, PricingService.class, "itemDiscounts", new ItemDiscounts(discounts()));

		DownCursorRepository cursorRows = mock(DownCursorRepository.class);
		when(cursorRows.findByDomain(any())).thenAnswer(call -> Optional.ofNullable(cursors.get(call.getArgument(0))));
		when(cursorRows.save(any())).thenAnswer(call -> {
			DownCursor saved = call.getArgument(0);
			cursors.put(saved.getDomain(), saved);
			return saved;
		});
		JdbcTemplate jdbc = new JdbcTemplate(shop.jdbc.getDataSource()) {
			@Override
			public <T> int[][] batchUpdate(String sql, java.util.Collection<T> rows, int size,
					ParameterizedPreparedStatementSetter<T> setter) {
				int[][] done = super.batchUpdate(sql, rows, size, setter);
				if (failures > 0 && sql.startsWith("insert")) {
					failures--;
					throw new IllegalStateException("the connection was lost");
				}
				return done;
			}
		};
		handler = new ItemDiscountDownHandler(jdbc, cursorRows, new DataSourceTransactionManager(shop.jdbc.getDataSource()));

		Store store = new Store();
		store.setId(5L);
		HeadOfficeClient client = mock(HeadOfficeClient.class);
		when(client.heartbeat()).thenAnswer(call -> {
			if (closed) {
				return HeadOfficeCallResult.failure(HeadOfficeLinkState.REFUSED, "store code or key refused by the head office");
			}
			told = handler.received();
			return HeadOfficeCallResult.online("2026-12-23T10:00:00.000+01:00")
					.withItemDiscountsVersion(olderHeadOffice ? null : office.feed.lastVersion(DataDomain.ITEM_DISCOUNTS));
		});
		when(client.pull(eq(DataDomain.ITEM_DISCOUNTS), any(), anyInt())).thenAnswer(call -> {
			pulls++;
			return PullAnswer.delivered(office.feed.pull(store, "item_discounts", call.getArgument(1), call.getArgument(2)));
		});
		LinkExchangeRepository log = mock(LinkExchangeRepository.class);
		when(log.save(any())).thenAnswer(call -> {
			exchanges.add(call.getArgument(0));
			return call.getArgument(0);
		});
		LinkExchangeLog exchangeLog = new LinkExchangeLog(log, TransactionOperations.withoutTransaction(), 30);
		puller = new CopiesDownPuller(client, Collections.singletonList(handler), cursorRows, exchangeLog,
				TransactionOperations.withoutTransaction());
		copiesDown = new CopiesDownJob(puller, 1800);
		heartbeat = new HeartbeatJob(client, new HeadOfficeLinkStatus(), exchangeLog, 180);
		InMemoryStock.set(heartbeat, HeartbeatJob.class, "itemDiscounts",
				new StaticListableBeanFactory(Collections.singletonMap("s1", handler)).getBeanProvider(ItemDiscountDownHandler.class));
		InMemoryStock.set(heartbeat, HeartbeatJob.class, "copiesDown",
				new StaticListableBeanFactory(Collections.singletonMap("s1", puller)).getBeanProvider(CopiesDownPuller.class));
		heartbeat.run();
		exchanges.clear(); // the link going online
	}

	@AfterEach
	void tearDown() {
		office.close();
		shop.close();
	}

	/** The store's table, each query in its own session. */
	private ItemDiscountRepository discounts() {
		return (ItemDiscountRepository) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { ItemDiscountRepository.class },
				(proxy, method, args) -> {
					try (Session session = shop.sessions.openSession()) {
						return method.invoke(new JpaRepositoryFactory(session).getRepository(ItemDiscountRepository.class), args);
					} catch (InvocationTargetException e) {
						throw e.getCause();
					}
				});
	}

	/** One piece at the store that day. */
	private String pays(String code, LocalDate day) {
		Item item;
		try (Session session = shop.sessions.openSession()) {
			item = session.createQuery("from Item i where i.itemCode = :code", Item.class).setParameter("code", code).getSingleResult();
		}
		PricingResult price = prices.calculateItemPrice(item, null, BigDecimal.ONE, null, prices.itemDiscountsOn(day));
		double percentage = price.getDiscountPercentage() == null ? 0 : price.getDiscountPercentage();
		return BigDecimal.valueOf(price.getUnitPrice() * (1 - percentage / 100)).setScale(3, java.math.RoundingMode.HALF_UP)
				.stripTrailingZeros().toPlainString();
	}

	private String pays(String code) {
		return pays(code, TODAY);
	}

	@Test
	@DisplayName("Imported at 20 %: the store sells at 80; a new file at 30 %: 70; removed: 100. One pull each, none without a change")
	void importedChangedRemoved() {
		assertEquals(0, pulls, "no discount at the head office: no request");
		assertEquals("100", pays("A"));
		office.imports(add(), line("A", 20));
		heartbeat.run();
		assertEquals("80", pays("A"));
		assertEquals(1, pulls);
		assertEquals("HEAD_OFFICE", shop.jdbc.queryForObject("select origin from item_discount", String.class));

		office.imports(add(), line("A", 30));
		heartbeat.run();
		assertEquals("70", pays("A"));
		heartbeat.run();
		assertEquals(2, pulls, "nothing new: no request");

		office.changes.set("A", BigDecimal.ZERO, null, new Options(TODAY, null, false), false, ZEN);
		heartbeat.run();
		assertEquals("100", pays("A"));
		assertTrue(shop.rows().isEmpty());
		assertEquals(3, exchanges.size(), "one line per page in the exchange log");
	}

	@Test
	@DisplayName("A preview, a trial and a file that changes nothing tell the stores nothing")
	void nothingWrittenNothingTold() {
		office.imports(add(), line("A", 20));
		Long version = office.feed.lastVersion(DataDomain.ITEM_DISCOUNTS);
		office.preview(add(), line("A", 50));
		office.changes.set("A", BigDecimal.TEN, null, new Options(TODAY, null, false), true, ZEN);
		office.imports(add(), line("A", 20));
		assertEquals(version, office.feed.lastVersion(DataDomain.ITEM_DISCOUNTS));
	}

	@Test
	@DisplayName("An ERP number at 20 % and one variant at 30 %: 70 and 80; a variant that arrives from the ERP after it: 80 at once")
	void numberAndVariant() {
		office.imports(add(), line("N", 20), line("N~S", 30), line("OTHER", 50));
		heartbeat.run();
		assertEquals("70", pays("N~S"));
		assertEquals("80", pays("N~M"));
		shop.item("N~XL", "N", "100");
		assertEquals("80", pays("N~XL"));
		assertEquals(1, pulls);
	}

	@Test
	@DisplayName("The discount does not wait for the item: received first, it works once the item is there")
	void beforeTheItem() {
		office.item("LATE", null, "100");
		office.imports(add(), line("LATE", 20));
		heartbeat.run();
		shop.item("LATE", null, "100");
		assertEquals("80", pays("LATE"));
	}

	@Test
	@DisplayName("20 % today, 30 % planned for tomorrow: 80 today, 70 tomorrow, without a new pull; its last day passed: 100")
	void plannedForTomorrow() {
		office.imports(add(), line("A", 20));
		office.imports(add(1, 5), line("A", 30));
		heartbeat.run();
		assertEquals("80", pays("A"));
		assertEquals("70", pays("A", TODAY.plusDays(1)));
		assertEquals("70", pays("A", TODAY.plusDays(5)));
		assertEquals("100", pays("A", TODAY.plusDays(6)));
		assertEquals(1, pulls);
		assertEquals(office.rows(), shop.rows());
	}

	@Test
	@DisplayName("A page that fails in the middle: nothing of it saved, no price changed; received whole at the next cycle")
	void failedPage() {
		office.imports(add(), line("A", 20));
		heartbeat.run();
		List<String> before = shop.rows();
		office.imports(replace(1, null), line("A", 30), line("N", 40)); // one row updated, two inserted
		failures = 1;
		assertEquals(LinkJobResult.SUCCESS, heartbeat.run().getResult(), "the heartbeat itself worked");
		assertEquals(before, shop.rows());
		assertEquals("80", pays("A", TODAY.plusDays(1)));
		assertTrue(exchanges.get(exchanges.size() - 1).getError().contains("page not applied, pulled again at the next cycle"));
		heartbeat.run();
		assertEquals(office.rows(), shop.rows());
		assertEquals("70", pays("A", TODAY.plusDays(1)));
		assertEquals("60", pays("N~M", TODAY.plusDays(1)));
	}

	@Test
	@DisplayName("The same page twice writes nothing; a row of the store's own for a code received is replaced")
	void samePageTwice() {
		shop.jdbc.update("insert into item_discount (code, percentage, start_date, origin) values ('A', 90, ?, 'LOCAL'), ('A', 5, ?,"
				+ " 'LOCAL')", TODAY, TODAY.minusDays(3));
		office.imports(add(), line("A", 20), line("N", 10));
		heartbeat.run();
		assertEquals("80", pays("A"));
		List<Map<String, Object>> rows = shop.jdbc.queryForList("select * from item_discount order by id");
		assertEquals(2, rows.size());
		cursors.clear();
		heartbeat.run();
		assertEquals(2, pulls);
		assertEquals(rows, shop.jdbc.queryForList("select * from item_discount order by id"));
	}

	@Test
	@DisplayName("1,200 codes: pages of 500, each a line of the log, no record followed one by one; the discounts written before the"
			+ " stores received them come with the start's backfill")
	void pages() {
		Object[][] lines = new Object[1200][];
		for (int i = 0; i < lines.length; i++) {
			lines[i] = line("P" + i, 20);
		}
		office.items(lines.length);
		office.imports(add(), lines);
		heartbeat.run();
		assertEquals(3, pulls);
		assertEquals(office.rows(), shop.rows());
		assertEquals(java.util.Arrays.asList(500, 500, 200),
				exchanges.stream().map(LinkExchange::getRecordCount).collect(Collectors.toList()));
		assertEquals(Collections.singletonList(DataDomain.ITEM_DISCOUNTS), puller.getDomains());
		assertTrue(puller.getTrackedDomains().isEmpty());

		// A head office whose discounts have no change rows yet
		com.digithink.zsretail.headoffice.service.CopiesDownFeed old = new com.digithink.zsretail.headoffice.service.InMemoryDownTables()
				.feed(Collections.singletonList(new ItemDiscountDownProvider(office.jdbc)));
		old.initialise();
		assertEquals(1200L, old.lastVersion(DataDomain.ITEM_DISCOUNTS));
	}

	@Test
	@DisplayName("The head office knows what the store has: told at the heartbeat that comes soon after the pull; its date moves only with"
			+ " a new change, and a store that starts again without a word keeps it")
	void toldToTheHeadOffice() {
		try (Session session = office.sessions.openSession()) {
			session.beginTransaction();
			Store store = new Store();
			store.setCode("S1");
			store.setAppVersion("3.12.0");
			store.setOwnerPromotions("HEAD_OFFICE");
			store.setApiKeyHash("x");
			store.setName("Magasin");
			session.persist(store);
			session.getTransaction().commit();
		}
		heartbeat.run();
		assertNull(told, "nothing to receive: nothing told, no query");
		office.imports(add(), line("A", 20));
		assertEquals("WAITING null", state(null, 9));
		assertTrue(heartbeat.run().isRunAgainSoon());
		assertEquals("WAITING null", state(told, 10), "it did not know before its pull");
		assertFalse(heartbeat.run().isRunAgainSoon());
		assertEquals("RECEIVED 2026-12-24T11:00", state(told, 11));
		heartbeat.run();
		assertEquals("RECEIVED 2026-12-24T11:00", state(told, 12), "the same number: the same date");
		assertEquals("RECEIVED 2026-12-24T11:00", state(null, 13));
		office.imports(add(), line("A", 30));
		assertEquals("WAITING null", state(null, 14));
		heartbeat.run();
		heartbeat.run();
		assertEquals("RECEIVED 2026-12-24T15:00", state(told, 15));
		cursors.clear();
		assertEquals(0L, handler.received());
		assertEquals("WAITING null", state(handler.received(), 16), "the store's database was replaced");
	}

	/** The store's line of the Stores page, once the head office has this number at that hour (null: nothing said). */
	private String state(Long version, int hour) {
		try (Session session = office.sessions.openSession()) {
			session.beginTransaction();
			StoreRepository rows = new JpaRepositoryFactory(session).getRepository(StoreRepository.class);
			Long id = rows.findAll().get(0).getId();
			session.clear();
			if (version != null) {
				rows.updateItemDiscounts(id, version, java.time.LocalDateTime.of(2026, 12, 24, hour, 0));
			}
			session.getTransaction().commit();
			StoreItemDiscountsState state = new StoreItemDiscountsState(rows.findById(id).get(),
					office.feed.lastVersion(DataDomain.ITEM_DISCOUNTS));
			return state.getState() + " " + state.getReceivedAt();
		}
	}

	@Test
	@DisplayName("More than ten pages: the heartbeat comes back soon until all is received, not in 3 minutes")
	void moreThanACycle() {
		office.items(5100);
		Object[][] lines = new Object[5100][];
		for (int i = 0; i < lines.length; i++) {
			lines[i] = line("P" + i, 20);
		}
		office.imports(add(), lines);
		LinkJobRun first = heartbeat.run();
		assertTrue(first.isRunAgainSoon());
		assertEquals(10, pulls);
		LinkJobRun second = heartbeat.run();
		assertTrue(second.isRunAgainSoon(), "once more, to tell the head office");
		assertFalse(heartbeat.run().isRunAgainSoon());
		assertEquals(11, pulls);
		assertEquals(5100, shop.rows().size());
	}

	@Test
	@DisplayName("An older head office tells nothing: no request at the heartbeats nor at the copies down, no error")
	void olderHeadOffice() {
		olderHeadOffice = true;
		office.imports(add(), line("A", 20));
		for (int i = 0; i < 3; i++) {
			assertEquals(LinkJobResult.SUCCESS, heartbeat.run().getResult());
			assertEquals(LinkJobResult.SUCCESS, copiesDown.run().getResult());
		}
		assertEquals(0, pulls);
		assertTrue(exchanges.isEmpty());

		olderHeadOffice = false; // updated: everything at the first pull
		heartbeat.run();
		assertEquals("80", pays("A"));
	}

	@Test
	@DisplayName("Once told, the copies down ask too: a discount written since the last heartbeat comes with \"Run now\"")
	void copiesDownRunNow() {
		office.imports(add(), line("A", 20));
		heartbeat.run();
		office.imports(add(), line("A", 30));
		assertTrue(copiesDown.run().getMessage().contains("1 applied"));
		assertEquals("70", pays("A"));
	}

	/** The steps of docs/deploy-note.md, "A head office database restored from a backup: the discounts per item". */
	private static final String CLOSE = "UPDATE ho_store SET active = 0, updated_by = 'RESTORE' WHERE active = 1";
	private static final String OPEN = "UPDATE ho_store SET active = 1, updated_by = NULL WHERE active = 0 AND updated_by = 'RESTORE'";
	private static final String LIVE = "d.start_date > CAST(GETDATE() AS date) OR ((d.end_date IS NULL OR d.end_date >="
			+ " CAST(GETDATE() AS date)) AND NOT EXISTS (SELECT 1 FROM item_discount o WHERE o.code = d.code AND o.start_date >"
			+ " d.start_date AND o.start_date <= CAST(GETDATE() AS date)))";
	private static final String EXPECTED = "SELECT COUNT(*) FROM item_discount d WHERE " + LIVE;
	private static final String MARK = "UPDATE item_discount SET origin = 'LOCAL'";
	private static final String FROM_ZERO = "DELETE FROM hol_down_cursor WHERE domain = 'ITEM_DISCOUNTS'";
	private static final String LOCK = "SELECT MAX(id) FROM item_discount WITH (TABLOCKX)";
	private static final String RECEIVED = "SELECT COUNT(*) FROM item_discount d WHERE d.origin = 'HEAD_OFFICE' AND (" + LIVE + ")";
	private static final String REMOVE = "DELETE FROM item_discount WHERE origin = 'LOCAL'";

	@Test
	@DisplayName("The head office restored from a backup: the steps of the deploy note put the store back on it, no price moves before"
			+ " the last one")
	void restoredHeadOffice() throws Exception {
		String note = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("..", "docs", "deploy-note.md")),
				java.nio.charset.StandardCharsets.UTF_8);
		for (String step : new String[] { CLOSE, OPEN, EXPECTED, MARK, FROM_ZERO, LOCK, RECEIVED, REMOVE }) {
			assertTrue(note.contains(step), step);
		}
		assertEquals("[A 20 0.., B 50 0..0, C 40 0..]", restore(false, 0));
	}

	@Test
	@DisplayName("The same when it was written again and its number passed the store's: the change the store had missed is there too")
	void restoredHeadOfficeWrittenAgain() {
		restore(true, 0);
		assertEquals("75", pays("A", TODAY.plusDays(1)));
	}

	@Test
	@DisplayName("The last step on another day: a discount ended meanwhile counts on neither side, the two numbers are the same")
	void restoredHeadOfficeAnotherDay() {
		assertEquals("[A 20 -1.., B 50 -1..-1, C 40 -1..]", restore(false, 1));
	}

	@Test
	@DisplayName("Restored without closing the stores: C, 20 % in the backup and 40 % since, goes back to 20 % at the first heartbeat")
	void restoredHeadOfficeNotClosed() {
		restored();
		heartbeat.run();
		assertEquals("80", pays("C"), "why the stores are closed first");
	}

	@Test
	@DisplayName("The stores closed then opened: the ones that were open only")
	void restoredHeadOfficeStores() {
		for (String code : new String[] { "S1", "S2", "S3" }) {
			try (Session session = office.sessions.openSession()) {
				session.beginTransaction();
				Store store = new Store();
				store.setCode(code);
				store.setName(code);
				store.setApiKeyHash("x");
				store.setActive(!"S2".equals(code));
				session.persist(store);
				session.getTransaction().commit();
			}
		}
		String open = "select code from ho_store where active = 1 order by code";
		assertEquals(2, office.jdbc.update(CLOSE));
		assertTrue(office.jdbc.queryForList(open, String.class).isEmpty());
		assertEquals(0, office.jdbc.update(CLOSE), "run twice: nothing more");
		assertEquals(2, office.jdbc.update(OPEN));
		assertEquals(java.util.Arrays.asList("S1", "S3"), office.jdbc.queryForList(open, String.class));
	}

	/** Backup: A and C at 20 %. After it, received by the store: C at 40 %, N at 40 %. Then the head office is the backup again. */
	private void restored() {
		office.imports(add(), line("A", 20), line("C", 20));
		office.imports(add(), line("C", 40), line("N", 40));
		heartbeat.run();
		assertEquals("80 60 60", pays("A") + " " + pays("C") + " " + pays("N~M"));
		office.close();
		office = new ItemDiscountBed("roundtriprestored");
		for (String code : new String[] { "A", "B", "C", "D" }) {
			office.item(code, null, "100");
		}
		office.imports(add(), line("A", 20), line("C", 20));
	}

	/** The steps, the last one so many days later; the store's rows after it. */
	private String restore(boolean writtenAgain, int days) {
		restored();
		closed = true;
		heartbeat.run();
		assertEquals("60", pays("C"), "closed: the store keeps its prices");
		office.imports(add(), line("C", 40)); // given again; N is not
		if (writtenAgain) {
			office.imports(add(1, null), line("A", 25)); // the number the store has: never asked
			office.imports(add(), line("D", 30));
		}
		office.imports(add(0, 0), line("B", 50));
		heartbeat.run();
		closed = false;
		heartbeat.run();
		assertEquals("80 80 60 60", pays("A") + " " + pays("A", TODAY.plusDays(1)) + " " + pays("C") + " " + pays("N~M"),
				"the 40 % did not move; N, and a change missed, are why the other steps are needed");

		shop.jdbc.update(MARK);
		cursors.clear(); // FROM_ZERO
		assertEquals(0, shop.jdbc.queryForObject(RECEIVED, Integer.class), "not received yet: nothing would be deleted");
		assertEquals("80 60 60", pays("A") + " " + pays("C") + " " + pays("N~M"), "the prices do not move");
		heartbeat.run();
		for (ItemDiscountBed bed : new ItemDiscountBed[] { office, shop }) { // the days that go by before the last step
			bed.jdbc.update("update item_discount set start_date = dateadd('DAY', ?, start_date), end_date = dateadd('DAY', ?, end_date)",
					-days, -days);
		}
		int expected = office.jdbc.queryForObject(EXPECTED, Integer.class);
		int received = shop.jdbc.queryForObject("select count(*) from item_discount where origin = 'HEAD_OFFICE'", Integer.class);
		assertEquals(days, received - expected, "every row received, the ended one too, is not the number of the head office");
		shop.jdbc.queryForObject(LOCK, Long.class);
		assertEquals(expected, shop.jdbc.queryForObject(RECEIVED, Integer.class));
		assertEquals("80 60 60", pays("A") + " " + pays("C") + " " + pays("N~M"));
		assertEquals(1, shop.jdbc.update(REMOVE));
		assertEquals(office.rows(), shop.rows());
		assertEquals("80 60 100", pays("A") + " " + pays("C") + " " + pays("N~M"));
		String rows = shop.rows().toString();
		office.changes.set("C", BigDecimal.TEN, null, new Options(TODAY, null, false), false, ZEN); // the next change arrives
		heartbeat.run();
		assertEquals("90", pays("C"));
		return rows;
	}

	@Test
	@DisplayName("A store without items' discounts of its head office reads nothing at the till: no version told, the table empty")
	void nothing() {
		assertNull(office.feed.lastVersion(DataDomain.ITEM_DISCOUNTS));
		assertTrue(prices.itemDiscountsOn(TODAY).none());
	}
}
