package com.digithink.zsretail.headoffice.seller;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.SellerListDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.seller.SellerRefusal;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.seller.model.HoSeller;
import com.digithink.zsretail.headoffice.seller.model.HoSellerList;
import com.digithink.zsretail.headoffice.seller.model.HoSellerReport;
import com.digithink.zsretail.headoffice.seller.model.HoSellerStore;
import com.digithink.zsretail.headoffice.seller.repository.HoSellerListRepository;
import com.digithink.zsretail.headoffice.seller.repository.HoSellerReportRepository;
import com.digithink.zsretail.headoffice.seller.repository.HoSellerRepository;
import com.digithink.zsretail.headoffice.seller.repository.HoSellerStoreRepository;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.DownDomainProvider;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0 (ZEN): the sellers for the stores, on the copies down SELLERS: one record per store, its whole list, the active sellers
 * addressed to it (docs/modules/sellers.md, "Sellers from the headoffice"). Nothing leaves before a user validated the list once
 * ({@link #validate}); then every change of a seller is told to the stores concerned: their version, made from their content, is
 * another one in the next heartbeat answer. And what the stores tell of their sellers.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE_SELLERS)
public class HoSellerLists implements DownDomainProvider {

	private static final Logger log = LoggerFactory.getLogger(HoSellerLists.class);
	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final HoSellerRepository sellers;
	private final HoSellerStoreRepository targets;
	private final HoSellerListRepository lists;
	private final HoSellerReportRepository reports;
	private final HoSellerHistory history;
	private final TransactionTemplate transaction;
	/** Looked up at the call: the feed itself collects the providers, this one included. */
	private final Supplier<CopiesDownFeed> feed;

	public HoSellerLists(HoSellerRepository sellers, HoSellerStoreRepository targets, HoSellerListRepository lists,
			HoSellerReportRepository reports, HoSellerHistory history, ObjectProvider<CopiesDownFeed> feed, PlatformTransactionManager transactions) {
		this.sellers = sellers;
		this.targets = targets;
		this.lists = lists;
		this.reports = reports;
		this.history = history;
		this.feed = feed::getObject;
		this.transaction = new TransactionTemplate(transactions);
	}

	// ─── The list ────────────────────────────────────────────────────

	/** Empty: the list was never validated, nothing is sent. */
	public Optional<HoSellerList> validated() {
		return lists.findAll().stream().findFirst();
	}

	/** The stores of each seller, by his id; no entry: every store. */
	Map<Long, StoreTargets> storesOf(Collection<HoSellerStore> rows) {
		Map<Long, List<Long>> ids = new HashMap<>();
		rows.forEach(row -> ids.computeIfAbsent(row.getSellerId(), id -> new ArrayList<>()).add(row.getStoreId()));
		Map<Long, StoreTargets> stores = new HashMap<>();
		ids.forEach((seller, list) -> stores.put(seller, StoreTargets.of(list)));
		return stores;
	}

	/** The list of one store, as the tables hold it now. */
	public SellerListDTO content(Long storeId) {
		return contents(Collections.singletonList(storeId)).get(storeId);
	}

	/** The list of each of these stores, by its id. */
	Map<Long, SellerListDTO> contents(Collection<Long> storeIds) {
		List<HoSeller> active = sellers.findByActiveTrue();
		Map<Long, StoreTargets> stores = storesOf(targets.findAll());
		Map<Long, SellerListDTO> contents = new HashMap<>();
		for (Long storeId : storeIds) {
			List<SellerListDTO.Seller> list = new ArrayList<>();
			for (HoSeller seller : active) {
				if (stores.getOrDefault(seller.getId(), StoreTargets.all()).includes(storeId)) {
					list.add(new SellerListDTO.Seller(seller.getSellerKey(), seller.getCode(), seller.getName(), seller.getCardNumber()));
				}
			}
			contents.put(storeId, SellerListDTO.of(list));
		}
		return contents;
	}

	/** One change at a time, in the caller's transaction: what it reads after this is the last list. */
	void lock() {
		feed.get().lockSequence(DataDomain.SELLERS);
	}

	/** After a change, in its transaction, once {@link #lock} was taken: a store whose own list did not change asks nothing. */
	void publish() {
		if (validated().isPresent()) {
			feed.get().recordChange(DataDomain.SELLERS, SellerListDTO.CODE, StoreTargets.all());
		}
	}

	/** A user says the list is ready for the stores; once: a second call changes nothing. 409 without an active seller. */
	public void validate(String user) {
		transaction.executeWithoutResult(status -> {
			lock();
			if (validated().isPresent()) {
				return;
			}
			if (sellers.findByActiveTrue().isEmpty()) {
				throw SellerRefusal.conflict(SellerRefusal.LIST_EMPTY, "The list has no active seller: the stores would switch"
						+ " theirs off and receive nobody.");
			}
			HoSellerList row = new HoSellerList();
			row.setValidatedAt(LocalDateTime.now());
			row.setValidatedBy(user == null ? "" : user);
			lists.saveAndFlush(row);
			history.validated(user);
			publish();
			log.info("Sellers of the stores: the list validated by {}, sent to the stores that ask for it", user);
		});
	}

	// ─── The heartbeat ───────────────────────────────────────────────

	/**
	 * What a store that follows told is kept, then the part of the answer: the version of its list, and the mark of what is known of
	 * it. Nothing in it refuses the heartbeat: not kept, the store tells it again; not read, neither is told and it pulls nothing.
	 */
	public HeadOfficeHeartbeatAnswerDTO.Sellers heartbeat(Long storeId, HeadOfficeHeartbeatDTO.Sellers report) {
		if (report != null && report.getMark() != null && report.getMark().length() <= HoSellerReport.MARK_LENGTH) {
			try {
				transaction.executeWithoutResult(status -> {
					HoSellerReport row = reports.findById(storeId).orElseGet(HoSellerReport::new);
					row.setStoreId(storeId);
					row.setMark(report.getMark());
					row.setReport(ToldSellers.of(report, ToldSellers.read(row)).write());
					row.setReportedAt(LocalDateTime.now());
					reports.save(row);
				});
			} catch (RuntimeException e) {
				log.warn("Sellers of the stores: what the store {} told was not kept ({})", storeId, e.getMessage());
			}
		}
		try {
			SellerListDTO present = validated().isPresent() ? content(storeId) : null;
			if (present != null) {
				keepCards(storeId, present);
			}
			return new HeadOfficeHeartbeatAnswerDTO.Sellers(present == null ? null : present.getVersion(),
					reports.markOf(storeId).stream().findFirst().orElse(null), false);
		} catch (RuntimeException e) {
			log.warn("Sellers of the stores: not read for the heartbeat of the store {} ({})", storeId, e.getMessage());
			return new HeadOfficeHeartbeatAnswerDTO.Sellers(null, null, false);
		}
	}

	/** 3.13.0: the cards of a store that has its present list, for the state of each seller once the list changes. */
	private void keepCards(Long storeId, SellerListDTO present) {
		try {
			transaction.executeWithoutResult(status -> reports.findById(storeId).ifPresent(row -> {
				ToldSellers told = ToldSellers.read(row);
				if (told != null && told.learn(present)) {
					row.setReport(told.write());
					reports.save(row);
				}
			}));
		} catch (RuntimeException e) {
			log.warn("Sellers of the stores: the cards the store {} has were not kept ({})", storeId, e.getMessage());
		}
	}

	/** A store that decides its own sellers (again): what it told while it followed is not true any more. */
	public void forget(Long storeId) {
		try {
			transaction.executeWithoutResult(status -> {
				if (reports.existsById(storeId)) {
					reports.deleteById(storeId);
				}
			});
		} catch (RuntimeException e) {
			log.warn("Sellers of the stores: what the store {} told before was not taken off ({})", storeId, e.getMessage());
		}
	}

	/** What each store last told, by its id. */
	Map<Long, HoSellerReport> reports() {
		Map<Long, HoSellerReport> rows = new HashMap<>();
		reports.findAll().forEach(row -> rows.put(row.getStoreId(), row));
		return rows;
	}

	// ─── Copies down ─────────────────────────────────────────────────

	@Override
	public DataDomain getDomain() {
		return DataDomain.SELLERS;
	}

	@Override
	public Map<String, JsonNode> load(Store store, List<String> codes) {
		return codes.contains(SellerListDTO.CODE) && validated().isPresent()
				? Collections.singletonMap(SellerListDTO.CODE, MAPPER.valueToTree(content(store.getId())))
				: Collections.emptyMap();
	}

	@Override
	public Map<String, StoreTargets> currentTargets() {
		return validated().isPresent() ? Collections.singletonMap(SellerListDTO.CODE, StoreTargets.all()) : Collections.emptyMap();
	}
}
