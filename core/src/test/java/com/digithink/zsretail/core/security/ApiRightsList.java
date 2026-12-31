package com.digithink.zsretail.core.security;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

import com.digithink.zsretail.core.security.ApiRights.Rule;
import com.digithink.zsretail.core.security.ApiRights.State;
import com.digithink.zsretail.core.support.Addresses;

/**
 * 3.12.0, the rights of the API, step 3: the list api-rights.txt against the code. Used by ApiRightsListTest of the store and of
 * the head office: a new address that is not a read, forgotten in the list, stops here.
 */
public final class ApiRightsList {

	private ApiRightsList() {
	}

	/** {@code notHere}: addresses of core that this application switches off, "-" in its column. */
	public static void check(boolean headOffice, String... notHere) {
		ApiRights list = new ApiRights(headOffice);
		Set<String> written = Addresses.declared();
		Set<String> missing = new TreeSet<>(written);
		missing.removeAll(list.all().keySet());
		java.util.Arrays.asList(notHere).forEach(missing::remove);
		Set<String> gone = new TreeSet<>(list.all().keySet());
		gone.removeAll(written);
		gone.removeAll(Addresses.declaredReads()); // 3.14.0: a read may have a line (the Excel files of the lists)
		Set<String> unknown = new TreeSet<>();
		Set<String> known = known();
		for (Rule rule : list.all().values()) {
			if (rule.getState() == State.RIGHT) {
				rule.getRights().stream().filter(right -> !known.contains(right)).forEach(unknown::add);
			}
		}
		assertAll(
				() -> assertEquals(Collections.emptySet(), missing,
						"not in core/src/main/resources" + ApiRights.LIST + ": give each one its right, OPEN and why, or CLOSED"),
				() -> assertEquals(Collections.emptySet(), gone, "in the list, but no controller of this application has it"),
				() -> assertEquals(Collections.emptySet(), unknown, "a right that no role is ever given"));
	}

	/** Every right the application gives a role at a start (ZZDataInitializer), and those of the Roles page (AdminLabels). */
	static Set<String> known() {
		Set<String> known = new TreeSet<>();
		try {
			for (Field field : Class.forName("com.digithink.zsretail.core.service.ZZDataInitializer").getDeclaredFields()) {
				if (Modifier.isStatic(field.getModifiers())) {
					field.setAccessible(true);
					Object value = field.get(null);
					if (value instanceof Collection) {
						((Collection<?>) value).forEach(right -> known.add(String.valueOf(right)));
					} else if (value instanceof String) {
						known.add((String) value);
					}
				}
			}
			Field labels = Class.forName("com.digithink.zsretail.core.eventlog.service.AdminLabels").getDeclaredField("RIGHTS");
			labels.setAccessible(true);
			((java.util.Map<?, ?>) labels.get(null)).keySet().forEach(right -> known.add(String.valueOf(right)));
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
		return known;
	}
}
