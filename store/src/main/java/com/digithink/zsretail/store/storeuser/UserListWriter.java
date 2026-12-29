package com.digithink.zsretail.store.storeuser;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.RoleRow;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.UserRow;
import com.digithink.zsretail.core.link.dto.StoreUserListDTO;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.RoleRights;
import com.digithink.zsretail.core.security.SystemRoles;
import com.digithink.zsretail.core.service.OpenSessionOfUser;
import com.digithink.zsretail.core.storeuser.StoreRights;
import com.digithink.zsretail.core.storeuser.StoreUserPlan;
import com.digithink.zsretail.core.storeuser.StoreUserRules;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 3.13.0 (docs/modules/store-users.md): writes the head office's list into the roles and the users of the store, by the rules of
 * {@link StoreUserPlan}, in the caller's transaction: whole, or {@link Refused} and nothing. No user is ever deleted and none
 * changes their id, so their sessions, tickets and scans stay theirs; {@code admin} and the role ADMIN are never touched. A list that
 * changes nothing writes nothing. Neither a password nor the code of a badge is ever in what it says.
 * <p>
 * A list that would switch off every active user of the head office here is not written ({@link Held}) until the store's
 * administrator confirmed it.
 */
@Component
@ConditionalOnInstallation(Installation.USERS_FROM_HEAD_OFFICE)
public class UserListWriter {

	/** Who changed a row, in its created_by and updated_by. */
	static final String BY = "headoffice";

	/** The list cannot be applied: nothing written. */
	@Getter
	public static final class Refused extends RuntimeException {

		private static final long serialVersionUID = 1L;

		/** The list cannot be read: a head office newer than its store. */
		public static final String UNREADABLE = "UNREADABLE";

		private final String reason = UNREADABLE;

		public Refused(String what) {
			super("This store cannot read the head office's list of users (" + what + "): it is older than its head office.");
		}
	}

	/**
	 * The list would leave this store without any of its users of the head office ({@link StoreUserPlan#holds}): nothing written,
	 * until the store's administrator confirms this very list.
	 */
	@Getter
	public static final class Held extends RuntimeException {

		private static final long serialVersionUID = 1L;

		public static final String REASON = HeadOfficeHeartbeatDTO.Users.HELD;

		/** How many users it would switch off. */
		private final int count;

		public Held(int count) {
			super("The head office's list would switch off the " + count + " active users of the head office this store has: held"
					+ " until the store's administrator confirms it.");
			this.count = count;
		}
	}

	/** What the store did not take of a user of the list: the whole user (OTHER_NAME), or their badge (BADGE_TAKEN, by whom). */
	@Getter
	@AllArgsConstructor
	@NoArgsConstructor
	public static final class Conflict {
		private String login;
		private String headOfficeName;
		private String reason;
		private String storeName;
		private String holder;
	}

	public static final String OTHER_NAME = "OTHER_NAME";
	public static final String BADGE_TAKEN = "BADGE_TAKEN";

	/** What a list did: a line per role and user changed, in French for the event, in English for the log; and what was not taken. */
	@Getter
	public static final class Done {
		private final List<String> french = new ArrayList<>();
		private final List<String> english = new ArrayList<>();
		private final List<Conflict> conflicts = new ArrayList<>();
		/** The rights of its roles this store does not know. */
		private final Set<String> unknownRights = new TreeSet<>();
		/** The logins whose first password did not come: the head office sends it once it knows this store lacks it. */
		private final List<String> withoutPassword = new ArrayList<>();
		/** Switched off at once while they held an open session: who, and which session stays open. */
		private final Map<UserAccount, OpenSessionOfUser.Held> offNow = new LinkedHashMap<>();

		private void say(String fr, String en) {
			french.add(fr);
			english.add(en);
		}

		public boolean changed() {
			return !french.isEmpty();
		}
	}

	private final UserAccountRepository users;
	private final AppRoleRepository roles;
	private final OpenSessionOfUser sessions;

	/** Absent in the hand-built tests. */
	@Autowired(required = false)
	private RoleRights roleRights;

	/** The store's key for its head office: the marks of the badges are made with it (StoreUserRules.markSecret), never told. */
	@Value("${headoffice.api-key:}")
	private String apiKey = "";

	public UserListWriter(UserAccountRepository users, AppRoleRepository roles, OpenSessionOfUser sessions) {
		this.users = users;
		this.roles = roles;
		this.sessions = sessions;
	}

	// ─── What the store has ──────────────────────────────────────────

	/** The users of the store as the head office reads them, by login: never a password nor a badge's code. */
	public List<UserRow> userRows() {
		List<UserRow> rows = new ArrayList<>();
		users.findAll().forEach(user -> rows.add(row(user)));
		rows.sort(Comparator.comparing(UserRow::getLogin));
		return rows;
	}

	/** Its roles, by name; ADMIN is the store's alone. */
	public List<RoleRow> roleRows() {
		List<RoleRow> rows = new ArrayList<>();
		for (AppRole role : roles.findAll()) {
			if (!SystemRoles.isAdminRole(role)) {
				rows.add(row(role));
			}
		}
		rows.sort(Comparator.comparing(RoleRow::getName));
		return rows;
	}

	private UserRow row(UserAccount user) {
		return new UserRow(user.getUsername(), user.getFullName(), user.getAppRole() == null ? null : user.getAppRole().getName(),
				active(user), user.getHeadOfficeKey(), user.getHeadOfficePassword(), user.getHeadOfficeBadge(), mark(user.getBadgeCode()),
				Boolean.TRUE.equals(user.getSwitchOffWaiting()) ? Boolean.TRUE : null);
	}

	private String secret() {
		return StoreUserRules.markSecret(apiKey == null ? "" : apiKey.trim());
	}

	private String mark(String badge) {
		return StoreUserPlan.badgeMark(secret(), badge);
	}

	private static RoleRow row(AppRole role) {
		return new RoleRow(role.getName(), role.getLabel(), Boolean.TRUE.equals(role.getIsPosRole()),
				new TreeSet<>(role.getPermissions() == null ? new HashSet<>() : role.getPermissions()), role.getHeadOfficeKey());
	}

	// ─── The list applied ────────────────────────────────────────────

	public Done apply(StoreUserListDTO list) {
		return apply(list, false);
	}

	/** {@code confirmed}: the store's administrator confirmed this list, which switches off every user of the head office here. */
	public Done apply(StoreUserListDTO list, boolean confirmed) {
		check(list);
		Map<UserRow, UserAccount> present = new IdentityHashMap<>();
		List<UserRow> rows = new ArrayList<>();
		for (UserAccount user : users.findAll()) {
			UserRow row = row(user);
			rows.add(row);
			present.put(row, user);
		}
		Map<String, AppRole> byName = new HashMap<>();
		roles.findAll().forEach(role -> byName.put(StoreUserRules.upper(role.getName()), role));
		StoreUserPlan plan = StoreUserPlan.of(list, roleRows(), rows, secret());
		if (plan.holds() && !confirmed) {
			throw new Held(plan.heldCount());
		}
		Done done = new Done();
		writeRoles(plan, byName, done);
		freeBadges(plan, rows, present);
		for (StoreUserPlan.Line line : plan.getLines()) {
			StoreUserListDTO.User given = line.getUser();
			if (line.getKind() == StoreUserPlan.Kind.OTHER_NAME) {
				done.conflicts.add(new Conflict(given.getLogin(), given.getName(), OTHER_NAME,
						line.getRow() == null ? null : line.getRow().getName(), null));
				continue;
			}
			if (line.getBadgeHolder() != null) {
				done.conflicts.add(new Conflict(given.getLogin(), given.getName(), BADGE_TAKEN, null, line.getBadgeHolder().getLogin()));
			}
			write(line, line.getRow() == null ? null : present.get(line.getRow()), byName.get(StoreUserRules.upper(given.getRole())),
					done);
		}
		for (UserRow gone : plan.getSwitchedOff()) {
			switchOff(present.get(gone), plan.now(gone), done);
		}
		users.flush();
		return done;
	}

	private void writeRoles(StoreUserPlan plan, Map<String, AppRole> byName, Done done) {
		Set<String> given = new HashSet<>();
		for (StoreUserPlan.RoleLine line : plan.getRoles()) {
			StoreUserListDTO.Role role = line.getRole();
			Set<String> rights = new TreeSet<>(role.getRights());
			Set<String> unknown = StoreRights.unknown(rights);
			done.unknownRights.addAll(unknown);
			rights.removeAll(unknown);
			String name = StoreUserRules.upper(role.getName());
			given.add(name);
			AppRole there = byName.get(name);
			if (there == null) {
				AppRole created = new AppRole(role.getName(), role.getLabel(), role.isPosRole());
				created.setPermissions(new HashSet<>(rights));
				created.setHeadOfficeKey(role.getKey());
				created.setCreatedBy(BY);
				created.setUpdatedBy(BY);
				byName.put(name, roles.save(created));
				done.say("rôle " + label(created) + " : créé, " + rights.size() + " droits", "role " + label(created) + ": created, "
						+ rights.size() + " rights");
				continue;
			}
			Set<String> had = there.getPermissions() == null ? new HashSet<>() : there.getPermissions();
			Set<String> added = new TreeSet<>(rights);
			added.removeAll(had);
			Set<String> removed = new TreeSet<>(had);
			removed.removeAll(rights);
			List<String> french = new ArrayList<>();
			List<String> english = new ArrayList<>();
			if (there.getHeadOfficeKey() == null) {
				french.add("repris");
				english.add("taken over");
			}
			if (!role.getLabel().equals(there.getLabel())) {
				french.add("nom " + there.getLabel() + " → " + role.getLabel());
				english.add("name " + there.getLabel() + " -> " + role.getLabel());
			}
			if (role.isPosRole() != Boolean.TRUE.equals(there.getIsPosRole())) {
				french.add(role.isPosRole() ? "ouvre la caisse à la connexion" : "n'ouvre plus la caisse à la connexion");
				english.add(role.isPosRole() ? "opens the till at the sign-in" : "no longer opens the till at the sign-in");
			}
			if (!added.isEmpty()) {
				french.add("droits ajoutés " + String.join(", ", added));
				english.add("rights added " + String.join(", ", added));
			}
			if (!removed.isEmpty()) {
				french.add("droits retirés " + String.join(", ", removed));
				english.add("rights removed " + String.join(", ", removed));
			}
			if (french.isEmpty() && role.getKey().equals(there.getHeadOfficeKey())) {
				continue;
			}
			there.setLabel(role.getLabel());
			there.setIsPosRole(role.isPosRole());
			if (!added.isEmpty() || !removed.isEmpty()) {
				there.setPermissions(new HashSet<>(rights));
			}
			there.setHeadOfficeKey(role.getKey());
			there.setUpdatedBy(BY);
			roles.save(there);
			if (roleRights != null) {
				roleRights.forget(there.getId());
			}
			if (!french.isEmpty()) {
				done.say("rôle " + label(there) + " : " + String.join(", ", french), "role " + label(there) + ": "
						+ String.join(", ", english));
			}
		}
		for (Map.Entry<String, AppRole> entry : byName.entrySet()) { // deleted at the head office: the store's own again
			AppRole role = entry.getValue();
			if (role.getHeadOfficeKey() != null && !given.contains(entry.getKey())) {
				role.setHeadOfficeKey(null);
				role.setUpdatedBy(BY);
				roles.save(role);
				done.say("rôle " + label(role) + " : n'est plus au headoffice, reste au magasin", "role " + label(role)
						+ ": no longer the head office's, stays the store's");
			}
		}
		roles.flush();
	}

	/**
	 * Two users never have the same badge (ux_user_account_badge_code), not even while the list is written: a user of the head office
	 * who gives up a badge the list gives to somebody else gives it up first.
	 */
	private void freeBadges(StoreUserPlan plan, List<UserRow> rows, Map<UserRow, UserAccount> present) {
		Map<String, UserRow> wanted = new HashMap<>();
		for (StoreUserPlan.Line line : plan.getLines()) {
			if (line.badgeDecided() && line.getBadgeHolder() == null && line.getUser().getBadge() != null) {
				wanted.put(mark(line.getUser().getBadge()), line.getRow());
			}
		}
		boolean freed = false;
		for (UserRow row : rows) {
			if (row.getBadgeMark() != null && wanted.containsKey(row.getBadgeMark()) && wanted.get(row.getBadgeMark()) != row) {
				UserAccount user = present.get(row);
				user.setBadgeCode(null);
				save(user);
				freed = true;
			}
		}
		if (freed) {
			users.flush();
		}
	}

	private void write(StoreUserPlan.Line line, UserAccount present, AppRole role, Done done) {
		StoreUserListDTO.User given = line.getUser();
		boolean password = line.needsPassword() && StoreUserRules.hash(given.getPasswordHash());
		if (line.needsPassword() && !password) {
			done.withoutPassword.add(given.getLogin());
			if (present == null || line.reactivated()) {
				return; // no account, and no inactive one active again, without its password: the head office sends it with the next list
			}
		}
		UserAccount user = present == null ? new UserAccount() : present;
		List<String> french = new ArrayList<>();
		List<String> english = new ArrayList<>();
		if (present == null) {
			user.setUsername(given.getLogin());
			user.setCreatedBy(BY);
			french.add("créé, rôle " + role.getLabel());
			english.add("created, role " + role.getLabel());
		} else if (line.getKind() == StoreUserPlan.Kind.TAKEN_OVER) {
			french.add(line.reactivated() ? "repris" : "repris avec son mot de passe"); // inactive: "réactivé" and the password follow
			english.add(line.reactivated() ? "taken over" : "taken over with their password");
		}
		if (!given.getLogin().equals(user.getUsername())) {
			french.add("identifiant " + user.getUsername() + " → " + given.getLogin());
			english.add("login " + user.getUsername() + " -> " + given.getLogin());
			user.setUsername(given.getLogin());
		}
		if (present != null && !given.getName().equals(user.getFullName())) {
			french.add("nom " + user.getFullName() + " → " + given.getName());
			english.add("name " + user.getFullName() + " -> " + given.getName());
		}
		user.setFullName(given.getName());
		if (present != null && (user.getAppRole() == null || !Objects.equals(user.getAppRole().getId(), role.getId()))) {
			String before = user.getAppRole() == null ? "—" : user.getAppRole().getLabel();
			french.add("rôle " + before + " → " + role.getLabel());
			english.add("role " + before + " -> " + role.getLabel());
		}
		user.setAppRole(role);
		if (present != null && !active(user)) {
			french.add("réactivé");
			english.add("active again");
		} else if (Boolean.TRUE.equals(user.getSwitchOffWaiting())) {
			french.add("reste actif");
			english.add("stays active");
		}
		user.setActive(true);
		user.setSwitchOffWaiting(null);
		boolean silent = !given.getKey().equals(user.getHeadOfficeKey());
		user.setHeadOfficeKey(given.getKey());
		if (password) {
			user.setPassword(given.getPasswordHash());
			user.setPasswordToChoose(given.isMustChoose());
			user.setHeadOfficePassword(given.getPasswordNumber());
			french.add(given.isMustChoose() ? "mot de passe donné, à changer à la première connexion" : "mot de passe donné");
			english.add(given.isMustChoose() ? "password given, to be changed at the first sign-in" : "password given");
		} else if (line.getKind() == StoreUserPlan.Kind.TAKEN_OVER) {
			user.setHeadOfficePassword(given.getPasswordNumber()); // their own stays, until another one is given
		}
		if (line.badgeDecided() && line.getBadgeHolder() == null) {
			badge(user, given, french, english);
			silent = true;
		} else if (line.dropsOldBadge() && user.getBadgeCode() != null) { // an inactive account's badge never comes back with it
			newBadge(user, null);
			french.add("ancien badge retiré");
			english.add("old badge taken off");
		}
		if (french.isEmpty() && !silent) {
			return;
		}
		save(user);
		if (!french.isEmpty()) {
			done.say(label(user) + " : " + String.join(", ", french), label(user) + ": " + String.join(", ", english));
		}
	}

	/** Another badge starts as new: not revoked, without a date. */
	private void badge(UserAccount user, StoreUserListDTO.User given, List<String> french, List<String> english) {
		String before = user.getBadgeCode();
		user.setHeadOfficeBadge(given.getBadgeNumber());
		if (Objects.equals(mark(before), mark(given.getBadge()))) {
			return;
		}
		newBadge(user, given.getBadge());
		french.add(given.getBadge() == null ? "badge retiré" : before == null ? "badge donné" : "badge remplacé");
		english.add(given.getBadge() == null ? "badge taken off" : before == null ? "badge given" : "badge replaced");
	}

	private static void newBadge(UserAccount user, String badge) {
		user.setBadgeCode(badge);
		user.setBadgeRevoked(false);
		user.setBadgeRevokedAt(null);
		user.setBadgeRevokedBy(null);
		user.setBadgeRevokeReason(null);
		user.setBadgeExpirationDate(null);
	}

	/**
	 * {@code now}: the head office switched them off at once. With an open session they are inactive all the same, as when the
	 * store's administrator confirms it on the Users page: signed out at their next request, their session stays open.
	 */
	private void switchOff(UserAccount user, boolean now, Done done) {
		OpenSessionOfUser.Held held = sessions.heldBy(user);
		if (held != null && now) {
			user.setActive(false);
			user.setSwitchOffWaiting(null);
			save(user);
			done.offNow.put(user, held);
			done.say(label(user) + " : désactivé tout de suite, sa session " + held.getSessionNumber() + " reste ouverte", label(user)
					+ ": switched off at once, their session " + held.getSessionNumber() + " stays open");
		} else if (held == null) {
			if (Boolean.TRUE.equals(user.getSwitchOffWaiting()) && !now) {
				return; // UserSwitchOff's: a few seconds after the closing
			}
			user.setActive(false);
			user.setSwitchOffWaiting(null);
			save(user);
			done.say(label(user) + " : désactivé", label(user) + ": switched off");
		} else if (!Boolean.TRUE.equals(user.getSwitchOffWaiting())) {
			user.setSwitchOffWaiting(true);
			save(user);
			done.say(label(user) + " : sera désactivé après la clôture de sa session " + held.getSessionNumber(), label(user)
					+ ": switched off once the session " + held.getSessionNumber() + " is closed");
		}
	}

	/** What this version of the store can write; the head office checks the same before it sends. */
	private static void check(StoreUserListDTO list) {
		if (list == null || list.getUsers() == null || list.getRoles() == null) {
			throw new Refused("no list");
		}
		Set<String> names = new HashSet<>();
		Set<String> roleKeys = new HashSet<>();
		for (StoreUserListDTO.Role role : list.getRoles()) {
			if (!filled(role.getName(), StoreUserRules.ROLE_NAME_LENGTH) || !filled(role.getLabel(), StoreUserRules.NAME_LENGTH)
					|| !filled(role.getKey(), StoreUserRules.KEY_LENGTH) || role.getRights() == null
					|| StoreUserRules.reservedRole(role.getName()) || !names.add(StoreUserRules.upper(role.getName()))
					|| !roleKeys.add(role.getKey())) {
				throw new Refused("role " + role.getName());
			}
		}
		Set<String> logins = new HashSet<>();
		Set<String> keys = new HashSet<>();
		Set<String> badges = new HashSet<>();
		for (StoreUserListDTO.User user : list.getUsers()) {
			if (!filled(user.getLogin(), StoreUserRules.LOGIN_LENGTH) || !filled(user.getName(), StoreUserRules.NAME_LENGTH)
					|| !filled(user.getKey(), StoreUserRules.KEY_LENGTH) || !names.contains(StoreUserRules.upper(user.getRole()))
					|| !logins.add(StoreUserRules.lower(user.getLogin())) || !keys.add(user.getKey())
					|| user.getBadge() != null && !badges.add(StoreUserRules.upper(user.getBadge()))) {
				throw new Refused("user " + user.getLogin());
			}
		}
	}

	private static boolean filled(String value, int length) {
		return value != null && !value.trim().isEmpty() && value.length() <= length;
	}

	private void save(UserAccount user) {
		user.setUpdatedBy(BY);
		users.save(user);
	}

	/** As the sign-in reads it (JwtTokens): active only when the column says so, an empty one is an inactive user. */
	private static boolean active(UserAccount user) {
		return Boolean.TRUE.equals(user.getActive());
	}

	static String label(UserAccount user) {
		return user.getUsername() + (user.getFullName() == null ? "" : " (" + user.getFullName() + ")");
	}

	private static String label(AppRole role) {
		return role.getLabel() + " (" + role.getName() + ")";
	}

	/** The present users as one text: something changed here since the last list (a conflict may be settled). */
	public Map<String, Object> present() {
		Map<String, Object> present = new LinkedHashMap<>();
		present.put("roles", roleRows());
		present.put("rows", userRows());
		return present;
	}
}
