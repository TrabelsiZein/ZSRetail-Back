package com.digithink.zsretail.headoffice.storejob;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.StoreSettingDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.storejob.StoreJobOrder;
import com.digithink.zsretail.headoffice.enumeration.StoreStatus;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.DownDomainProvider;
import com.digithink.zsretail.headoffice.service.StoreService;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobOrder;
import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobReport;
import com.digithink.zsretail.headoffice.storejob.repository.HoStoreJobOrderRepository;
import com.digithink.zsretail.headoffice.storejob.repository.HoStoreJobReportRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 3.14.0: the link of a head office with the ERP jobs of its stores (docs/modules/store-jobs.md): what each store tells, kept; the last
 * order of each value of each store, on the copies down STORE_JOBS. Each order is for one store. Nothing is ever sent by itself: a new
 * store has no order. An order to run a job is given for {@link #RUN_LASTS} only. What may be sent, and to whom:
 * {@link HoStoreJobActions}.
 */
@Service
@ConditionalOnInstallation(Installation.STORE_JOBS)
public class HoStoreJobs implements DownDomainProvider {

	private static final Logger log = LoggerFactory.getLogger(HoStoreJobs.class);
	private static final ObjectMapper MAPPER = new ObjectMapper();

	/** From the order to run a job, by this application's clock alone: a store that comes for it later is not given it. */
	static final Duration RUN_LASTS = Duration.ofMinutes(15);

	private final HoStoreJobOrderRepository orders;
	private final HoStoreJobReportRepository reports;
	private final StoreRepository stores;
	private final TransactionTemplate transaction;
	/** Looked up at the call: the feed itself collects the providers, this one included. */
	private final Supplier<CopiesDownFeed> feed;
	/** Offline as on the Stores page. */
	@Value("${headoffice.offline-after-seconds:" + StoreService.DEFAULT_OFFLINE_AFTER_SECONDS + "}")
	private long offlineAfterSeconds = StoreService.DEFAULT_OFFLINE_AFTER_SECONDS;

	public HoStoreJobs(HoStoreJobOrderRepository orders, HoStoreJobReportRepository reports, StoreRepository stores,
			ObjectProvider<CopiesDownFeed> feed, PlatformTransactionManager transactions) {
		this.orders = orders;
		this.reports = reports;
		this.stores = stores;
		this.feed = feed::getObject;
		this.transaction = new TransactionTemplate(transactions);
	}

	/** Every store, by code. No question to the stores: what their heartbeats told. */
	List<StoreJobsState> states() {
		Map<Long, List<HoStoreJobOrder>> sent = orders.findAll().stream().collect(Collectors.groupingBy(HoStoreJobOrder::getStoreId));
		Map<Long, HoStoreJobReport> told = reports.findAll().stream()
				.collect(Collectors.toMap(HoStoreJobReport::getStoreId, Function.identity()));
		LocalDateTime now = LocalDateTime.now();
		return stores.findAll().stream().sorted(Comparator.comparing(Store::getCode))
				.map(store -> new StoreJobsState(store, sent.getOrDefault(store.getId(), Collections.emptyList()), told.get(store.getId()),
						StoreService.statusOf(store, now, offlineAfterSeconds) == StoreStatus.ONLINE, now))
				.collect(Collectors.toList());
	}

	/** An order to run a job that no store is given any more. */
	static boolean expired(HoStoreJobOrder order, LocalDateTime now) {
		return StoreJobOrder.isRun(order.getCode()) && !now.isBefore(order.getSentAt().plus(RUN_LASTS));
	}

	// ─── The orders ──────────────────────────────────────────────────

	/** One action at a time, until the caller's transaction ends: what is read after it is the last order. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lock() {
		feed.get().lockSequence(DataDomain.STORE_JOBS);
	}

	/**
	 * Store id to {code: value} (StoreJobOrder), in the caller's transaction, after {@link #lock}. The value the store already has is
	 * sent too: what it told may be 3 minutes old, and it does nothing when nothing changes. The revision follows the clock and always
	 * grows, also after a head office database restored from a backup.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void send(Map<Long, Map<String, String>> values, String user) {
		LocalDateTime now = LocalDateTime.now();
		long clock = System.currentTimeMillis();
		Map<String, Set<Long>> storesOf = new TreeMap<>();
		values.forEach((storeId, codes) -> {
			Map<String, HoStoreJobOrder> present = orders.findByStoreId(storeId).stream()
					.collect(Collectors.toMap(HoStoreJobOrder::getCode, Function.identity()));
			codes.forEach((code, value) -> {
				HoStoreJobOrder order = present.getOrDefault(code, new HoStoreJobOrder());
				order.setStoreId(storeId);
				order.setCode(code);
				order.setValue(value);
				order.setRevision(Math.max(order.getRevision() + 1, clock));
				order.setSentAt(now);
				order.setSentBy(user == null ? "" : user);
				orders.save(order);
				storesOf.computeIfAbsent(code, one -> new TreeSet<>()).add(storeId);
			});
		});
		storesOf.forEach((code, ids) -> feed.get().recordChange(DataDomain.STORE_JOBS, code, StoreTargets.of(ids)));
	}

	// ─── The heartbeat ───────────────────────────────────────────────

	/**
	 * What a store tells is kept: the jobs when it tells them (a mark), the documents waiting, the memory. Nothing in it refuses the
	 * heartbeat (not kept: the store tells it again).
	 */
	public void reported(Long storeId, HeadOfficeHeartbeatDTO.StoreJobs told, HeadOfficeHeartbeatDTO.Memory memory) {
		if (told == null && memory == null) {
			return; // a store of before
		}
		try {
			transaction.executeWithoutResult(status -> {
				LocalDateTime now = LocalDateTime.now();
				HoStoreJobReport row = reports.findById(storeId).orElseGet(HoStoreJobReport::new);
				row.setStoreId(storeId);
				if (told != null && told.getMark() != null && told.getMark().length() <= HoStoreJobReport.MARK_LENGTH) {
					ObjectNode jobs = MAPPER.valueToTree(told);
					jobs.remove("waiting");
					row.setMark(told.getMark());
					row.setReport(write(jobs));
					row.setReportedAt(now);
				}
				if (told != null && told.getWaiting() != null) {
					Map<String, Long> waiting = new LinkedHashMap<>();
					for (ErpSyncJobType job : ErpSyncJobType.values()) {
						if (told.getWaiting().get(job.name()) != null) {
							waiting.put(job.name(), told.getWaiting().get(job.name()));
						}
					}
					row.setWaiting(write(waiting));
					row.setWaitingAt(now);
				}
				if (memory != null) {
					row.setMemoryUsedMb(memory.getUsedMb());
					row.setMemoryMaxMb(memory.getMaxMb());
					row.setMemoryAt(now);
				}
				reports.save(row);
			});
		} catch (RuntimeException e) {
			log.warn("ERP jobs of the stores: what the store {} told was not kept ({})", storeId, e.getMessage());
		}
	}

	/**
	 * The part of the answer: the last change of the domain, of any store (the store's cursor is that number), and what is known of this
	 * store. Not read: neither is told, which never refuses the heartbeat; the store then pulls nothing and tells its jobs again.
	 */
	public HeadOfficeHeartbeatAnswerDTO.StoreSettings answer(Long storeId) {
		try {
			return new HeadOfficeHeartbeatAnswerDTO.StoreSettings(feed.get().lastVersion(DataDomain.STORE_JOBS),
					reports.markOf(storeId).stream().findFirst().orElse(null));
		} catch (RuntimeException e) {
			log.warn("ERP jobs of the stores: not read for the heartbeat of the store {} ({})", storeId, e.getMessage());
			return new HeadOfficeHeartbeatAnswerDTO.StoreSettings(null, null); // not null: null says that the jobs are not asked for
		}
	}

	private static String write(Object value) {
		try {
			return MAPPER.writeValueAsString(value);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	// ─── Copies down ─────────────────────────────────────────────────

	@Override
	public DataDomain getDomain() {
		return DataDomain.STORE_JOBS;
	}

	/** Without the expired runs: the feed says them removed, and the store does nothing for them. */
	@Override
	public Map<String, JsonNode> load(Store store, List<String> codes) {
		LocalDateTime now = LocalDateTime.now();
		Map<String, JsonNode> records = new HashMap<>();
		orders.findByStoreIdAndCodeIn(store.getId(), codes).stream().filter(order -> !expired(order, now)).forEach(order -> records.put(
				order.getCode(), MAPPER.valueToTree(new StoreSettingDTO(order.getCode(), order.getValue(), order.getRevision()))));
		return records;
	}

	@Override
	public Map<String, StoreTargets> currentTargets() {
		Map<String, Set<Long>> storesOf = new TreeMap<>();
		orders.findAll().forEach(order -> storesOf.computeIfAbsent(order.getCode(), one -> new TreeSet<>()).add(order.getStoreId()));
		Map<String, StoreTargets> targets = new LinkedHashMap<>();
		storesOf.forEach((code, ids) -> targets.put(code, StoreTargets.of(ids)));
		return targets;
	}
}
