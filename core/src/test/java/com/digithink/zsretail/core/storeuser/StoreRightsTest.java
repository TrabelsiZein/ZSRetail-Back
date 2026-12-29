package com.digithink.zsretail.core.storeuser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.service.ZZDataInitializer;

/** 3.13.0: {@link StoreRights} has every right of a store, so a head office can tick it and a store never leaves out one of its own. */
class StoreRightsTest {

	/** The rights a start gives to a role, and those with a French name in the journal (AdminLabels). */
	private static Set<String> everyRight() throws Exception {
		Set<String> found = new TreeSet<>();
		for (Field field : ZZDataInitializer.class.getDeclaredFields()) {
			if (Modifier.isStatic(field.getModifiers()) && Collection.class.isAssignableFrom(field.getType())) {
				field.setAccessible(true);
				((Collection<?>) field.get(null)).forEach(right -> found.add(String.valueOf(right)));
			}
		}
		Field labels = Class.forName("com.digithink.zsretail.core.eventlog.service.AdminLabels").getDeclaredField("RIGHTS");
		labels.setAccessible(true);
		((Map<?, ?>) labels.get(null)).keySet().forEach(right -> found.add(String.valueOf(right)));
		return found.stream().filter(right -> right.matches("(read|write|delete|till):.*")).collect(Collectors.toCollection(TreeSet::new));
	}

	@Test
	@DisplayName("Every right of the application but the head office's own pages is a right of a store: a new one goes into StoreRights")
	void complete() throws Exception {
		Set<String> missing = StoreRights.unknown(everyRight());
		missing.removeIf(right -> right.contains("-headoffice"));
		assertEquals(Collections.emptySet(), missing);
		assertTrue(StoreRights.all().stream().noneMatch(right -> right.contains("-headoffice")), "no page of a head office for a store");
	}

	@Test
	@DisplayName("The two first roles of a head office's list: the Responsable and the Caissier of a new store, every right known")
	void firstRoles() {
		for (AppRole role : ZZDataInitializer.defaultStoreRoles()) {
			assertEquals(Collections.emptySet(), StoreRights.unknown(role.getPermissions()), role.getName());
			assertFalse(role.getPermissions().isEmpty());
		}
		assertEquals(Arrays.asList("RESPONSIBLE Responsable false", "POS_USER Caissier true"), ZZDataInitializer.defaultStoreRoles().stream()
				.map(role -> role.getName() + " " + role.getLabel() + " " + role.getIsPosRole()).collect(Collectors.toList()));
	}

	@Test
	@DisplayName("A right of a newer head office is unknown, whatever its form")
	void unknown() {
		assertEquals(new TreeSet<>(Arrays.asList("read:of-the-future", "")), StoreRights.unknown(Arrays.asList("read:home",
				"read:of-the-future", "")));
		assertFalse(StoreRights.knows(null));
	}
}
