package com.digithink.zsretail.core.storeuser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.RoleRow;
import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatDTO.UserRow;
import com.digithink.zsretail.core.link.dto.StoreUserListDTO;

/** 3.13.0: the rules of {@link StoreUserPlan}, the same at the head office's preview and at the store. */
class StoreUserPlanTest {

	private static StoreUserListDTO.User user(String login, String name, int badgeNumber, String badge) {
		return new StoreUserListDTO.User("k-" + login, login, name, "POS_USER", badgeNumber, badge, 1, true, null);
	}

	/** A user of the store: the head office's (by the key "k-login") when {@code password} says which first password they had. */
	private static UserRow row(String login, String name, boolean active, Integer password, Integer badgeNumber, String badge) {
		return new UserRow(login, name, "POS_USER", active, password == null ? null : "k-" + login, password, badgeNumber,
				StoreUserPlan.badgeMark(badge), null);
	}

	private static StoreUserPlan plan(List<StoreUserListDTO.User> list, UserRow... rows) {
		StoreUserListDTO.Role cashier = new StoreUserListDTO.Role("r", "POS_USER", "Caissier", true, Arrays.asList("read:home"));
		return StoreUserPlan.of(StoreUserListDTO.of(Collections.singletonList(cashier), list),
				Collections.singletonList(new RoleRow("pos_user", "Caissier", true, Collections.singleton("till:discount"), null)),
				Arrays.asList(rows));
	}

	private static String said(StoreUserPlan plan) {
		return plan.getLines().stream().map(line -> line.getUser().getLogin() + " " + line.getKind()
				+ (line.needsPassword() ? " password" : "") + (line.getBadgeHolder() == null ? "" : " badge of "
						+ line.getBadgeHolder().getLogin())).collect(Collectors.joining(", "))
				+ " | " + logins(plan.getSwitchedOff()) + " | " + logins(plan.getToSettle());
	}

	private static String logins(List<UserRow> rows) {
		return rows.stream().map(UserRow::getLogin).collect(Collectors.joining(","));
	}

	@Test
	@DisplayName("New, taken over (capitals, accents and spaces apart), kept, another name; the store's own user absent from the list is to"
			+ " settle, the head office's is switched off; the inactive ones and admin are neither")
	void kinds() {
		StoreUserPlan plan = plan(Arrays.asList(user("amel", "Émilie  Ben Ali", 0, null), user("bilel", "Bilel", 0, null),
				user("chiheb", "Chiheb", 0, null), user("dora", "Dora", 0, null)),
				row("AMEL", "emilie ben ali", true, null, null, null), row("bilel", "Bilel", true, 1, null, null),
				row("dora", "Doria", true, null, null, null), row("own", "Own", true, null, null, null),
				row("off", "Off", false, null, null, null), row("gone", "Gone", true, 1, null, null),
				row("goneoff", "Gone off", false, 1, null, null), row("admin", "Admin", true, null, null, null));
		assertEquals("amel TAKEN_OVER, bilel KEPT, chiheb CREATED password, dora OTHER_NAME | gone | own", said(plan));
		assertTrue(plan.hasConflicts());
	}

	@Test
	@DisplayName("admin is never the head office's, whoever sends it, even with a key written by mistake")
	void admin() {
		StoreUserPlan plan = plan(Collections.singletonList(user("Admin", "Admin", 0, null)), row("admin", "Admin", true, 1, null, null));
		assertEquals("Admin OTHER_NAME |  | ", said(plan));
	}

	@Test
	@DisplayName("A first password: for a new account and when another number is given; never for a user taken over")
	void password() {
		StoreUserListDTO.User again = user("bilel", "Bilel", 0, null);
		again.setPasswordNumber(2);
		assertEquals("amel TAKEN_OVER, bilel KEPT password |  | ", said(plan(Arrays.asList(user("amel", "Amel", 0, null), again),
				row("amel", "Amel", true, null, null, null), row("bilel", "Bilel", true, 1, null, null))));
	}

	@Test
	@DisplayName("A badge: the one of a user of the store stays theirs; given up in the same list, it is free; two users exchange theirs; a"
			+ " refusal that keeps a badge refuses the next one too")
	void badges() {
		assertEquals("amel CREATED password badge of sami |  | sami", said(plan(Collections.singletonList(user("amel", "Amel", 1, "BADGE-01")),
				row("sami", "Sami", true, null, null, "badge-01"))));
		assertEquals("amel KEPT, bilel KEPT |  | ", said(plan(Arrays.asList(user("amel", "Amel", 2, "BADGE-02"),
				user("bilel", "Bilel", 2, "BADGE-01")), row("amel", "Amel", true, 1, 1, "BADGE-01"),
				row("bilel", "Bilel", true, 1, 1, "BADGE-02"))));
		assertEquals("amel CREATED password | gone | ", said(plan(Collections.singletonList(user("amel", "Amel", 1, "BADGE-01")),
				row("gone", "Gone", true, 1, 1, "BADGE-01"))));
		assertEquals("amel KEPT badge of sami, bilel KEPT badge of amel |  | sami", said(plan(Arrays.asList(
				user("amel", "Amel", 2, "BADGE-02"), user("bilel", "Bilel", 1, "BADGE-01")), row("amel", "Amel", true, 1, 1, "BADGE-01"),
				row("bilel", "Bilel", true, 1, null, null), row("sami", "Sami", true, null, null, "BADGE-02"))));
	}

	@Test
	@DisplayName("A role is found by its name, whatever the capitals; the rights it gains and loses")
	void roles() {
		StoreUserPlan.RoleLine line = plan(new ArrayList<>()).getRoles().get(0);
		assertEquals("[read:home] [till:discount]", line.getAdded() + " " + line.getRemoved());
	}

	@Test
	@DisplayName("The version changes with the number of a badge and of a password, never says them; neither is in the text of a list")
	void version() {
		StoreUserListDTO.User one = user("amel", "Amel", 1, "BADGE-01");
		StoreUserListDTO.User two = user("amel", "Amel", 1, "BADGE-02");
		two.setPasswordHash("$2a$hash");
		StoreUserListDTO first = StoreUserListDTO.of(new ArrayList<>(), Collections.singletonList(one));
		StoreUserListDTO same = StoreUserListDTO.of(new ArrayList<>(), Collections.singletonList(two));
		assertEquals(first.getVersion(), same.getVersion());
		assertFalse(same.toString().contains("BADGE-02") || same.toString().contains("$2a$"), same.toString());
		two.setBadgeNumber(2);
		assertNotEquals(first.getVersion(), StoreUserListDTO.of(new ArrayList<>(), Collections.singletonList(two)).getVersion());
		two.setBadgeNumber(1);
		two.setPasswordNumber(2);
		assertNotEquals(first.getVersion(), StoreUserListDTO.of(new ArrayList<>(), Collections.singletonList(two)).getVersion());
	}
}
