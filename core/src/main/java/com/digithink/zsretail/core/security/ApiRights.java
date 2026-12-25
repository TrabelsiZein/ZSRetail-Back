package com.digithink.zsretail.core.security;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ApplicationModeService;

/**
 * 3.12.0, the rights of the API, step 3 (docs/modules/api-rights.md): who may call each address that is not a read, read once
 * from the one list api-rights.txt, the column of this application. Every such address names its right, is open and says why, or
 * is closed; ApiRightsListTest (store and head office) fails on one that is not in the list. {@link ApiRightsGuard} applies it.
 */
@Component
public class ApiRights {

	static final String LIST = "/api-rights.txt";

	public enum State {
		/** One of the rights is needed. */
		RIGHT,
		/** Nothing but a sign-in, and why. */
		OPEN,
		/** Nobody: no screen and no application uses it here. */
		CLOSED,
		/** Not in the list, or said not to exist in this application. */
		UNKNOWN
	}

	/** What the list says of one address. */
	public static final class Rule {

		static final Rule UNKNOWN = new Rule(State.UNKNOWN, Collections.emptySet(), null);

		private final State state;
		private final Set<String> rights;
		private final String why;

		private Rule(State state, Set<String> rights, String why) {
			this.state = state;
			this.rights = rights;
			this.why = why;
		}

		public State getState() {
			return state;
		}

		/** Any one of them is enough. */
		public Set<String> getRights() {
			return rights;
		}

		/** Why it is open. */
		public String getWhy() {
			return why;
		}

		boolean heldBy(Set<String> held) {
			for (String right : rights) {
				if (held.contains(right)) {
					return true;
				}
			}
			return false;
		}

		private static Rule of(String said, String line) {
			if ("-".equals(said)) {
				return UNKNOWN;
			}
			if ("CLOSED".equals(said)) {
				return new Rule(State.CLOSED, Collections.emptySet(), null);
			}
			if (said.startsWith("OPEN ")) {
				return new Rule(State.OPEN, Collections.emptySet(), said.substring("OPEN ".length()).trim());
			}
			List<String> rights = Arrays.asList(said.split(" or "));
			if (!rights.stream().allMatch(right -> right.matches("(read|write|delete):[a-z-]+"))) {
				throw new IllegalStateException(LIST + ": not a right, OPEN with its reason, CLOSED or -: " + line);
			}
			return new Rule(State.RIGHT, Collections.unmodifiableSet(new LinkedHashSet<>(rights)), null);
		}
	}

	private final Map<String, Rule> rules;

	@Autowired
	public ApiRights(ApplicationModeService mode) {
		this(mode.isHeadOffice());
	}

	public ApiRights(boolean headOffice) {
		this.rules = Collections.unmodifiableMap(read(headOffice ? 2 : 1));
	}

	/** {@code address}: "POST /item/{id}/adjust-stock", the path as its controller declares it. */
	public Rule of(String address) {
		return rules.getOrDefault(address, Rule.UNKNOWN);
	}

	/** Every address of this application's column, a "-" left out. */
	public Map<String, Rule> all() {
		return rules;
	}

	private static Map<String, Rule> read(int column) {
		try (BufferedReader list = new BufferedReader(
				new InputStreamReader(ApiRights.class.getResourceAsStream(LIST), StandardCharsets.UTF_8))) {
			Map<String, Rule> rules = new LinkedHashMap<>();
			for (String line : list.lines().map(String::trim).filter(text -> !text.isEmpty() && !text.startsWith("#"))
					.collect(Collectors.toList())) {
				String[] said = line.split("\\s*\\|\\s*");
				if (said.length != 3) {
					throw new IllegalStateException(LIST + ": three columns wanted: " + line);
				}
				Rule rule = Rule.of(said[column], line);
				if (rule != Rule.UNKNOWN && rules.put(said[0], rule) != null) {
					throw new IllegalStateException(LIST + ": twice in the list: " + said[0]);
				}
			}
			return rules;
		} catch (IOException e) {
			throw new IllegalStateException(LIST + " cannot be read", e);
		}
	}
}
