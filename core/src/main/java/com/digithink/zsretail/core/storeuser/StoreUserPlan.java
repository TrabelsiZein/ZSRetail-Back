package com.digithink.zsretail.core.storeuser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.RoleRow;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.UserRow;
import com.digithink.zsretail.core.link.dto.SellerListDTO;
import com.digithink.zsretail.core.link.dto.StoreUserListDTO;
import com.digithink.zsretail.core.seller.SellerListPlan;

import lombok.Getter;

/**
 * 3.13.0: what a list of the head office does to the roles and the users of a store (docs/modules/store-users.md). The store
 * applies it; the head office runs the same rules on what the store told, to show the result before the list is validated. Nothing
 * is written here. Unlike the sellers, a user of the store the list does not have stays as they are: {@link #getToSettle}.
 */
@Getter
public final class StoreUserPlan {

	public enum Kind {
		/** Nobody has this login at the store: a new user, with the first password. */
		CREATED,
		/** The store's own user with the same login and the same name: the head office's from now on, history and password kept. */
		TAKEN_OVER,
		/** Already the head office's. */
		KEPT,
		/** The store has this login for another name, or it is its administrator: not applied. */
		OTHER_NAME
	}

	/** One user of the list. */
	@Getter
	public static final class Line {
		private final Kind kind;
		private final StoreUserListDTO.User user;
		/** The store's user concerned; null: a new one. */
		private final UserRow row;
		/** Who keeps the badge the head office gives to this user: the badge alone is not applied. */
		private UserRow badgeHolder;

		private Line(Kind kind, StoreUserListDTO.User user, UserRow row) {
			this.kind = kind;
			this.user = user;
			this.row = row;
		}

		/** The first password is to be written: a new account, or another one given since. Taken over: the store's stays. */
		public boolean needsPassword() {
			return kind == Kind.CREATED || kind == Kind.KEPT && number(row.getPassword()) != user.getPasswordNumber();
		}

		/** The head office decided on the badge since the store's last one, refused or not. */
		public boolean badgeDecided() {
			return kind != Kind.OTHER_NAME && user.getBadgeNumber() > 0
					&& (row == null || number(row.getBadge()) != user.getBadgeNumber());
		}
	}

	/** A role of the list; the rights it gains and loses at the store. */
	@Getter
	public static final class RoleLine {
		private final StoreUserListDTO.Role role;
		/** The store's role with this name; null: a new one. */
		private final RoleRow row;
		private final Set<String> added = new TreeSet<>();
		private final Set<String> removed = new TreeSet<>();

		private RoleLine(StoreUserListDTO.Role role, RoleRow row) {
			this.role = role;
			this.row = row;
			added.addAll(role.getRights());
			if (row != null) {
				added.removeAll(row.getRights());
				removed.addAll(row.getRights());
				removed.removeAll(role.getRights());
			}
		}
	}

	private final List<RoleLine> roles = new ArrayList<>();
	private final List<Line> lines = new ArrayList<>();
	/** The head office's users the list does not have any more: inactive, once their open session is closed. */
	private final List<UserRow> switchedOff = new ArrayList<>();
	/** The active users of the store the list does not know: they stay active. */
	private final List<UserRow> toSettle = new ArrayList<>();

	private StoreUserPlan() {
	}

	public static StoreUserPlan of(StoreUserListDTO list, Collection<RoleRow> storeRoles, Collection<UserRow> storeUsers) {
		StoreUserPlan plan = new StoreUserPlan();
		Map<String, RoleRow> roleByName = new HashMap<>();
		storeRoles.forEach(row -> roleByName.put(StoreUserRules.upper(row.getName()), row));
		for (StoreUserListDTO.Role role : list.getRoles()) {
			if (!StoreUserRules.reservedRole(role.getName())) {
				plan.roles.add(new RoleLine(role, roleByName.get(StoreUserRules.upper(role.getName()))));
			}
		}
		Map<String, UserRow> byKey = new HashMap<>();
		Map<String, UserRow> byLogin = new HashMap<>();
		for (UserRow row : storeUsers) {
			byLogin.put(StoreUserRules.lower(row.getLogin()), row);
			if (row.getKey() != null && !StoreUserRules.reservedLogin(row.getLogin())) {
				byKey.put(row.getKey(), row);
			}
		}
		Set<UserRow> concerned = new LinkedHashSet<>();
		for (StoreUserListDTO.User user : list.getUsers()) {
			UserRow holder = byLogin.get(StoreUserRules.lower(user.getLogin()));
			UserRow known = byKey.get(user.getKey());
			Line line;
			if (StoreUserRules.reservedLogin(user.getLogin())) {
				line = new Line(Kind.OTHER_NAME, user, holder);
			} else if (known != null && (holder == null || holder == known)) {
				line = new Line(Kind.KEPT, user, known);
			} else if (holder == null) {
				line = new Line(Kind.CREATED, user, null);
			} else {
				line = new Line(SellerListPlan.sameName(holder.getName(), user.getName()) ? Kind.TAKEN_OVER : Kind.OTHER_NAME, user,
						holder);
			}
			plan.lines.add(line);
			if (line.row != null) {
				concerned.add(line.row);
			}
		}
		for (UserRow row : storeUsers) {
			if (row.isActive() && !concerned.contains(row) && !StoreUserRules.reservedLogin(row.getLogin())) {
				(row.getKey() == null ? plan.toSettle : plan.switchedOff).add(row);
			}
		}
		plan.checkBadges(storeUsers);
		return plan;
	}

	/**
	 * A badge is one person's. The head office's own are unique; one of them may be somebody else's in this store: that user keeps
	 * it, unless they give it up in the same list (another badge, or switched off). A user refused keeps the badge they had, which
	 * may refuse another one: looked at again until nothing changes.
	 */
	private void checkBadges(Collection<UserRow> storeUsers) {
		boolean again = true;
		while (again) {
			again = false;
			Set<UserRow> givenUp = new HashSet<>(switchedOff);
			for (UserRow row : storeUsers) { // switched off earlier, and still with a badge
				if (row.getKey() != null && !row.isActive() && lines.stream().noneMatch(line -> line.row == row)) {
					givenUp.add(row);
				}
			}
			for (Line line : lines) {
				if (line.row != null && line.badgeDecided() && line.badgeHolder == null) {
					givenUp.add(line.row);
				}
			}
			for (Line line : lines) {
				if (line.badgeDecided() && line.badgeHolder == null && line.user.getBadge() != null) {
					String mark = badgeMark(line.user.getBadge());
					for (UserRow row : storeUsers) {
						if (row != line.row && mark.equals(row.getBadgeMark()) && !givenUp.contains(row)) {
							line.badgeHolder = row;
							again = true;
						}
					}
				}
			}
		}
	}

	/** What a store tells of a badge: enough to know the same one (whatever the capitals, as its database), never the code. */
	public static String badgeMark(String badge) {
		return badge == null || badge.trim().isEmpty() ? null : SellerListDTO.mark("badge:" + StoreUserRules.upper(badge));
	}

	public List<Line> lines(Kind kind) {
		List<Line> found = new ArrayList<>();
		for (Line line : lines) {
			if (line.kind == kind) {
				found.add(line);
			}
		}
		return found;
	}

	/** Something of the list was not applied for a user of the store: looked at again once the store's users change. */
	public boolean hasConflicts() {
		return lines.stream().anyMatch(line -> line.kind == Kind.OTHER_NAME || line.badgeHolder != null);
	}

	private static int number(Integer value) {
		return value == null ? 0 : value;
	}
}
