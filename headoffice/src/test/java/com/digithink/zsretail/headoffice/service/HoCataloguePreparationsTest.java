package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.core.repository.ItemBarcodeRepository;
import com.digithink.zsretail.core.repository.ItemCompositionRepository;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.ItemSubFamilyRepository;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.headoffice.dto.CataloguePreparationDTO;
import com.digithink.zsretail.headoffice.model.HoCataloguePreparation;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoCataloguePreparationRepository;
import com.digithink.zsretail.headoffice.repository.HoDownChangeRepository;
import com.digithink.zsretail.headoffice.repository.HoDownSequenceRepository;
import com.digithink.zsretail.headoffice.repository.HoPriceListLineRepository;
import com.digithink.zsretail.headoffice.repository.HoStockPointItemRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

/**
 * 3.12.0: a store's large catalogue recorded in the background, on H2 with real transactions and the real SQL. Point 1 has the
 * items 1 to 250, point 2 the items 201 to 350, each item one barcode; blocks of 100 items.
 */
class HoCataloguePreparationsTest {

	private static final int BLOCK = 100;

	private static AnnotationConfigApplicationContext context;
	private static JdbcTemplate jdbc;
	private TransactionTemplate transaction;
	private HoCataloguePreparationRepository waiting;
	private CopiesDownFeed feed;
	private HoCatalogueService catalogue;
	private HoCataloguePreparations preparations;
	private Store store;

	@BeforeAll
	static void start() {
		context = JpaContext.start("catalogue-preparations", "headoffice", Collections.emptyMap());
		jdbc = context.getBean(JdbcTemplate.class);
		jdbc.update("insert into item (item_code, name, active, show_in_pos, erp_external_id) select 'I' || lpad(x, 5, '0'), 'n',"
				+ " true, true, x from system_range(1, 350)");
		jdbc.update("insert into item_barcode (barcode, item_id, active) select 'B' || i.item_code, i.id, true from item i");
	}

	@AfterAll
	static void close() {
		context.close();
	}

	@BeforeEach
	void setUp() throws Exception {
		transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
		waiting = context.getBean(HoCataloguePreparationRepository.class);
		catalogue = spy(new HoCatalogueService(context.getBean(ItemFamilyRepository.class),
				context.getBean(ItemSubFamilyRepository.class), context.getBean(ItemRepository.class),
				context.getBean(ItemBarcodeRepository.class), context.getBean(ItemCompositionRepository.class),
				context.getBean(HoPriceListLineRepository.class), () -> feed, transaction,
				context.getBean(HoStockPointItemRepository.class), context.getBean(StoreRepository.class)));
		feed = new CopiesDownFeed(context.getBean(HoDownChangeRepository.class), context.getBean(HoDownSequenceRepository.class),
				Collections.singletonList(catalogue), transaction, transaction);
		feed.setBatch(new JdbcDownChangeBatch(jdbc));
		preparations = started();
		jdbc.update("insert into ho_stock_point_item (stock_point_id, item_id, name, unit_price, active)"
				+ " select 1, i.id, 'n', 1, true from item i where i.item_code <= 'I00250'");
		jdbc.update("insert into ho_stock_point_item (stock_point_id, item_id, name, unit_price, active)"
				+ " select 2, i.id, 'n', 2, true from item i where i.item_code > 'I00200'");
		Store created = new Store();
		created.setCode("S1");
		created.setName("Store 1");
		created.setApiKeyHash("x");
		created.setStockPointId(1L);
		store = context.getBean(StoreRepository.class).save(created);
	}

	@AfterEach
	void tearDown() {
		preparations.stop();
		for (String table : Arrays.asList("ho_catalogue_preparation", "ho_down_change", "ho_down_sequence", "ho_stock_point_item",
				"ho_store")) {
			jdbc.update("delete from " + table);
		}
	}

	/** True: the service's own thread works, as in the application; false: a test runs the blocks itself. */
	private boolean alone;

	/** A head office's service; its thread only when {@link #alone}. */
	private HoCataloguePreparations started() {
		HoCataloguePreparations service = new HoCataloguePreparations(waiting, context.getBean(HoStockPointItemRepository.class),
				context.getBean(StoreRepository.class), provider(() -> catalogue), provider(() -> feed),
				context.getBean(PlatformTransactionManager.class)) {
			@Override
			void wake() {
				if (alone) {
					super.wake();
				} // else the test calls run()
			}
		};
		service.blockItems = BLOCK;
		catalogue.setPreparations(service);
		return service;
	}

	@SuppressWarnings("unchecked")
	private static <T> ObjectProvider<T> provider(Supplier<T> value) {
		ObjectProvider<T> provider = mock(ObjectProvider.class);
		when(provider.getObject()).thenAnswer(call -> value.get());
		return provider;
	}

	private int changePoint(Long previous, Long next) {
		return transaction.execute(status -> catalogue.storeStockPointChanged(store.getId(), previous, next));
	}

	private long recorded() {
		return jdbc.queryForObject("select count(*) from ho_down_change where store_id = " + store.getId(), Long.class);
	}

	/** Every record the store receives, page after page, from the start. */
	private List<String> received() {
		List<String> codes = new ArrayList<>();
		String cursor = "";
		CopiesDownAnswerDTO page;
		do {
			page = feed.pull(store, "CATALOGUE", cursor, 70);
			assertNull(page.getPreparing());
			page.getRecords().forEach(copy -> codes.add(copy.toString()));
			cursor = page.getCursor();
		} while (page.isMore());
		return codes;
	}

	private void waitUntil(java.util.function.BooleanSupplier done) throws InterruptedException {
		long until = System.currentTimeMillis() + 10_000;
		while (!done.getAsBoolean() && System.currentTimeMillis() < until) {
			Thread.sleep(20);
		}
		assertTrue(done.getAsBoolean(), "not reached in 10 s");
	}

	private void failAt(int block) {
		int[] calls = { 0 };
		org.mockito.Mockito.doAnswer(call -> {
			Object done = call.callRealMethod();
			if (++calls[0] == block) {
				throw new IllegalStateException("the power goes off");
			}
			return done;
		}).when(catalogue).recordPointItems(anyLong(), any(), anyLong(), anyLong());
	}

	@Test
	@DisplayName("The request records nothing; the store waits, without a record nor a moved cursor; then it receives every item and"
			+ " barcode once")
	void inTheBackground() {
		assertEquals(0, changePoint(null, 1L));
		assertEquals(0, recorded(), "nothing written in the request");
		CataloguePreparationDTO state = preparations.states().get(store.getId());
		assertEquals(0, state.getDone());
		assertEquals(250, state.getTotal());
		CopiesDownAnswerDTO wait = feed.pull(store, "CATALOGUE", "5", 500);
		assertEquals(Boolean.TRUE, wait.getPreparing());
		assertTrue(wait.isMore());
		assertEquals("5", wait.getCursor(), "the cursor sent, unchanged");
		assertTrue(wait.getRecords().isEmpty() && wait.getRemoved().isEmpty());

		preparations.run();
		assertFalse(preparations.isPreparing(store.getId()));
		assertTrue(preparations.states().isEmpty());
		assertEquals(500, recorded());
		List<String> codes = received();
		assertEquals(500, codes.size());
		assertEquals(500, codes.stream().distinct().count());
	}

	@Test
	@DisplayName("Stopped in the middle: nothing of the block that failed is kept, the store still waits, the reason is on the row; a"
			+ " new start goes on after the last block, no item recorded twice")
	void goesOnAfterARestart() {
		changePoint(null, 1L);
		failAt(2);
		preparations.run();
		assertEquals(2 * BLOCK, recorded(), "the first block only, its items and barcodes");
		CataloguePreparationDTO state = preparations.states().get(store.getId());
		assertEquals(BLOCK, state.getDone());
		assertTrue(state.getFailure().contains("the power goes off"), state.getFailure());
		assertEquals(Boolean.TRUE, feed.pull(store, "CATALOGUE", "", 500).getPreparing(), "half a catalogue is never sent");

		preparations.stop();
		reset(catalogue);
		preparations = started();
		preparations.run();
		assertEquals(500, recorded());
		assertEquals(500L, jdbc.queryForObject("select last_version from ho_down_sequence where domain = 'CATALOGUE'", Long.class),
				"one number per code: no code was given two");
		assertEquals(500, received().size());
	}

	@Test
	@DisplayName("The point changed again before the end: the items of the three points, each once")
	void changedAgain() {
		changePoint(null, 1L);
		failAt(2);
		preparations.run();
		reset(catalogue);
		catalogue.setPreparations(preparations);
		assertEquals(0, changePoint(1L, 2L));
		HoCataloguePreparation row = waiting.findAll().get(0);
		assertEquals(Arrays.asList(1L, 2L), new ArrayList<>(row.points()));
		assertEquals(0, row.getDoneItems());
		assertEquals(350, row.getTotalItems());
		assertNull(row.getFailure());
		preparations.run();
		assertEquals(700, recorded());
		assertTrue(waiting.findAll().isEmpty());
	}

	@Test
	@DisplayName("A small point: recorded in the request, as before; the creation undone: nothing waits")
	void smallPoint() {
		jdbc.update("delete from ho_stock_point_item where item_id > (select min(id) + 99 from item)");
		assertEquals(2 * BLOCK, changePoint(null, 1L), "100 items and their barcodes");
		assertEquals(2 * BLOCK, recorded());
		assertFalse(preparations.isPreparing(store.getId()));
	}

	@Test
	@DisplayName("The request undone: nothing waits; the store deleted before its first contact: its preparation goes with it; another"
			+ " store is prepared even when one fails")
	void undoneDeletedOrFailing() {
		transaction.executeWithoutResult(status -> {
			catalogue.storeStockPointChanged(store.getId(), null, 1L);
			status.setRollbackOnly();
		});
		assertTrue(waiting.findAll().isEmpty());

		Store other = new Store();
		other.setCode("S2");
		other.setName("Store 2");
		other.setApiKeyHash("y");
		other.setStockPointId(2L);
		long otherId = context.getBean(StoreRepository.class).save(other).getId();
		changePoint(null, 1L);
		transaction.executeWithoutResult(status -> catalogue.storeStockPointChanged(otherId, null, 2L));
		doThrow(new IllegalStateException("no")).when(catalogue).recordPointItems(org.mockito.ArgumentMatchers.eq(store.getId()),
				any(), anyLong(), anyLong());
		preparations.run();
		assertTrue(preparations.isPreparing(store.getId()));
		assertFalse(preparations.isPreparing(otherId));

		context.getBean(StoreRepository.class).deleteById(store.getId());
		preparations.run();
		assertTrue(waiting.findAll().isEmpty());
		assertEquals(0, recorded());
	}

	@Test
	@DisplayName("The check of every minute finds a store nobody woke the thread for; with none waiting it only reads the list")
	void checkedEveryMinute() throws Exception {
		preparations.checkSeconds = 1;
		preparations.start();
		Thread.sleep(300);
		verify(catalogue, never()).recordPointItems(anyLong(), any(), anyLong(), anyLong());
		changePoint(null, 1L); // its wake() is lost: this service's does nothing
		waitUntil(() -> waiting.findAll().isEmpty());
		assertEquals(500, recorded());
		assertEquals(60, HoCataloguePreparations.CHECK_SECONDS);
	}

	@Test
	@DisplayName("Woken many times during a preparation, with the check too: one thread, never two at once, no block done twice")
	void neverTwice() throws Exception {
		alone = true;
		preparations.checkSeconds = 1;
		java.util.Set<String> threads = java.util.concurrent.ConcurrentHashMap.newKeySet();
		java.util.concurrent.atomic.AtomicInteger now = new java.util.concurrent.atomic.AtomicInteger();
		java.util.concurrent.atomic.AtomicInteger most = new java.util.concurrent.atomic.AtomicInteger();
		List<Long> blocks = Collections.synchronizedList(new ArrayList<>());
		org.mockito.Mockito.doAnswer(call -> {
			threads.add(Thread.currentThread().getName());
			most.accumulateAndGet(now.incrementAndGet(), Math::max);
			blocks.add(call.getArgument(2));
			Thread.sleep(700); // the check comes due during the work
			try {
				return call.callRealMethod();
			} finally {
				now.decrementAndGet();
			}
		}).when(catalogue).recordPointItems(anyLong(), any(), anyLong(), anyLong());
		preparations.start();
		changePoint(null, 1L);
		for (int i = 0; i < 20; i++) {
			preparations.wake();
			Thread.sleep(20);
		}
		waitUntil(() -> waiting.findAll().isEmpty());
		Thread.sleep(1_300); // one more check, and the wakes left in the queue
		assertEquals(Collections.singleton("catalogue-preparation"), threads);
		assertEquals(1, most.get(), "never two at once");
		assertEquals(3, blocks.size(), "250 items by 100: " + blocks);
		assertEquals(3, blocks.stream().distinct().count(), blocks.toString());
		assertEquals(500, recorded());
		assertEquals(500L, jdbc.queryForObject("select last_version from ho_down_sequence where domain = 'CATALOGUE'", Long.class),
				"no code was given two numbers");
	}

	@Test
	@DisplayName("A Java error, not only an exception: nothing of its block kept, its name on the Stores page, tried again by itself"
			+ " until it goes")
	void javaError() throws Exception {
		alone = true;
		preparations.checkSeconds = 1;
		java.util.concurrent.atomic.AtomicBoolean broken = new java.util.concurrent.atomic.AtomicBoolean(true);
		org.mockito.Mockito.doAnswer(call -> {
			Object done = call.callRealMethod();
			if (broken.get()) {
				throw new NoClassDefFoundError("com/digithink/Gone");
			}
			return done;
		}).when(catalogue).recordPointItems(anyLong(), any(), anyLong(), anyLong());
		preparations.start();
		changePoint(null, 1L);
		waitUntil(() -> preparations.states().get(store.getId()).getFailure() != null);
		assertEquals("NoClassDefFoundError: com/digithink/Gone", preparations.states().get(store.getId()).getFailure());
		assertEquals(0, recorded());
		broken.set(false);
		waitUntil(() -> waiting.findAll().isEmpty());
		assertEquals(500, recorded());
	}

	@Test
	@DisplayName("Another store's pull is not held")
	void onlyThisStore() {
		changePoint(null, 1L);
		Store other = new Store();
		other.setId(store.getId() + 1);
		assertNull(feed.pull(other, "CATALOGUE", "", 500).getPreparing());
		assertEquals(Collections.singletonList(store.getId()),
				waiting.findAll().stream().map(HoCataloguePreparation::getStoreId).collect(Collectors.toList()));
	}
}
