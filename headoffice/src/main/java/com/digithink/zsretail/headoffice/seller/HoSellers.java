package com.digithink.zsretail.headoffice.seller;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

import javax.persistence.EntityManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.seller.SellerCardNumbers;
import com.digithink.zsretail.core.seller.SellerRefusal;
import com.digithink.zsretail.core.seller.SellerRules;
import com.digithink.zsretail.headoffice.model.HoNumberSequence;
import com.digithink.zsretail.headoffice.repository.HoNumberSequenceRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.seller.model.HoSeller;
import com.digithink.zsretail.headoffice.seller.model.HoSellerChange.Action;
import com.digithink.zsretail.headoffice.seller.model.HoSellerStore;
import com.digithink.zsretail.headoffice.seller.repository.HoSellerRepository;
import com.digithink.zsretail.headoffice.seller.repository.HoSellerStoreRepository;
import com.digithink.zsretail.headoffice.service.StoreTargets;

/**
 * 3.12.0 (ZEN): the sellers of the stores, created and changed at the head office. The same code and name rules as a store's page
 * (SellerRules); the card is made here and unique in the network (SellerCardNumbers); the stores are chosen as a promotion's
 * ({@link StoreTargets}). Once the list was validated ({@link HoSellerLists#validate}) the stores know a seller by his code: it never
 * changes any more and he is never deleted, he is switched off. {@link SellerRefusal} for each refusal.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE_SELLERS)
public class HoSellers {

	/** {code, name, allStores, storeIds}: both of the stores absent, every store at the creation, unchanged at a change. */
	public static final class Form {
		public String code;
		public String name;
		public Boolean allStores;
		public List<Long> storeIds;
	}

	private static final Logger log = LoggerFactory.getLogger(HoSellers.class);

	private final HoSellerRepository sellers;
	private final HoSellerStoreRepository targets;
	private final HoSellerLists lists;
	private final HoSellerHistory history;
	private final StoreRepository stores;
	private final HoNumberSequenceRepository numbers;
	private final EntityManager entities;
	private final TransactionTemplate transaction;

	public HoSellers(HoSellerRepository sellers, HoSellerStoreRepository targets, HoSellerLists lists, HoSellerHistory history,
			StoreRepository stores, HoNumberSequenceRepository numbers, EntityManager entities,
			PlatformTransactionManager transactions) {
		this.sellers = sellers;
		this.targets = targets;
		this.lists = lists;
		this.history = history;
		this.stores = stores;
		this.numbers = numbers;
		this.entities = entities;
		this.transaction = new TransactionTemplate(transactions);
	}

	/** The page's list: active first, then by name. */
	public List<Map<String, Object>> list() {
		Map<Long, StoreTargets> chosen = lists.storesOf(targets.findAll());
		boolean locked = lists.validated().isPresent();
		List<HoSeller> all = sellers.findAll();
		all.sort(Comparator.comparing((HoSeller s) -> active(s) ? 0 : 1).thenComparing(HoSeller::getName, String.CASE_INSENSITIVE_ORDER)
				.thenComparing(HoSeller::getCode));
		List<Map<String, Object>> rows = new ArrayList<>();
		all.forEach(seller -> rows.add(view(seller, chosen.getOrDefault(seller.getId(), StoreTargets.all()), locked)));
		return rows;
	}

	public Map<String, Object> get(long id) {
		return view(find(id));
	}

	public Map<String, Object> create(Form form, String user) {
		return change(() -> {
			Form asked = form == null ? new Form() : form;
			HoSeller seller = new HoSeller();
			seller.setSellerKey(UUID.randomUUID().toString());
			seller.setCode(freeCode(asked.code, null));
			seller.setName(SellerRules.name(asked.name));
			StoreTargets chosen = stores(asked, StoreTargets.all());
			seller.setCardNumber(SellerCardNumbers.nextOfHeadOffice(given, sellers.cardNumbers(), entities));
			seller.setActive(true);
			seller.setCreatedBy(user);
			seller.setUpdatedBy(user);
			sellers.saveAndFlush(seller);
			replaceStores(seller.getId(), chosen);
			history.changed(user, Action.CREATED, null, history.fields(seller, chosen));
			log.info("Sellers of the stores: {} ({}) created by {}, card {}, {}", seller.getCode(), seller.getName(), user,
					seller.getCardNumber(), chosen);
			return seller;
		});
	}

	public Map<String, Object> update(long id, Form form, String user) {
		return change(() -> {
			Form asked = form == null ? new Form() : form;
			HoSeller seller = find(id);
			String code = freeCode(asked.code, seller);
			if (!code.equals(seller.getCode()) && lists.validated().isPresent()) {
				throw SellerRefusal.conflict(SellerRefusal.CODE_LOCKED, "The code " + seller.getCode() + " cannot change any more:"
						+ " the list was validated and the stores know the seller by it.", "code", seller.getCode());
			}
			String name = SellerRules.name(asked.name);
			StoreTargets before = storesOf(id);
			StoreTargets chosen = stores(asked, before);
			log.info("Sellers of the stores: {} ({}, {}) becomes {} ({}, {}), by {}", seller.getCode(), seller.getName(), before, code,
					name, chosen, user);
			Map<String, String> was = history.fields(seller, before);
			seller.setCode(code);
			seller.setName(name);
			seller.setUpdatedBy(user);
			replaceStores(id, chosen);
			history.changed(user, Action.CHANGED, was, history.fields(seller, chosen));
			return seller;
		});
	}

	/** Switched off, he becomes inactive in every store of his; switched on again, active in them. */
	public Map<String, Object> setActive(long id, boolean active, String user) {
		return change(() -> {
			HoSeller seller = find(id);
			if (active(seller) == active) {
				return seller;
			}
			Map<String, String> same = history.fields(seller, storesOf(id));
			history.changed(user, active ? Action.SWITCHED_ON : Action.SWITCHED_OFF, same, same);
			seller.setActive(active);
			seller.setUpdatedBy(user);
			log.info("Sellers of the stores: {} ({}) switched {} by {}", seller.getCode(), seller.getName(), active ? "on" : "off", user);
			return seller;
		});
	}

	/** Another number (a lost card): the stores stop reading the old one once they have it. */
	public Map<String, Object> newCard(long id, String user) {
		return change(() -> {
			HoSeller seller = find(id);
			String before = seller.getCardNumber();
			Map<String, String> was = history.fields(seller, storesOf(id));
			seller.setCardNumber(SellerCardNumbers.nextOfHeadOffice(given, sellers.cardNumbers(), entities));
			seller.setUpdatedBy(user);
			log.info("Sellers of the stores: {} ({}), card {} -> {} by {}", seller.getCode(), seller.getName(), before,
					seller.getCardNumber(), user);
			history.changed(user, Action.CARD_REPLACED, was, history.fields(seller, storesOf(id)));
			return seller;
		});
	}

	/** Only while no store received the list. */
	public void delete(long id, String user) {
		transaction.executeWithoutResult(status -> {
			lists.lock();
			HoSeller seller = find(id);
			if (lists.validated().isPresent()) {
				throw SellerRefusal.conflict(SellerRefusal.DELETE_LOCKED, "The seller " + seller.getCode() + " cannot be deleted any"
						+ " more: the list was validated and the stores may have him on their tickets. Switch him off instead.", "code",
						seller.getCode());
			}
			history.changed(user, Action.DELETED, history.fields(seller, storesOf(id)), null);
			SellerCardNumbers.rememberOfHeadOffice(given, sellers.cardNumbers()); // his card may be printed: never given again
			targets.deleteAll(targets.findBySellerId(id));
			sellers.delete(seller);
			log.info("Sellers of the stores: {} ({}) deleted by {}", seller.getCode(), seller.getName(), user);
		});
	}

	// ─── What they share ─────────────────────────────────────────────

	/** The last card number given: ho_number_sequence, series VND, written under the lock of the lists. */
	private final SellerCardNumbers.Given given = new SellerCardNumbers.Given() {

		@Override
		public void atLeast(long number) {
			if (numbers.raise(SellerCardNumbers.SERIES, number) == 0 && numbers.lastValue(SellerCardNumbers.SERIES).isEmpty()) {
				HoNumberSequence first = new HoNumberSequence();
				first.setCode(SellerCardNumbers.SERIES);
				first.setLastValue(number);
				numbers.saveAndFlush(first);
			}
		}

		@Override
		public long next() {
			numbers.increment(SellerCardNumbers.SERIES);
			return numbers.lastValue(SellerCardNumbers.SERIES).get(0);
		}
	};

	/** One change at a time: the domain's sequence row is locked first, so what is read after it is the last list. */
	private Map<String, Object> change(Supplier<HoSeller> action) {
		return transaction.execute(status -> {
			lists.lock();
			HoSeller seller = action.get();
			sellers.saveAndFlush(seller);
			lists.publish();
			return view(seller);
		});
	}

	private HoSeller find(long id) {
		return sellers.findById(id).orElseThrow(() -> SellerRefusal.notFound(id));
	}

	private String freeCode(String asked, HoSeller self) {
		String code = SellerRules.code(asked);
		sellers.findByCode(code).filter(other -> self == null || !other.getId().equals(self.getId())).ifPresent(other -> {
			throw SellerRefusal.conflict(SellerRefusal.CODE_TAKEN, "The code " + code + " is already the seller " + other.getName()
					+ ".", "code", code, "name", other.getName());
		});
		return code;
	}

	/** The stores asked for, checked as the ones of a promotion; none named: {@code unchanged}. */
	private StoreTargets stores(Form asked, StoreTargets unchanged) {
		if (asked.allStores == null && asked.storeIds == null) {
			return unchanged;
		}
		try {
			return StoreTargets.checked(asked.allStores, asked.storeIds, false, stores);
		} catch (IllegalArgumentException e) {
			throw SellerRefusal.badRequest(SellerRefusal.STORES, e.getMessage());
		}
	}

	private StoreTargets storesOf(Long sellerId) {
		return lists.storesOf(targets.findBySellerId(sellerId)).getOrDefault(sellerId, StoreTargets.all());
	}

	/** The rows of the stores kept are never deleted and written again: Hibernate inserts before it deletes (uk_ho_seller_store). */
	private void replaceStores(Long sellerId, StoreTargets chosen) {
		Set<Long> missing = new TreeSet<>(chosen.getStoreIds());
		Collection<HoSellerStore> takenOff = new ArrayList<>();
		for (HoSellerStore row : targets.findBySellerId(sellerId)) {
			if (!missing.remove(row.getStoreId())) {
				takenOff.add(row);
			}
		}
		targets.deleteAll(takenOff);
		missing.forEach(storeId -> targets.save(new HoSellerStore(sellerId, storeId)));
		targets.flush();
	}

	private Map<String, Object> view(HoSeller seller) {
		return view(seller, storesOf(seller.getId()), lists.validated().isPresent());
	}

	/** {id, code, name, cardNumber, active, allStores, storeIds, codeLocked}: codeLocked, neither his code changes nor he is deleted. */
	private static Map<String, Object> view(HoSeller seller, StoreTargets chosen, boolean locked) {
		Map<String, Object> view = new LinkedHashMap<>();
		view.put("id", seller.getId());
		view.put("code", seller.getCode());
		view.put("name", seller.getName());
		view.put("cardNumber", seller.getCardNumber());
		view.put("active", active(seller));
		view.put("allStores", chosen.isAllStores());
		view.put("storeIds", new ArrayList<>(chosen.getStoreIds()));
		view.put("codeLocked", locked);
		return view;
	}

	private static boolean active(HoSeller seller) {
		return !Boolean.FALSE.equals(seller.getActive());
	}
}
