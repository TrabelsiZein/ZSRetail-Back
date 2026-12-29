package com.digithink.zsretail.core.link.dto;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * 3.13.0: the roles and the users a head office gives to one store (docs/modules/store-users.md): one record of the copies down
 * USERS, every role and the active users addressed to that store. The version is made from the content, as the sellers'
 * ({@link SellerListDTO}); a password and a badge count by their number, so neither is in it, not even as a mark.
 * <p>
 * The number of a first password is the time it was given (milliseconds, never the same twice for a user): a store writes one only
 * when it is later than the one it has, so a head office restored from a backup does not bring an older password back, and the
 * next one it gives is later than any the store has.
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class StoreUserListDTO {

	/** The code of the one record. */
	public static final String CODE = "ALL";

	private String code = CODE;

	private String version;

	private List<Role> roles = new ArrayList<>();

	private List<User> users = new ArrayList<>();

	/**
	 * The keys of the users of this store switched off "at once": inactive when the list arrives, an open session or not. The others
	 * the list does not have any more wait for the closing of their session. Sorted.
	 */
	private List<String> offNow = new ArrayList<>();

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Role {
		/** The head office's role. */
		private String key;
		/** Its technical name (RESPONSIBLE...): never changes, the store finds its own role by it. */
		private String name;
		private String label;
		private boolean posRole;
		/** Sorted. */
		private List<String> rights = new ArrayList<>();
	}

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	@JsonInclude(JsonInclude.Include.NON_NULL)
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class User {
		/** The head office's user, whatever their login or name become; not their id, which a restored backup gives again. */
		private String key;
		private String login;
		private String name;
		/** The name of a role of the list. */
		private String role;
		/** The number of the head office's last decision on the badge; 0: it decided nothing, the store's stays. */
		private int badgeNumber;
		/** The badge decided; null: none. Never in a log. */
		@ToString.Exclude
		private String badge;
		/** The number of the last first password given: when it was, in milliseconds. */
		private long passwordNumber;
		/** The user chooses their own password at their first sign-in in the store. */
		private boolean mustChoose;
		/** The bcrypt hash of that first password: only to a store that lacks it (HoStoreUserLists). Never in a log. */
		@ToString.Exclude
		private String passwordHash;
	}

	/** These roles and users sorted by name and login, with their version. */
	public static StoreUserListDTO of(Collection<Role> roles, Collection<User> users) {
		return of(roles, users, Collections.emptyList());
	}

	/** The same, with the keys of the users switched off at once ({@link #offNow}). */
	public static StoreUserListDTO of(Collection<Role> roles, Collection<User> users, Collection<String> offNow) {
		StoreUserListDTO list = new StoreUserListDTO();
		list.roles = new ArrayList<>(roles);
		list.roles.sort(Comparator.comparing(Role::getName));
		list.users = new ArrayList<>(users);
		list.users.sort(Comparator.comparing(User::getLogin));
		StringBuilder content = new StringBuilder();
		for (Role role : list.roles) {
			Collections.sort(role.rights = new ArrayList<>(role.rights));
			add(content, role.key, role.name, role.label, String.valueOf(role.posRole), String.join(",", role.rights));
		}
		for (User user : list.users) {
			add(content, user.key, user.login, user.name, user.role, String.valueOf(user.badgeNumber),
					String.valueOf(user.passwordNumber));
		}
		list.offNow = new ArrayList<>(offNow);
		Collections.sort(list.offNow);
		for (String key : list.offNow) { // none: the version of a list without them stays the one it was
			add(content, "off-now", key);
		}
		list.version = SellerListDTO.mark(content.toString());
		return list;
	}

	private static void add(StringBuilder content, String... parts) {
		for (String part : parts) {
			content.append(part.length()).append(':').append(part);
		}
	}
}
