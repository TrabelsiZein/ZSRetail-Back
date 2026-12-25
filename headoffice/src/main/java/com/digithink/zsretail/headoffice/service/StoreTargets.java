package com.digithink.zsretail.headoffice.service;

import java.util.Collection;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

import com.digithink.zsretail.headoffice.repository.StoreRepository;

import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * The stores a record of the head office is addressed to (step 3): every store (including stores created later), or a
 * list of ho_store ids. Immutable.
 */
@EqualsAndHashCode
@ToString
public final class StoreTargets {

	static final String LIST_REQUIRED = "Choose every store, or at least one store.";

	private static final StoreTargets ALL = new StoreTargets(true, Collections.emptySet());

	private final boolean allStores;
	private final Set<Long> storeIds;

	private StoreTargets(boolean allStores, Set<Long> storeIds) {
		this.allStores = allStores;
		this.storeIds = Collections.unmodifiableSet(storeIds);
	}

	public static StoreTargets all() {
		return ALL;
	}

	/** A list of stores; nulls are dropped. */
	public static StoreTargets of(Collection<Long> storeIds) {
		Set<Long> ids = new TreeSet<>();
		if (storeIds != null) {
			for (Long id : storeIds) {
				if (id != null) {
					ids.add(id);
				}
			}
		}
		return new StoreTargets(false, ids);
	}

	/**
	 * What a user asked for (a promotion; 3.12.0: a seller). allStores true: every store. Otherwise the list, which must hold at
	 * least one store, all existing. Both absent: every store when {@code defaultAll}. IllegalArgumentException when refused.
	 */
	public static StoreTargets checked(Boolean allStores, Collection<Long> storeIds, boolean defaultAll, StoreRepository stores) {
		if (Boolean.TRUE.equals(allStores)) {
			return all();
		}
		StoreTargets list = of(storeIds);
		if (list.storeIds.isEmpty()) {
			if (defaultAll && allStores == null) {
				return all();
			}
			throw new IllegalArgumentException(LIST_REQUIRED);
		}
		Set<Long> unknown = new TreeSet<>(list.storeIds);
		stores.findAllById(list.storeIds).forEach(store -> unknown.remove(store.getId()));
		if (!unknown.isEmpty()) {
			throw new IllegalArgumentException("Unknown store id(s): " + unknown);
		}
		return list;
	}

	public boolean isAllStores() {
		return allStores;
	}

	/** Empty when every store. */
	public Set<Long> getStoreIds() {
		return storeIds;
	}

	public boolean includes(Long storeId) {
		return allStores || storeIds.contains(storeId);
	}

	/** The stores concerned by a change from these targets to the other ones: both, every store when one is. */
	public StoreTargets union(StoreTargets other) {
		Set<Long> ids = new TreeSet<>(storeIds);
		ids.addAll(other.storeIds);
		return new StoreTargets(allStores || other.allStores, ids);
	}
}
