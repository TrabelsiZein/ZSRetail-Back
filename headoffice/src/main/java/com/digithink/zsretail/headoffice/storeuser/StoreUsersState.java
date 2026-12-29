package com.digithink.zsretail.headoffice.storeuser;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.RoleRow;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.UserRow;
import com.digithink.zsretail.core.link.dto.StoreUserListDTO;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.core.storeuser.StoreUserPlan;
import com.digithink.zsretail.core.storeuser.StoreUserRules;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserReport;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 3.13.0: where one store is with the head office's users and roles, from what it last told; and what its list would do there
 * ({@link StoreUserPlan}, the store's own rules), before the validation too. As the sellers' StoreSellersState.
 */
@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
public final class StoreUsersState {

	public enum State {
		/** The store never called the head office. */
		UNKNOWN,
		/** Older than 3.13.0. */
		TOO_OLD,
		/** The store manages its users itself. */
		NOT_FOLLOWING,
		/** The store waits for them, but nobody validated the list at the head office. */
		NOT_VALIDATED,
		/** The store does not have its present list yet (or just started: it asks again). */
		WAITING,
		/** The store has its present list. */
		RECEIVED,
		/** The store refuses its present list whole and keeps what it has: reason, details. */
		REFUSED,
		/** The store could not write it for a technical cause and tries again at each heartbeat: reason TECHNICAL_ERROR, details. */
		ERROR,
		/**
		 * "Liste retenue": the list would switch off every active user of the head office the store has (details.count), so the
		 * store applied nothing of it; its administrator confirms it there, or a later list that leaves one of them releases it.
		 */
		HELD
	}

	public enum Reason {
		/** The login is somebody else's there: the user is not applied (storeName: whose). */
		OTHER_NAME,
		/** The badge is somebody else's there: the user is applied without it (holder: whose login). */
		BADGE_TAKEN
	}

	/** Something of a user of the head office the store does not take. */
	@Getter
	@AllArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static final class Conflict {
		private final String login;
		private final String name;
		private final Reason reason;
		private final String storeName;
		private final String holder;
	}

	/**
	 * A user, their role (its technical name); {@code storeRole}: the one they have at the store, when it is another one;
	 * {@code reactivated}: taken over from an inactive account, active again with the head office's first password and without the
	 * badge it had; {@code now}: switched off at once, whatever their open session.
	 */
	@Getter
	@AllArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public static final class Person {
		private final String login;
		private final String name;
		private final String role;
		private final String storeRole;
		private final Boolean reactivated;
		private final Boolean now;

		Person(String login, String name, String role, String storeRole) {
			this(login, name, role, storeRole, null, null);
		}
	}

	/** A role the list changes there: the rights it gains and loses. */
	@Getter
	@AllArgsConstructor
	public static final class RoleChange {
		private final String name;
		private final String label;
		private final boolean created;
		private final Set<String> added;
		private final Set<String> removed;
	}

	/** What the list will do once the store has it. */
	@Getter
	@AllArgsConstructor
	public static final class Expected {
		private final List<Person> created;
		private final List<Person> takenOver;
		private final List<Person> switchedOff;
		private final List<RoleChange> roles;
	}

	private static final int[] FROM_VERSION = { 3, 13, 0 };

	private final Long storeId;
	private final String code;
	private final String name;
	private final boolean active;
	private final LocalDateTime lastContact;
	private State state;
	/** When the store told its users last (it tells them only when they changed); absent: it did not yet. */
	private LocalDateTime toldAt;
	private String reason;
	private Map<String, String> details;
	/** Known once the store told its users, as all that follows. */
	private List<Conflict> conflicts;
	/** The active users of the store the head office does not have: they stay as they are until somebody settles them. */
	private List<Person> toSettle;
	/** Switched off at the head office, still active there: until their open session is closed. */
	private List<Person> closing;
	/** The rights the store does not know, being older than its head office: left out of its roles. */
	private List<String> unknownRights;
	private Expected expected;
	/** Only {@link State#WAITING}: the logins of the users, the technical names of the roles, the store does not have as they are now. */
	private List<String> waiting;
	private List<String> waitingRoles;

	StoreUsersState(Store store, boolean validated, StoreUserListDTO list, HoUserReport row) {
		this.storeId = store.getId();
		this.code = store.getCode();
		this.name = store.getName();
		this.active = Boolean.TRUE.equals(store.getActive());
		this.lastContact = store.getLastContact();
		HeadOfficeHeartbeatDTO.Users told = HoStoreUserLists.told(row);
		if (store.getLastContact() == null) {
			state = State.UNKNOWN;
		} else if (!Store.versionAtLeast(store.getAppVersion(), FROM_VERSION)) {
			state = State.TOO_OLD;
		} else if (!DataOwner.HEAD_OFFICE.name().equals(store.getOwnerUsers())) {
			state = State.NOT_FOLLOWING;
		} else {
			state = !validated ? State.NOT_VALIDATED : told == null ? State.WAITING : state(told, list.getVersion());
			if (told != null) {
				toldAt = row.getReportedAt();
				if (state == State.REFUSED || state == State.ERROR || state == State.HELD) {
					reason = told.getReason();
					details = told.getDetails();
				}
				if (told.getRows() != null) {
					compare(told, list, store.getApiKeyHash());
				}
			}
		}
	}

	private static State state(HeadOfficeHeartbeatDTO.Users told, String version) {
		if (version.equals(told.getRefusedVersion()) && told.getReason() != null) {
			return HeadOfficeHeartbeatDTO.Users.TECHNICAL_ERROR.equals(told.getReason()) ? State.ERROR
					: HeadOfficeHeartbeatDTO.Users.HELD.equals(told.getReason()) ? State.HELD : State.REFUSED;
		}
		return version.equals(told.getVersion()) ? State.RECEIVED : State.WAITING;
	}

	private void compare(HeadOfficeHeartbeatDTO.Users told, StoreUserListDTO list, String secret) {
		StoreUserPlan plan = StoreUserPlan.of(list, HoStoreUserLists.rolesOf(told), told.getRows(), secret);
		unknownRights = told.getUnknownRights();
		conflicts = new ArrayList<>();
		for (StoreUserPlan.Line line : plan.getLines()) {
			String login = line.getUser().getLogin(), person = line.getUser().getName();
			if (line.getKind() == StoreUserPlan.Kind.OTHER_NAME) {
				conflicts.add(new Conflict(login, person, Reason.OTHER_NAME, line.getRow() == null ? null : line.getRow().getName(), null));
			} else if (line.getBadgeHolder() != null) {
				conflicts.add(new Conflict(login, person, Reason.BADGE_TAKEN, null, line.getBadgeHolder().getLogin()));
			}
		}
		toSettle = people(plan.getToSettle());
		closing = new ArrayList<>();
		List<Person> off = new ArrayList<>();
		for (UserRow gone : plan.getSwitchedOff()) {
			(Boolean.TRUE.equals(gone.getWaiting()) && !plan.now(gone) ? closing : off).add(new Person(gone.getLogin(), gone.getName(),
					gone.getRole(), null, null, plan.now(gone) ? Boolean.TRUE : null));
		}
		if (state == State.RECEIVED) {
			return;
		}
		List<RoleChange> roles = new ArrayList<>();
		List<String> rolesNow = new ArrayList<>();
		for (StoreUserPlan.RoleLine line : plan.getRoles()) {
			Set<String> added = new TreeSet<>(line.getAdded());
			added.removeAll(unknownRights == null ? Collections.emptyList() : unknownRights);
			if (line.getRow() == null || !added.isEmpty() || !line.getRemoved().isEmpty()) {
				roles.add(new RoleChange(line.getRole().getName(), line.getRole().getLabel(), line.getRow() == null, added,
						line.getRemoved()));
			}
			if (line.getRow() == null || !added.isEmpty() || !line.getRemoved().isEmpty() || !sameRole(line.getRole(), line.getRow())) {
				rolesNow.add(line.getRole().getName());
			}
		}
		expected = new Expected(people(plan, StoreUserPlan.Kind.CREATED), people(plan, StoreUserPlan.Kind.TAKEN_OVER), off, roles);
		if (state == State.WAITING) {
			waitingRoles = rolesNow;
			waiting = new ArrayList<>();
			for (StoreUserPlan.Line line : plan.getLines()) {
				if (line.getKind() != StoreUserPlan.Kind.OTHER_NAME && !hasAsNow(line)) {
					waiting.add(line.getUser().getLogin());
				}
			}
			off.forEach(person -> waiting.add(person.getLogin()));
		}
	}

	private static boolean sameRole(StoreUserListDTO.Role role, RoleRow row) {
		return role.getKey().equals(row.getKey()) && role.getLabel().equals(row.getLabel()) && role.isPosRole() == row.isPosRole();
	}

	private static boolean hasAsNow(StoreUserPlan.Line line) {
		StoreUserListDTO.User user = line.getUser();
		UserRow row = line.getRow();
		return line.getKind() == StoreUserPlan.Kind.KEPT && row.isActive() && row.getWaiting() == null
				&& user.getLogin().equals(row.getLogin()) && user.getName().equals(row.getName())
				&& StoreUserRules.upper(user.getRole()).equals(StoreUserRules.upper(row.getRole())) && !line.needsPassword()
				&& (!line.badgeDecided() || line.getBadgeHolder() != null);
	}

	private static List<Person> people(StoreUserPlan plan, StoreUserPlan.Kind kind) {
		List<Person> people = new ArrayList<>();
		for (StoreUserPlan.Line line : plan.lines(kind)) {
			String role = line.getUser().getRole();
			String there = line.getRow() == null || role.equalsIgnoreCase(line.getRow().getRole()) ? null : line.getRow().getRole();
			people.add(new Person(line.getUser().getLogin(), line.getUser().getName(), role, there,
					line.reactivated() ? Boolean.TRUE : null, null));
		}
		return people;
	}

	private static List<Person> people(List<UserRow> rows) {
		List<Person> people = new ArrayList<>();
		rows.forEach(row -> people.add(person(row)));
		return people;
	}

	private static Person person(UserRow row) {
		return new Person(row.getLogin(), row.getName(), row.getRole(), null);
	}
}
