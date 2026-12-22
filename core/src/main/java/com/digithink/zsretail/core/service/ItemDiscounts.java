package com.digithink.zsretail.core.service;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicLong;

import javax.persistence.PostPersist;
import javax.persistence.PostRemove;
import javax.persistence.PostUpdate;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.digithink.zsretail.core.model.ItemDiscount;
import com.digithink.zsretail.core.repository.ItemDiscountRepository;

/**
 * 3.12.0 (ZEN): the discounts per item (item_discount) as the prices read them. An item's percentage on a day is the one of
 * its own code with the latest start date reached, none when its end is passed; without one in force, the same with its ERP
 * item number. So a percentage to come waits while today's goes on, and an older one never comes back after a newer one ends.
 * <p>
 * An empty table costs nothing: whether it holds a row is known in memory, asked again after every write of the application.
 * Rows written by a script into an empty table are seen at the next start.
 */
@Service
public class ItemDiscounts {

	/** One more after every write (its transaction ended). */
	private static final AtomicLong WRITES = new AtomicLong();

	private final ItemDiscountRepository repository;

	private volatile Known known;

	public ItemDiscounts(ItemDiscountRepository repository) {
		this.repository = repository;
	}

	/** The discounts in force that day, for one request ({@link ItemDiscountsOfDay#NONE}: the table is empty). */
	public ItemDiscountsOfDay on(LocalDate day) {
		return used() ? new ItemDiscountsOfDay(codes -> repository.findInForce(codes, day)) : ItemDiscountsOfDay.NONE;
	}

	/** The table holds a row. */
	public boolean used() {
		Known now = known;
		long writes = WRITES.get(); // before the read: a write meanwhile makes it read again
		if (now == null || now.writes != writes) {
			now = new Known(writes, repository.anyId() != null);
			known = now;
		}
		return now.used;
	}

	/**
	 * Rows were written or deleted: the table is looked at again once the transaction ends (never before: a till would wait
	 * for the rows of an import not committed yet), now without a transaction. Called by itself for every write through JPA
	 * ({@link Writes}); a batch insert or a bulk delete calls it.
	 */
	public static void written() {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			WRITES.incrementAndGet();
		} else if (TransactionSynchronizationManager.getSynchronizations().stream().noneMatch(AtTheEnd.class::isInstance)) {
			TransactionSynchronizationManager.registerSynchronization(new AtTheEnd());
		}
	}

	private static final class AtTheEnd implements TransactionSynchronization {
		@Override
		public void afterCompletion(int status) {
			WRITES.incrementAndGet();
		}
	}

	private static final class Known {
		final long writes;
		final boolean used;

		Known(long writes, boolean used) {
			this.writes = writes;
			this.used = used;
		}
	}

	/** The entity's listener. */
	public static class Writes {
		@PostPersist
		@PostUpdate
		@PostRemove
		public void written(ItemDiscount discount) {
			ItemDiscounts.written();
		}
	}
}
