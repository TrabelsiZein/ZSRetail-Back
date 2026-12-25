package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Collections;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.support.WholeContext;
import com.digithink.zsretail.headoffice.HeadOfficeApplication;
import com.digithink.zsretail.headoffice.dto.StoreListItemDTO;
import com.digithink.zsretail.headoffice.model.Store;

/**
 * 3.12.0: a large catalogue prepared after the real save: the application's own beans, {@link StoreService} as the page calls it,
 * the commit, its hook, the thread. Nothing here wakes the thread, and the check of every minute is not started ({@link
 * WholeContext} calls no "ready" listener): only the hook can. On a screen test the hook called Spring's method of the same name and
 * the store waited for ever; {@link HoCataloguePreparationsTest}, which runs the blocks itself, could not see it.
 */
class StoreCreationPreparationTest {

	/** More than two blocks, so the point is not recorded in the request. */
	private static final int ITEMS = 2_300;
	private static final int FEW = 10;
	private static final long PATIENCE_MS = 10_000;

	@TempDir
	Path folder;

	private JdbcTemplate jdbc;
	private StoreService stores;
	private long largePoint;
	private long smallPoint;

	private interface Scenario {
		void play(ApplicationContext context) throws Exception;
	}

	@BeforeEach
	void signedIn() {
		SecurityContextHolder.getContext()
				.setAuthentication(new UsernamePasswordAuthenticationToken("admin", "x", Collections.emptyList()));
	}

	@AfterEach
	void signedOut() {
		SecurityContextHolder.clearContext();
	}

	private void onAHeadOffice(Scenario scenario) {
		WholeContext.of(HeadOfficeApplication.class, "headoffice", "zen-own-headoffice.properties", folder, context -> {
			jdbc = context.getBean(JdbcTemplate.class);
			stores = context.getBean(StoreService.class);
			jdbc.update("insert into item (item_code, name, active, show_in_pos, erp_external_id) select 'I' || lpad(x, 5, '0'), 'n',"
					+ " true, true, x from system_range(1, " + ITEMS + ")");
			jdbc.update("insert into item_barcode (barcode, item_id, active) select 'B' || i.item_code, i.id, true from item i");
			largePoint = point("LARGE", ITEMS);
			smallPoint = point("SMALL", FEW);
			try {
				scenario.play(context);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}

	private long point(String code, int items) {
		jdbc.update("insert into ho_stock_point (code, name, active, sort_order) values (?, ?, true, 1)", code, code);
		long id = jdbc.queryForObject("select id from ho_stock_point where code = ?", Long.class, code);
		jdbc.update("insert into ho_stock_point_item (stock_point_id, item_id, name, unit_price, active)"
				+ " select ?, i.id, 'n', 1, true from item i where i.item_code <= 'I' || lpad(?, 5, '0')", id, items);
		return id;
	}

	private Store input(long pointId) {
		Store input = new Store();
		input.setCode("S1");
		input.setName("Store 1");
		input.setStockPointId(pointId);
		return input;
	}

	private int rows(String table) {
		return jdbc.queryForObject("select count(*) from " + table, Integer.class);
	}

	private int recorded(long storeId) {
		return jdbc.queryForObject("select count(*) from ho_down_change where store_id = " + storeId, Integer.class);
	}

	/** Nobody helps: the preparation ends by itself, or the test says where it stays. */
	private void preparedByItself(long storeId) throws Exception {
		long until = System.currentTimeMillis() + PATIENCE_MS;
		StoreListItemDTO line = stores.findByIdWithStatus(storeId).get();
		while (line.getCataloguePreparation() != null && System.currentTimeMillis() < until) {
			Thread.sleep(50);
			line = stores.findByIdWithStatus(storeId).get();
		}
		assertNull(line.getCataloguePreparation() == null ? null
				: line.getCataloguePreparation().getDone() + " of " + line.getCataloguePreparation().getTotal() + " items after "
						+ PATIENCE_MS / 1000 + " s, failure " + line.getCataloguePreparation().getFailure(),
				"the store still waits for its catalogue");
	}

	@Test
	@DisplayName("A store created with a large point: saved at once, then its whole catalogue is prepared by itself")
	void created() {
		onAHeadOffice(context -> {
			long id = stores.create(input(largePoint)).getStore().getId();
			preparedByItself(id);
			assertEquals(2 * ITEMS, recorded(id), "every item and its barcode, once");
		});
	}

	@Test
	@DisplayName("The point of an existing store changed for a large one: its whole catalogue is prepared by itself")
	void pointChanged() {
		onAHeadOffice(context -> {
			long id = stores.create(input(smallPoint)).getStore().getId();
			assertEquals(2 * FEW, recorded(id), "a small point: recorded in the request");
			assertTrue(stores.setStockPoint(id, largePoint).isPresent());
			preparedByItself(id);
			assertEquals(2 * ITEMS, recorded(id), "every item and its barcode, once");
		});
	}

	@Test
	@DisplayName("A save cancelled: no store, nothing waits, nothing is prepared")
	void cancelled() {
		onAHeadOffice(context -> {
			new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).executeWithoutResult(status -> {
				try {
					stores.create(input(largePoint));
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
				assertEquals(1, rows("ho_catalogue_preparation"), "waiting, inside the save");
				status.setRollbackOnly();
			});
			Thread.sleep(1_000);
			assertEquals(0, rows("ho_store"));
			assertEquals(0, rows("ho_catalogue_preparation"));
			assertEquals(0, rows("ho_down_change"));
			assertFalse(context.getBean(HoCataloguePreparations.class).isPreparing(1L));
		});
	}
}
