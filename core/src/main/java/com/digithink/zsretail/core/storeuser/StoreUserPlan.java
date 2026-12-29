package com.digithink.zsretail.core.storeuser;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.RoleRow;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.UserRow;
import com.digithink.zsretail.core.link.dto.StoreUserListDTO;
import com.digithink.zsretail.core.seller.SellerListPlan;

import lombok.Getter;

/**
 * 3.13.0: what a list of the head office does to the roles and the users of a store (docs/modules/store-users.md). The store
 * applies it; the head office runs the same rules on what the store told, to show the result before the list is validated. Nothing
 * is written here. Unlike the sellers, a user of the store the list does not have stays as they are: {@link #getToSettle}.
 * <p>
 * A list that would switch off every active user of the head office the store has is held ({@link #holds}): the store applies
 * nothing of it until its administrator confirms.
 */
@Getter
public final class StoreUserPlan {

	public enum Kind {
		/** Nobody has this login at the store: a new user, with the first password. */
		CREATED,
		/**
		 * The store's own user with the same login and the same name: the head office's from now on, history and password kept. An
		 * inactive one ({@link Line#reactivated}) starts as a new account: the head office's first password, not their old badge.
		 */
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

		/** Taken over from an account that was inactive at the store: nobody used it, its old password and badge do not come back. */
		public boolean reactivated() {
			return kind == Kind.TAKEN_OVER && !row.isActive();
		}

		/**
		 * The first password is to be written: a new account, an inactive one taken over, or a later one given since. An active user
		 * taken over keeps the store's. Never an earlier one: a head office restored from a backup gives no old password again.
		 */
		public boolean needsPassword() {
			return kind == Kind.CREATED || reactivated() || kind == Kind.KEPT && user.getPasswordNumber() > number(row.getPassword());
		}

		/** The badge the account had at the store goes: it is taken over inactive, and the head office's does not replace it. */
		public boolean dropsOldBadge() {
			return reactivated() && row.getBadgeMark() != null && !(badgeDecided() && badgeHolder == null);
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
	/** The fewest active users of the head office a store has for a list that switches them all off to be held. */
	public static final int HELD_FROM = 2;

	/** The head office's users the list does not have any more: inactive, once their open session is closed, or at once ({@link #now}). */
	private final List<UserRow> switchedOff = new ArrayList<>();
	/** The keys the head office switched off at once. */
	private final Set<String> offNow = new HashSet<>();
	/** The active users of the head office the store has, without the ones who already wait for their closing. */
	private int followed;
	/** Among them, the ones this list switches off. */
	private int followedOff;
	/** The active users of the store the list does not know: they stay active. */
	private final List<UserRow> toSettle = new ArrayList<>();

	private StoreUserPlan() {
	}

	/** {@code secret}: the one of this store and its head office, for the marks of the badges ({@link #badgeMark}). */
	public static StoreUserPlan of(StoreUserListDTO list, Collection<RoleRow> storeRoles, Collection<UserRow> storeUsers,
			String secret) {
		StoreUserPlan plan = new StoreUserPlan();
		if (list.getOffNow() != null) {
			plan.offNow.addAll(list.getOffNow());
		}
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
			if (!row.isActive() || StoreUserRules.reservedLogin(row.getLogin())) {
				continue;
			}
			boolean counted = row.getKey() != null && !Boolean.TRUE.equals(row.getWaiting());
			if (counted) {
				plan.followed++;
			}
			if (!concerned.contains(row)) {
				(row.getKey() == null ? plan.toSettle : plan.switchedOff).add(row);
				if (counted) {
					plan.followedOff++;
				}
			}
		}
		plan.checkBadges(storeUsers, secret);
		return plan;
	}

	/** Switched off at once by the head office: inactive when the list is applied, whatever their session. */
	public boolean now(UserRow row) {
		return row.getKey() != null && offNow.contains(row.getKey());
	}

	/**
	 * The list would switch off every active user of the head office this store has, {@link #HELD_FROM} or more, an empty list
	 * included: more often a mistake at the head office (the wrong stores, a backup restored) than a decision, and the store would be
	 * left with its administrator alone. The store applies nothing of it until its administrator confirms; a later list that leaves
	 * one of them is applied as usual.
	 */
	public boolean holds() {
		return followed >= HELD_FROM && followedOff == followed;
	}

	/** How many users a held list would switch off. */
	public int heldCount() {
		return followedOff;
	}

	/**
	 * A badge is one person's. The head office's own are unique; one of them may be somebody else's in this store: that user keeps
	 * it, unless they give it up in the same list (another badge, or switched off). A user refused keeps the badge they had, which
	 * may refuse another one: looked at again until nothing changes.
	 */
	private void checkBadges(Collection<UserRow> storeUsers, String secret) {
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
				if (line.row != null && (line.reactivated() || line.badgeDecided() && line.badgeHolder == null)) {
					givenUp.add(line.row);
				}
			}
			for (Line line : lines) {
				if (line.badgeDecided() && line.badgeHolder == null && line.user.getBadge() != null) {
					String mark = badgeMark(secret, line.user.getBadge());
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

	/**
	 * What a store tells of a badge: enough to know the same one (whatever the capitals, as its database), never the code. Keyed
	 * (HMAC-SHA256, 16 characters) with the secret the store and its head office share ({@link StoreUserRules#markSecret}): who
	 * reads what a store told cannot try badge codes against it without that secret, and two stores never tell the same mark.
	 */
	public static String badgeMark(String secret, String badge) {
		if (badge == null || badge.trim().isEmpty()) {
			return null;
		}
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			String key = secret == null || secret.isEmpty() ? "zsretail" : secret; // never an empty key: a store without one tells nobody
			mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			byte[] digest = mac.doFinal(("badge:" + StoreUserRules.upper(badge)).getBytes(StandardCharsets.UTF_8));
			StringBuilder hex = new StringBuilder(16);
			for (int i = 0; i < 8; i++) {
				hex.append(Character.forDigit((digest[i] >> 4) & 0xF, 16)).append(Character.forDigit(digest[i] & 0xF, 16));
			}
			return hex.toString();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HmacSHA256 is not available", e);
		}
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

	private static long number(Long value) {
		return value == null ? 0 : value;
	}
}
