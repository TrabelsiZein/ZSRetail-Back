package com.digithink.zsretail.core.security;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.repository.AppRoleRepository;

/**
 * 3.12.0: the rights of each role kept in memory for {@link ApiRightsGuard}, so that a request asks the database nothing more.
 * A role changed on its page is read again at once ({@link #forget}, AppRoleService); one changed by a script, after a minute.
 * A right that seems to be missing is always read again before anything is said ({@link #fresh}).
 */
@Component
public class RoleRights {

	static final long KEPT_MILLIS = 60_000;

	/** A role as it was read. */
	static final class Role {

		static final Role NONE = new Role("none", Collections.emptySet(), Long.MAX_VALUE);

		private final String name;
		private final Set<String> rights;
		private final long until;

		private Role(String name, Set<String> rights, long until) {
			this.name = name;
			this.rights = rights;
			this.until = until;
		}

		String getName() {
			return name;
		}

		Set<String> getRights() {
			return rights;
		}
	}

	private final Map<Long, Role> roles = new ConcurrentHashMap<>();
	private final Function<Long, Optional<AppRole>> read;
	private final LongSupplier clock;

	@Autowired
	public RoleRights(AppRoleRepository repository) {
		this(repository::findById, System::currentTimeMillis);
	}

	RoleRights(Function<Long, Optional<AppRole>> read, LongSupplier clock) {
		this.read = read;
		this.clock = clock;
	}

	/** The role as kept; read when it is not, or for more than a minute. No role: no right. */
	Role of(Long id) {
		if (id == null) {
			return Role.NONE;
		}
		Role kept = roles.get(id);
		return kept != null && kept.until > clock.getAsLong() ? kept : fresh(id);
	}

	/** The role as it is in the database now. */
	Role fresh(Long id) {
		if (id == null) {
			return Role.NONE;
		}
		AppRole found = read.apply(id).orElse(null);
		if (found == null) {
			roles.remove(id);
			return Role.NONE;
		}
		Role role = new Role(found.getName(), found.getPermissions() == null ? Collections.emptySet()
				: Collections.unmodifiableSet(new HashSet<>(found.getPermissions())), clock.getAsLong() + KEPT_MILLIS);
		roles.put(id, role);
		return role;
	}

	/** The role was changed or deleted. */
	public void forget(Long id) {
		if (id != null) {
			roles.remove(id);
		}
	}
}
