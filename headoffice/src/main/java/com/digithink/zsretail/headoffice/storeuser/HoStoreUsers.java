package com.digithink.zsretail.headoffice.storeuser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.core.security.FactoryPasswords;
import com.digithink.zsretail.core.security.SystemRoles;
import com.digithink.zsretail.core.service.BadgeService;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.core.storeuser.StoreRights;
import com.digithink.zsretail.core.storeuser.StoreUserRefusal;
import com.digithink.zsretail.core.storeuser.StoreUserRules;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.digithink.zsretail.headoffice.storeuser.model.HoRole;
import com.digithink.zsretail.headoffice.storeuser.model.HoUser;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserChange.Action;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserStore;
import com.digithink.zsretail.headoffice.storeuser.repository.HoRoleRepository;
import com.digithink.zsretail.headoffice.storeuser.repository.HoUserRepository;
import com.digithink.zsretail.headoffice.storeuser.repository.HoUserStoreRepository;

/**
 * 3.13.0: the users and the roles of the stores, created and changed at the head office (docs/modules/store-users.md). The stores are
 * chosen as a promotion's ({@link StoreTargets}). Once the list was validated ({@link HoStoreUserLists#validate}) the stores know a
 * user by their login: it never changes any more and they are never deleted, they are switched off. The first password is kept as a
 * hash and never answered; neither it nor a badge is ever in a log. {@link StoreUserRefusal} for each refusal.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE_USERS)
public class HoStoreUsers {

	/** The stores and the badge absent: unchanged (every store, no badge at the creation). The password: at the creation only. */
	public static final class Form {
		public String login;
		public String name;
		public Long roleId;
		/** Blank: no badge. */
		public String badgeCode;
		public Boolean allStores;
		public List<Long> storeIds;
		public String password;
		/** Absent: true. */
		public Boolean mustChoose;
	}

	public static final class RoleForm {
		public String name;
		public String label;
		public Boolean posRole;
		public Set<String> rights;
		/** The person saw which rights the role loses, for how many users and stores. */
		public Boolean confirmed;
	}

	/** The right that opens the till: a role that loses it sells no more. */
	static final String TILL_RIGHT = "read:cashier-interface";

	private static final Logger log = LoggerFactory.getLogger(HoStoreUsers.class);

	private final HoUserRepository users;
	private final HoRoleRepository roles;
	private final HoUserStoreRepository targets;
	private final HoStoreUserLists lists;
	private final HoStoreUserHistory history;
	private final StoreRepository stores;
	private final PasswordEncoder encoder;
	private final FactoryPasswords factory;
	private final BadgeService badges;
	private final TransactionTemplate transaction;
	/** The time of a new first password, in milliseconds; a test's own. */
	LongSupplier clock = System::currentTimeMillis;

	public HoStoreUsers(HoUserRepository users, HoRoleRepository roles, HoUserStoreRepository targets, HoStoreUserLists lists,
			HoStoreUserHistory history, StoreRepository stores, PasswordEncoder encoder, FactoryPasswords factory, BadgeService badges,
			PlatformTransactionManager transactions) {
		this.users = users;
		this.roles = roles;
		this.targets = targets;
		this.lists = lists;
		this.history = history;
		this.stores = stores;
		this.encoder = encoder;
		this.factory = factory;
		this.badges = badges;
		this.transaction = new TransactionTemplate(transactions);
	}

	// ─── The users ───────────────────────────────────────────────────

	/** The page's list: active first, then by name. */
	public List<Map<String, Object>> list() {
		Map<Long, StoreTargets> chosen = lists.storesOf(targets.findAll());
		Map<Long, HoRole> byId = new HashMap<>();
		roles.findAll().forEach(role -> byId.put(role.getId(), role));
		boolean locked = lists.validated().isPresent();
		List<HoUser> all = users.findAll();
		all.sort(Comparator.comparing((HoUser u) -> active(u) ? 0 : 1).thenComparing(HoUser::getName, String.CASE_INSENSITIVE_ORDER)
				.thenComparing(HoUser::getLogin));
		List<Map<String, Object>> rows = new ArrayList<>();
		all.forEach(user -> rows.add(view(user, byId.get(user.getRoleId()), chosen.getOrDefault(user.getId(), StoreTargets.all()),
				locked)));
		return rows;
	}

	/** {@code withBadge}: for who may change the user, the code of their badge too; the list and the others have hasBadge alone. */
	public Map<String, Object> get(long id, boolean withBadge) {
		HoUser user = find(id);
		Map<String, Object> view = view(user);
		if (withBadge) {
			view.put("badgeCode", user.getBadgeCode());
		}
		return view;
	}

	public Map<String, Object> create(Form form, String by) {
		return change(() -> {
			Form asked = form == null ? new Form() : form;
			HoUser user = new HoUser();
			user.setUserKey(UUID.randomUUID().toString());
			user.setLogin(freeLogin(asked.login, null));
			user.setName(name(asked.name));
			HoRole role = role(asked.roleId);
			user.setRoleId(role.getId());
			giveBadge(user, asked.badgeCode);
			StoreTargets chosen = stores(asked, StoreTargets.all());
			givePassword(user, asked);
			user.setActive(true);
			user.setCreatedBy(by);
			user.setUpdatedBy(by);
			users.saveAndFlush(user);
			replaceStores(user.getId(), chosen);
			history.changed(by, Action.CREATED, null, history.fields(user, role, chosen));
			log.info("Users of the stores: {} ({}) created by {}, role {}, {}", user.getLogin(), user.getName(), by, role.getName(),
					chosen);
			return user;
		});
	}

	/** Never the password: {@link #newPassword}. */
	public Map<String, Object> update(long id, Form form, String by) {
		return change(() -> {
			Form asked = form == null ? new Form() : form;
			HoUser user = find(id);
			String login = freeLogin(asked.login, user);
			if (!login.equals(user.getLogin()) && lists.validated().isPresent()) {
				throw StoreUserRefusal.conflict(StoreUserRefusal.LOGIN_LOCKED, "The login " + user.getLogin() + " cannot change any"
						+ " more: the list was validated and the stores know the user by it.", "login", user.getLogin());
			}
			String name = name(asked.name);
			HoRole role = role(asked.roleId);
			StoreTargets before = storesOf(id);
			StoreTargets chosen = stores(asked, before);
			Map<String, String> was = history.fields(user, roles.findById(user.getRoleId()).orElse(null), before);
			user.setLogin(login);
			user.setName(name);
			user.setRoleId(role.getId());
			giveBadge(user, asked.badgeCode);
			user.setUpdatedBy(by);
			replaceStores(id, chosen);
			history.changed(by, Action.CHANGED, was, history.fields(user, role, chosen));
			log.info("Users of the stores: {} ({}) changed by {}, role {}, {}", login, name, by, role.getName(), chosen);
			return user;
		});
	}

	/** Switched off, they become inactive in every store of theirs once their session is closed; switched on again, active in them. */
	public Map<String, Object> setActive(long id, boolean active, String by) {
		return setActive(id, active, false, by);
	}

	/**
	 * {@code now}, with a switch-off: inactive in each store when its list arrives, an open session or not (it stays open, as when a
	 * store's administrator confirms the same on its Users page). A user already switched off may be switched off "at once" after.
	 */
	public Map<String, Object> setActive(long id, boolean active, boolean now, String by) {
		return change(() -> {
			HoUser user = find(id);
			boolean atOnce = !active && now;
			if (active(user) == active && (!atOnce || Boolean.TRUE.equals(user.getOffNow()))) {
				return user;
			}
			Map<String, String> same = history.fields(user, roles.findById(user.getRoleId()).orElse(null), storesOf(id));
			Map<String, String> after = new LinkedHashMap<>(same);
			if (!active) {
				after.put(HoStoreUserHistory.WHEN, atOnce ? HoStoreUserHistory.NOW : HoStoreUserHistory.AT_CLOSING);
			}
			history.changed(by, active ? Action.SWITCHED_ON : Action.SWITCHED_OFF, same, after);
			user.setActive(active);
			user.setOffNow(atOnce ? Boolean.TRUE : null);
			user.setUpdatedBy(by);
			log.info("Users of the stores: {} ({}) switched {} by {}", user.getLogin(), user.getName(), active ? "on"
					: atOnce ? "off at once" : "off, at the closing of their session", by);
			return user;
		});
	}

	/** Another first password, whatever the user chose in each store: {@link Form#password} and {@link Form#mustChoose}. */
	public Map<String, Object> newPassword(long id, Form form, String by) {
		return change(() -> {
			HoUser user = find(id);
			givePassword(user, form == null ? new Form() : form);
			user.setUpdatedBy(by);
			history.passwordGiven(by, user);
			log.info("Users of the stores: a new first password given to {} ({}) by {}", user.getLogin(), user.getName(), by);
			return user;
		});
	}

	/** Only while no store received the list. */
	public void delete(long id, String by) {
		transaction.executeWithoutResult(status -> {
			lists.lock();
			HoUser user = find(id);
			if (lists.validated().isPresent()) {
				throw StoreUserRefusal.conflict(StoreUserRefusal.DELETE_LOCKED, "The user " + user.getLogin() + " cannot be deleted"
						+ " any more: the list was validated and the stores may have them on their tickets. Switch them off instead.",
						"login", user.getLogin());
			}
			history.changed(by, Action.DELETED, history.fields(user, roles.findById(user.getRoleId()).orElse(null), storesOf(id)), null);
			targets.deleteAll(targets.findByUserId(id));
			users.delete(user);
			log.info("Users of the stores: {} ({}) deleted by {}", user.getLogin(), user.getName(), by);
		});
	}

	// ─── The roles ───────────────────────────────────────────────────

	/** A head office that never had a role for its stores starts with the ones of a new store. */
	@EventListener(ApplicationReadyEvent.class)
	public void seedRoles() {
		transaction.executeWithoutResult(status -> {
			lists.lock();
			if (roles.count() > 0) {
				return;
			}
			for (AppRole given : ZZDataInitializer.defaultStoreRoles()) {
				HoRole role = new HoRole();
				role.setRoleKey(UUID.randomUUID().toString());
				role.setName(given.getName());
				role.setLabel(given.getLabel());
				role.setPosRole(given.getIsPosRole());
				role.setRights(new HashSet<>(given.getPermissions()));
				roles.saveAndFlush(role);
				history.roleChanged("System", role, null, null, new HashSet<>(), Action.ROLE_CREATED);
			}
			log.info("Users of the stores: the roles Responsable and Caissier created, with the rights of a new store");
		});
	}

	/** [{id, name, label, posRole, rights, users, kept}] by label; kept: neither renamed nor deleted, every store has it. */
	public List<Map<String, Object>> roles() {
		List<Map<String, Object>> rows = new ArrayList<>();
		roles.findAllByOrderByLabel().forEach(role -> rows.add(view(role)));
		return rows;
	}

	public Map<String, Object> createRole(RoleForm form, String by) {
		return changeRole(() -> {
			RoleForm asked = form == null ? new RoleForm() : form;
			HoRole role = new HoRole();
			role.setRoleKey(UUID.randomUUID().toString());
			role.setName(freeRoleName(asked.name));
			role.setLabel(roleLabel(asked.label));
			role.setPosRole(Boolean.TRUE.equals(asked.posRole));
			role.setRights(rights(asked.rights, role.getLabel()));
			role.setCreatedBy(by);
			role.setUpdatedBy(by);
			roles.saveAndFlush(role);
			history.roleChanged(by, role, null, null, new HashSet<>(), Action.ROLE_CREATED);
			log.info("Users of the stores: the role {} ({}) created by {}, {} rights", role.getName(), role.getLabel(), by,
					role.getRights().size());
			return role;
		});
	}

	/**
	 * Its technical name never changes: one that comes with the form is left alone. Once the list is validated, a role that loses
	 * rights is refused 409 STORE_ROLE_LOSES_RIGHTS, nothing changed, until the form says confirmed: true: the stores take the
	 * rights off at their next heartbeat, for their own users of that role too.
	 */
	public Map<String, Object> updateRole(long id, RoleForm form, String by) {
		return changeRole(() -> {
			RoleForm asked = form == null ? new RoleForm() : form;
			HoRole role = findRole(id);
			String label = roleLabel(asked.label);
			Set<String> rights = rights(asked.rights, label);
			String labelBefore = role.getLabel();
			Boolean posBefore = role.getPosRole();
			Set<String> before = new TreeSet<>(role.getRights());
			Set<String> lost = new TreeSet<>(before);
			lost.removeAll(rights);
			if (!lost.isEmpty() && !Boolean.TRUE.equals(asked.confirmed) && lists.validated().isPresent()) {
				long people = users.findByActiveTrue().stream().filter(user -> role.getId().equals(user.getRoleId())).count();
				long following = stores.findAll().stream().filter(store -> DataOwner.HEAD_OFFICE.name().equals(store.getOwnerUsers()))
						.count();
				throw StoreUserRefusal.conflict(StoreUserRefusal.ROLE_LOSES_RIGHTS, "The role " + labelBefore + " loses " + lost.size()
						+ " right(s): " + String.join(", ", lost) + ". " + people + " active user(s) have it, " + following
						+ " store(s) follow the head office. To save all the same, send confirmed: true.", "role", labelBefore, "rights",
						new ArrayList<>(lost), "users", people, "stores", following, "till", lost.contains(TILL_RIGHT));
			}
			role.setLabel(label);
			role.setPosRole(Boolean.TRUE.equals(asked.posRole));
			role.setRights(rights);
			role.setUpdatedBy(by);
			history.roleChanged(by, role, labelBefore, posBefore, before, Action.ROLE_CHANGED);
			log.info("Users of the stores: the role {} ({}) changed by {}, {} -> {} rights", role.getName(), label, by, before.size(),
					rights.size());
			return role;
		});
	}

	/** A role nobody has. In the stores it stays, as their own. */
	public void deleteRole(long id, String by) {
		transaction.executeWithoutResult(status -> {
			lists.lock();
			HoRole role = findRole(id);
			if (kept(role)) {
				throw StoreUserRefusal.conflict(StoreUserRefusal.ROLE_KEPT, "The role " + role.getLabel() + " cannot be deleted: every"
						+ " store has it.", "role", role.getLabel());
			}
			long used = users.countByRoleId(id);
			if (used > 0) {
				throw StoreUserRefusal.conflict(StoreUserRefusal.ROLE_USED, "The role " + role.getLabel() + " cannot be deleted: "
						+ used + " user(s) have it, the ones switched off included.", "role", role.getLabel(), "count", used);
			}
			history.roleChanged(by, role, null, null, new HashSet<>(), Action.ROLE_DELETED);
			roles.delete(role);
			roles.flush();
			lists.publish();
			log.info("Users of the stores: the role {} ({}) deleted by {}", role.getName(), role.getLabel(), by);
		});
	}

	// ─── What they share ─────────────────────────────────────────────

	/** One change at a time: the domain's sequence row is locked first, so what is read after it is the last list. */
	private Map<String, Object> change(Supplier<HoUser> action) {
		return transaction.execute(status -> {
			lists.lock();
			HoUser user = action.get();
			users.saveAndFlush(user);
			lists.publish();
			return view(user);
		});
	}

	private Map<String, Object> changeRole(Supplier<HoRole> action) {
		return transaction.execute(status -> {
			lists.lock();
			HoRole role = action.get();
			roles.saveAndFlush(role);
			lists.publish();
			return view(role);
		});
	}

	private HoUser find(long id) {
		return users.findById(id).orElseThrow(() -> new StoreUserRefusal(404, StoreUserRefusal.NOT_FOUND, "No user " + id, "id", id));
	}

	private HoRole findRole(long id) {
		return roles.findById(id)
				.orElseThrow(() -> new StoreUserRefusal(404, StoreUserRefusal.ROLE_NOT_FOUND, "No role " + id, "id", id));
	}

	private HoRole role(Long id) {
		if (id == null) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.ROLE_REQUIRED, "A user needs a role.");
		}
		return findRole(id);
	}

	private String freeLogin(String asked, HoUser self) {
		String login = asked == null ? "" : asked.trim();
		if (login.isEmpty()) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.LOGIN_REQUIRED, "The login is required.");
		}
		if (login.length() > StoreUserRules.LOGIN_LENGTH || login.contains(" ")) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.LOGIN_INVALID, "The login has no space and at most "
					+ StoreUserRules.LOGIN_LENGTH + " characters.", "max", StoreUserRules.LOGIN_LENGTH);
		}
		latin(login);
		if (StoreUserRules.reservedLogin(login)) {
			throw StoreUserRefusal.conflict(StoreUserRefusal.LOGIN_RESERVED, "The login \"" + FactoryPasswords.ADMIN + "\" is the"
					+ " administrator of each store: the head office never creates nor changes it.", "login", FactoryPasswords.ADMIN);
		}
		for (HoUser other : users.findAll()) {
			if ((self == null || !other.getId().equals(self.getId()))
					&& StoreUserRules.lower(other.getLogin()).equals(StoreUserRules.lower(login))) {
				throw StoreUserRefusal.conflict(StoreUserRefusal.LOGIN_TAKEN, "The login " + login + " is already the one of "
						+ other.getName() + ".", "login", login, "name", other.getName());
			}
		}
		return login;
	}

	private static String name(String asked) {
		String name = asked == null ? "" : asked.trim().replaceAll("\\s+", " ");
		if (name.isEmpty()) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.NAME_REQUIRED, "The name is required.");
		}
		return kept(name);
	}

	/** Of a user, of a role: what the stores can keep. */
	private static String kept(String text) {
		if (text.length() > StoreUserRules.NAME_LENGTH) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.NAME_TOO_LONG, "The name has at most " + StoreUserRules.NAME_LENGTH
					+ " characters.", "max", StoreUserRules.NAME_LENGTH);
		}
		latin(text);
		return text;
	}

	private static void latin(String text) {
		if (!StoreUserRules.latin(text)) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.LETTERS, "Latin letters only: the stores cannot keep the others.",
					"value", text);
		}
	}

	/** Absent: unchanged. The code is never in a message nor in a log. */
	private void giveBadge(HoUser user, String asked) {
		if (asked == null) {
			return;
		}
		String badge = BadgeService.trimmed(asked).isEmpty() ? null : BadgeService.trimmed(asked);
		if (badge == null ? user.getBadgeCode() == null : badge.equals(user.getBadgeCode())) {
			return;
		}
		if (badge != null) {
			if (!badges.validateBadgeCode(badge)) {
				throw StoreUserRefusal.badRequest(StoreUserRefusal.BADGE_FORMAT, BadgeService.BADGE_CODE_RULE, "min",
						BadgeService.BADGE_CODE_MIN, "max", BadgeService.BADGE_CODE_MAX);
			}
			HoUser holder = holderOf(badge, user);
			if (holder != null) {
				throw StoreUserRefusal.badRequest(StoreUserRefusal.BADGE_TAKEN, "This badge is already the one of the user '"
						+ holder.getLogin() + "'.", "username", holder.getLogin());
			}
		}
		user.setBadgeCode(badge);
		user.setBadgeNumber(user.getBadgeNumber() + 1);
	}

	/**
	 * Who else has this badge, as a store's database compares two badges (its unique index would refuse the list): whatever the capitals,
	 * and, 3.13.1, asked of this database too, for which "²" is "2" and "œ" is "oe". Null: nobody.
	 */
	private HoUser holderOf(String badge, HoUser user) {
		for (HoUser other : users.findAll()) {
			if (badge.equalsIgnoreCase(other.getBadgeCode()) && !other.getId().equals(user.getId())) {
				return other;
			}
		}
		return users.findFirstByBadgeCode(badge).filter(other -> !other.getId().equals(user.getId())).orElse(null);
	}

	/**
	 * The rule of a password chosen in a store ({@link FactoryPasswords#refusalOf}): long enough, not the login, not one of the
	 * installations' passwords, which everybody knows. Its number is the time, later than the one before.
	 */
	private void givePassword(HoUser user, Form asked) {
		if (asked.password == null || asked.password.trim().isEmpty()) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.PASSWORD_REQUIRED, "A first password is required.");
		}
		FactoryPasswords.Refusal refusal = factory.refusalOf(user.getLogin(), asked.password);
		if (refusal != null) {
			throw StoreUserRefusal.badRequest(refusal.name(), refusal.getText());
		}
		user.setPasswordHash(encoder.encode(asked.password));
		user.setPasswordNumber(Math.max(clock.getAsLong(), user.getPasswordNumber() + 1));
		user.setMustChoose(!Boolean.FALSE.equals(asked.mustChoose));
	}

	private String freeRoleName(String asked) {
		String name = asked == null ? "" : asked.trim();
		if (name.isEmpty() || name.length() > StoreUserRules.ROLE_NAME_LENGTH || !StoreUserRules.latin(name)) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.ROLE_NAME_INVALID, "The technical name of the role is required, at most "
					+ StoreUserRules.ROLE_NAME_LENGTH + " characters.", "max", StoreUserRules.ROLE_NAME_LENGTH);
		}
		if (StoreUserRules.reservedRole(name)) {
			throw StoreUserRefusal.conflict(StoreUserRefusal.ROLE_RESERVED, "The role " + SystemRoles.ADMIN + " is each store's: it is"
					+ " never managed at the head office.", "name", SystemRoles.ADMIN);
		}
		for (HoRole other : roles.findAll()) {
			if (StoreUserRules.upper(other.getName()).equals(StoreUserRules.upper(name))) {
				throw StoreUserRefusal.conflict(StoreUserRefusal.ROLE_TAKEN, "The technical name " + name + " is already the role "
						+ other.getLabel() + ".", "name", name, "role", other.getLabel());
			}
		}
		return name;
	}

	private static String roleLabel(String asked) {
		String label = asked == null ? "" : asked.trim();
		if (label.isEmpty()) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.ROLE_LABEL_REQUIRED, "The name of the role is required.");
		}
		return kept(label);
	}

	private static Set<String> rights(Set<String> asked, String label) {
		Set<String> rights = asked == null ? new HashSet<>() : new HashSet<>(asked);
		rights.remove(null);
		if (rights.isEmpty()) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.ROLE_EMPTY, "The role " + label + " has no right: who has it could do"
					+ " nothing in their store. Tick one right at least.", "role", label);
		}
		Set<String> unknown = StoreRights.unknown(rights);
		if (!unknown.isEmpty()) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.ROLE_RIGHTS, "No store has these rights: " + String.join(", ", unknown),
					"rights", String.join(", ", unknown));
		}
		return rights;
	}

	private static boolean kept(HoRole role) {
		return SystemRoles.RESPONSIBLE.equals(role.getName()) || SystemRoles.POS_USER.equals(role.getName());
	}

	/** The stores asked for, checked as the ones of a promotion; none named: {@code unchanged}. */
	private StoreTargets stores(Form asked, StoreTargets unchanged) {
		if (asked.allStores == null && asked.storeIds == null) {
			return unchanged;
		}
		try {
			return StoreTargets.checked(asked.allStores, asked.storeIds, false, stores);
		} catch (IllegalArgumentException e) {
			throw StoreUserRefusal.badRequest(StoreUserRefusal.STORES, e.getMessage());
		}
	}

	private StoreTargets storesOf(Long userId) {
		return lists.storesOf(targets.findByUserId(userId)).getOrDefault(userId, StoreTargets.all());
	}

	/** The rows of the stores kept are never deleted and written again: Hibernate inserts before it deletes (uk_ho_user_store). */
	private void replaceStores(Long userId, StoreTargets chosen) {
		Set<Long> missing = new TreeSet<>(chosen.getStoreIds());
		Collection<HoUserStore> takenOff = new ArrayList<>();
		for (HoUserStore row : targets.findByUserId(userId)) {
			if (!missing.remove(row.getStoreId())) {
				takenOff.add(row);
			}
		}
		targets.deleteAll(takenOff);
		missing.forEach(storeId -> targets.save(new HoUserStore(userId, storeId)));
		targets.flush();
	}

	private Map<String, Object> view(HoUser user) {
		return view(user, roles.findById(user.getRoleId()).orElse(null), storesOf(user.getId()), lists.validated().isPresent());
	}

	/** loginLocked: neither the login changes nor the user is deleted. Never the password, in any form, nor the code of the badge. */
	private static Map<String, Object> view(HoUser user, HoRole role, StoreTargets chosen, boolean locked) {
		Map<String, Object> view = new LinkedHashMap<>();
		view.put("id", user.getId());
		view.put("login", user.getLogin());
		view.put("name", user.getName());
		view.put("roleId", user.getRoleId());
		view.put("roleName", role == null ? null : role.getName());
		view.put("roleLabel", role == null ? null : role.getLabel());
		view.put("hasBadge", user.getBadgeCode() != null);
		view.put("active", active(user));
		view.put("offNow", !active(user) && Boolean.TRUE.equals(user.getOffNow()));
		view.put("allStores", chosen.isAllStores());
		view.put("storeIds", new ArrayList<>(chosen.getStoreIds()));
		view.put("mustChoose", user.isMustChoose());
		view.put("loginLocked", locked);
		return view;
	}

	private Map<String, Object> view(HoRole role) {
		Map<String, Object> view = new LinkedHashMap<>();
		view.put("id", role.getId());
		view.put("name", role.getName());
		view.put("label", role.getLabel());
		view.put("posRole", Boolean.TRUE.equals(role.getPosRole()));
		view.put("rights", new TreeSet<>(role.getRights()));
		view.put("users", users.countByRoleId(role.getId()));
		view.put("kept", kept(role));
		return view;
	}

	/** As the lists and a store's sign-in: only when the column says so. */
	private static boolean active(HoUser user) {
		return Boolean.TRUE.equals(user.getActive());
	}
}
