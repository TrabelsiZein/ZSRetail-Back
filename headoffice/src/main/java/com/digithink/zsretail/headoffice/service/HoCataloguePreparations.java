package com.digithink.zsretail.headoffice.service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import javax.annotation.PreDestroy;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.utils.ErrorTexts;
import com.digithink.zsretail.headoffice.dto.CataloguePreparationDTO;
import com.digithink.zsretail.headoffice.model.HoCataloguePreparation;
import com.digithink.zsretail.headoffice.repository.HoCataloguePreparationRepository;
import com.digithink.zsretail.headoffice.repository.HoStockPointItemRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0 (speed with a large catalogue): the catalogue of a store that gets a point de stock, or another one, recorded for it
 * in the background. ZEN: 172,641 items and their barcodes, 345,281 change rows; written in the request that created the store
 * they took 2 min 26 s, holding the catalogue's sequence, so every other store waited.
 * <p>
 * The request only writes a row of ho_catalogue_preparation, with the store (same transaction). One thread then takes the
 * items by id, {@value #BLOCK} at a time with their barcodes; a block's change rows and the row's new last item are one
 * transaction. So a head office stopped in the middle goes on at its next start where it was, and no item is recorded twice.
 * While the row is there the store's pull of the catalogue is answered "being prepared", without a record ({@link
 * CopiesDownFeed}): the store never takes a part of a catalogue for the whole. A failed block, whatever failed (a Java error
 * too), is tried again a minute later, its reason in the log and on the row (the Stores page).
 * <p>
 * The save wakes the thread ({@link #wake}); the thread also looks every {@value #CHECK_SECONDS} seconds for a store that waits,
 * so a lost call never leaves one. Both run on the one thread, one after the other, never beside a preparation under way.
 * <p>
 * A point of {@value #BLOCK} items or fewer is recorded in the request, as before. See docs/modules/head-office.md, "A store's
 * catalogue prepared in the background".
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE_ERP_CATALOGUE_ONLY)
@Log4j2
public class HoCataloguePreparations {

	/** Items per transaction: about 2,000 change rows, 0.2 s during which the other stores' pulls may wait. */
	static final int BLOCK = 1000;

	/** {@link #BLOCK}; smaller in a test. */
	int blockItems = BLOCK;

	/** The check of a store that waits, this long after the end of the last run: one short read when none does. */
	static final int CHECK_SECONDS = 60;

	/** {@link #CHECK_SECONDS}; shorter in a test. */
	int checkSeconds = CHECK_SECONDS;

	private final HoCataloguePreparationRepository preparations;
	private final HoStockPointItemRepository rows;
	private final StoreRepository stores;
	private final Supplier<HoCatalogueService> catalogue;
	private final Supplier<CopiesDownFeed> feed;
	private final TransactionTemplate transaction;

	private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(run -> {
		Thread created = new Thread(run, "catalogue-preparation");
		created.setDaemon(true);
		return created;
	});

	public HoCataloguePreparations(HoCataloguePreparationRepository preparations, HoStockPointItemRepository rows,
			StoreRepository stores, ObjectProvider<HoCatalogueService> catalogue, ObjectProvider<CopiesDownFeed> feed,
			PlatformTransactionManager transactions) {
		this.preparations = preparations;
		this.rows = rows;
		this.stores = stores;
		this.catalogue = catalogue::getObject;
		this.feed = feed::getObject;
		this.transaction = new TransactionTemplate(transactions);
	}

	/**
	 * Takes the items of these points for this store, inside the transaction that creates or changes it: true, they will be
	 * recorded after its commit; false, they are few and the caller records them itself. A store already waiting (its point
	 * changed twice) starts again with the points of both changes.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean takes(long storeId, Collection<Long> pointIds) {
		HoCataloguePreparation preparation = preparations.lockByStoreId(storeId).orElse(null);
		if (preparation == null && rows.countItemsOfPoints(pointIds) <= blockItems) {
			return false;
		}
		Set<Long> points = new TreeSet<>(pointIds);
		if (preparation == null) {
			preparation = new HoCataloguePreparation();
			preparation.setStoreId(storeId);
		} else {
			points.addAll(preparation.points());
		}
		preparation.setPoints(points);
		preparation.setLastItemId(0);
		preparation.setDoneItems(0);
		preparation.setTotalItems(rows.countItemsOfPoints(points));
		preparation.setFailure(null);
		preparations.save(preparation);
		log.info("Head office: the catalogue of store {} ({} items) will be prepared in the background", storeId,
				preparation.getTotalItems());
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				wake(); // a name TransactionSynchronization does not have: its own resume() was called here, and does nothing
			}
		});
		return true;
	}

	/** True while this store's catalogue is not wholly recorded. */
	public boolean isPreparing(long storeId) {
		return preparations.existsByStoreId(storeId);
	}

	/** The stores whose catalogue is being prepared, by store id. */
	public Map<Long, CataloguePreparationDTO> states() {
		return preparations.findAll().stream()
				.collect(Collectors.toMap(HoCataloguePreparation::getStoreId, CataloguePreparationDTO::of));
	}

	/** At the start: what the last run left goes on; then the check of every minute, which also tries a failed store again. */
	@EventListener(ApplicationReadyEvent.class)
	public void start() {
		if (!thread.isShutdown()) {
			thread.scheduleWithFixedDelay(this::run, 0, checkSeconds, TimeUnit.SECONDS);
		}
	}

	/** After a save: the stores that wait, now. Behind the run under way when there is one. */
	void wake() {
		if (!thread.isShutdown()) {
			thread.execute(this::run);
		}
	}

	@PreDestroy
	public void stop() {
		thread.shutdown();
	}

	/**
	 * Every waiting store, one after the other; a store whose block fails is left for the next check. Never throws: a throw,
	 * even of a Java error, would end the check of every minute without a word.
	 */
	void run() {
		try {
			preparations.findStoreIds().forEach(this::prepare);
		} catch (Throwable e) {
			log.warn("Head office: the catalogues to prepare could not be read, tried again in a minute ({})", ErrorTexts.cause(e));
		}
	}

	private void prepare(Long storeId) {
		long started = System.nanoTime();
		try {
			while (!thread.isShutdown() && Boolean.TRUE.equals(transaction.execute(status -> block(storeId)))) {
				// one more block
			}
			if (!preparations.existsByStoreId(storeId)) {
				log.info("Head office: the catalogue of store {} is ready to be received ({} s)", storeId,
						TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started));
			}
		} catch (Throwable e) { // a class that cannot be loaded, the memory: said like the rest
			String cause = ErrorTexts.cause(e);
			log.warn("Head office: the catalogue of store {} is not wholly prepared, tried again in a minute ({})", storeId, cause,
					e instanceof Error ? e : null);
			try {
				transaction.executeWithoutResult(status -> preparations.lockByStoreId(storeId).ifPresent(preparation -> {
					preparation.setFailure(cause.substring(0, Math.min(cause.length(), 500)));
					preparations.save(preparation);
				}));
			} catch (Throwable again) {
				log.warn("Head office: the failure of store {} could not be written on its row ({})", storeId, ErrorTexts.cause(again));
			}
		}
	}

	/** The next items of a store, recorded; true when others wait. */
	private boolean block(Long storeId) {
		HoCataloguePreparation preparation = preparations.lockByStoreId(storeId).orElse(null);
		if (preparation == null) {
			return false;
		}
		if (!stores.existsById(storeId)) { // deleted before its first contact
			preparations.delete(preparation);
			return false;
		}
		feed.get().lockSequence(DataDomain.CATALOGUE); // the rows read after the lock, as every writer of the catalogue
		Set<Long> points = preparation.points();
		List<Long> items = rows.findItemIdsOfPoints(points, preparation.getLastItemId(), PageRequest.of(0, blockItems));
		if (!items.isEmpty()) {
			long last = items.get(items.size() - 1);
			catalogue.get().recordPointItems(storeId, points, preparation.getLastItemId(), last);
			preparation.setLastItemId(last);
		}
		if (items.size() < blockItems) {
			preparations.delete(preparation);
			return false;
		}
		preparation.setDoneItems(preparation.getDoneItems() + items.size());
		preparation.setFailure(null);
		preparations.save(preparation);
		return true;
	}
}
