package com.digithink.zsretail.headoffice.storeuser;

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
import com.digithink.zsretail.core.link.dto.StoreUserListDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.storeuser.StoreUserPlan;
import com.digithink.zsretail.core.storeuser.StoreUserRefusal;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.DownDomainProvider;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.digithink.zsretail.headoffice.storeuser.model.HoRole;
import com.digithink.zsretail.headoffice.storeuser.model.HoUser;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserList;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserReport;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserStore;
import com.digithink.zsretail.headoffice.storeuser.repository.HoRoleRepository;
import com.digithink.zsretail.headoffice.storeuser.repository.HoUserListRepository;
import com.digithink.zsretail.headoffice.storeuser.repository.HoUserReportRepository;
import com.digithink.zsretail.headoffice.storeuser.repository.HoUserRepository;
import com.digithink.zsretail.headoffice.storeuser.repository.HoUserStoreRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.13.0: the roles and the users for the stores, on the copies down USERS: one record per store, every role and the active users
 * addressed to it (docs/modules/store-users.md). As the sellers (HoSellerLists): nothing leaves before a user validated the list
 * once, then the version of each store's own list, told in the heartbeat answer, says what changed. The hash of a first password
 * goes only to a store that lacks it, by what that store told ({@link #load}): its version is told once the store told its users.
 * A user is active only when the column says so, here as at a store's sign-in: an empty one is neither sent nor shown active.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE_USERS)
public class HoStoreUserLists implements DownDomainProvider {

	private static final Logger log = LoggerFactory.getLogger(HoStoreUserLists.class);
	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final HoUserRepository users;
	private final HoRoleRepository roles;
	private final HoUserStoreRepository targets;
	private final HoUserListRepository lists;
	private final HoUserReportRepository reports;
	private final HoStoreUserHistory history;
	private final TransactionTemplate transaction;
	/** Looked up at the call: the feed itself collects the providers, this one included. */
	private final Supplier<CopiesDownFeed> feed;

	public HoStoreUserLists(HoUserRepository users, HoRoleRepository roles, HoUserStoreRepository targets, HoUserListRepository lists,
			HoUserReportRepository reports, HoStoreUserHistory history, ObjectProvider<CopiesDownFeed> feed,
			PlatformTransactionManager transactions) {
		this.users = users;
		this.roles = roles;
		this.targets = targets;
		this.lists = lists;
		this.reports = reports;
		this.history = history;
		this.feed = feed::getObject;
		this.transaction = new TransactionTemplate(transactions);
	}

	// ─── The list ────────────────────────────────────────────────────

	/** Empty: the list was never validated, nothing is sent. */
	public Optional<HoUserList> validated() {
		return lists.findAll().stream().findFirst();
	}

	/** The stores of each user, by their id; no entry: every store. */
	Map<Long, StoreTargets> storesOf(Collection<HoUserStore> rows) {
		Map<Long, List<Long>> ids = new HashMap<>();
		rows.forEach(row -> ids.computeIfAbsent(row.getUserId(), id -> new ArrayList<>()).add(row.getStoreId()));
		Map<Long, StoreTargets> stores = new HashMap<>();
		ids.forEach((user, list) -> stores.put(user, StoreTargets.of(list)));
		return stores;
	}

	/** The list of one store, as the tables hold it now, without any password. */
	public StoreUserListDTO content(Long storeId) {
		return contents(Collections.singletonList(storeId)).get(storeId);
	}

	/** The list of each of these stores, by its id, without any password. */
	Map<Long, StoreUserListDTO> contents(Collection<Long> storeIds) {
		Map<Long, String> roleNames = new HashMap<>();
		List<StoreUserListDTO.Role> sent = new ArrayList<>();
		for (HoRole role : roles.findAll()) {
			roleNames.put(role.getId(), role.getName());
			sent.add(new StoreUserListDTO.Role(role.getRoleKey(), role.getName(), role.getLabel(),
					Boolean.TRUE.equals(role.getPosRole()), new ArrayList<>(role.getRights())));
		}
		List<HoUser> all = users.findAll();
		Map<Long, StoreTargets> stores = storesOf(targets.findAll());
		Map<Long, StoreUserListDTO> contents = new HashMap<>();
		for (Long storeId : storeIds) {
			List<StoreUserListDTO.User> list = new ArrayList<>();
			List<String> offNow = new ArrayList<>();
			for (HoUser user : all) {
				if (!stores.getOrDefault(user.getId(), StoreTargets.all()).includes(storeId)) {
					continue;
				}
				if (Boolean.TRUE.equals(user.getActive())) {
					list.add(new StoreUserListDTO.User(user.getUserKey(), user.getLogin(), user.getName(),
							roleNames.get(user.getRoleId()), user.getBadgeNumber(), user.getBadgeCode(), user.getPasswordNumber(),
							user.isMustChoose(), null));
				} else if (Boolean.TRUE.equals(user.getOffNow())) {
					offNow.add(user.getUserKey());
				}
			}
			contents.put(storeId, StoreUserListDTO.of(sent, list, offNow));
		}
		return contents;
	}

	/** One change at a time, in the caller's transaction: what it reads after this is the last list. */
	void lock() {
		feed.get().lockSequence(DataDomain.USERS);
	}

	/** After a change, in its transaction, once {@link #lock} was taken: a store whose own list did not change asks nothing. */
	void publish() {
		if (validated().isPresent()) {
			feed.get().recordChange(DataDomain.USERS, StoreUserListDTO.CODE, StoreTargets.all());
		}
	}

	/** A user says the list is ready for the stores; once: a second call changes nothing. 409 without an active user. */
	public void validate(String user) {
		transaction.executeWithoutResult(status -> {
			lock();
			if (validated().isPresent()) {
				return;
			}
			if (users.findByActiveTrue().isEmpty()) {
				throw StoreUserRefusal.conflict(StoreUserRefusal.LIST_EMPTY, "The list has no active user: there is nobody to send to"
						+ " the stores.");
			}
			HoUserList row = new HoUserList();
			row.setValidatedAt(LocalDateTime.now());
			row.setValidatedBy(user == null ? "" : user);
			lists.saveAndFlush(row);
			history.validated(user);
			publish();
			log.info("Users of the stores: the list validated by {}, sent to the stores that ask for it", user);
		});
	}

	// ─── The heartbeat ───────────────────────────────────────────────

	/**
	 * What a store that follows told is kept, then the part of the answer. Nothing in it refuses the heartbeat: not kept, the store
	 * tells it again; not read, neither is told and it pulls nothing.
	 */
	public HeadOfficeHeartbeatAnswerDTO.Users heartbeat(Long storeId, HeadOfficeHeartbeatDTO.Users report) {
		if (report != null && report.getMark() != null && report.getMark().length() <= HoUserReport.MARK_LENGTH) {
			try {
				transaction.executeWithoutResult(status -> {
					HoUserReport row = reports.findById(storeId).orElseGet(HoUserReport::new);
					row.setStoreId(storeId);
					row.setMark(report.getMark());
					row.setReport(write(report));
					row.setReportedAt(LocalDateTime.now());
					reports.save(row);
				});
			} catch (RuntimeException e) {
				log.warn("Users of the stores: what the store {} told was not kept ({})", storeId, e.getClass().getSimpleName());
			}
		}
		try {
			String mark = reports.markOf(storeId).stream().findFirst().orElse(null);
			return new HeadOfficeHeartbeatAnswerDTO.Users(mark == null || !validated().isPresent() ? null
					: content(storeId).getVersion(), mark, false);
		} catch (RuntimeException e) {
			log.warn("Users of the stores: not read for the heartbeat of the store {} ({})", storeId, e.getClass().getSimpleName());
			return new HeadOfficeHeartbeatAnswerDTO.Users(null, null, false);
		}
	}

	/** A store that decides its own users (again): what it told while it followed is not true any more. */
	public void forget(Long storeId) {
		try {
			transaction.executeWithoutResult(status -> {
				if (reports.existsById(storeId)) {
					reports.deleteById(storeId);
				}
			});
		} catch (RuntimeException e) {
			log.warn("Users of the stores: what the store {} told before was not taken off ({})", storeId, e.getClass().getSimpleName());
		}
	}

	/** What each store last told, by its id. */
	Map<Long, HoUserReport> reports() {
		Map<Long, HoUserReport> rows = new HashMap<>();
		reports.findAll().forEach(row -> rows.put(row.getStoreId(), row));
		return rows;
	}

	/** Null: no row, or a text nobody can read. */
	static HeadOfficeHeartbeatDTO.Users told(HoUserReport row) {
		try {
			return row == null || row.getReport() == null ? null
					: MAPPER.readValue(row.getReport(), HeadOfficeHeartbeatDTO.Users.class);
		} catch (JsonProcessingException e) {
			return null;
		}
	}

	private static String write(HeadOfficeHeartbeatDTO.Users report) {
		try {
			return MAPPER.writeValueAsString(report);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	// ─── Copies down ─────────────────────────────────────────────────

	@Override
	public DataDomain getDomain() {
		return DataDomain.USERS;
	}

	/** The list of this store; with the hash of a first password only for an account it has to create, or whose password is new. */
	@Override
	public Map<String, JsonNode> load(Store store, List<String> codes) {
		if (!codes.contains(StoreUserListDTO.CODE) || !validated().isPresent()) {
			return Collections.emptyMap();
		}
		StoreUserListDTO list = content(store.getId());
		HeadOfficeHeartbeatDTO.Users told = told(reports.findById(store.getId()).orElse(null));
		if (told != null && told.getRows() != null) {
			Map<String, String> hashes = new HashMap<>();
			users.findByActiveTrue().forEach(user -> hashes.put(user.getUserKey(), user.getPasswordHash()));
			for (StoreUserPlan.Line line : StoreUserPlan.of(list, rolesOf(told), told.getRows(), store.getApiKeyHash()).getLines()) {
				if (line.needsPassword()) {
					line.getUser().setPasswordHash(hashes.get(line.getUser().getKey()));
				}
			}
		}
		return Collections.singletonMap(StoreUserListDTO.CODE, MAPPER.valueToTree(list));
	}

	static List<HeadOfficeHeartbeatDTO.RoleRow> rolesOf(HeadOfficeHeartbeatDTO.Users told) {
		return told.getRoles() == null ? Collections.emptyList() : told.getRoles();
	}

	@Override
	public Map<String, StoreTargets> currentTargets() {
		return validated().isPresent() ? Collections.singletonMap(StoreUserListDTO.CODE, StoreTargets.all()) : Collections.emptyMap();
	}
}
