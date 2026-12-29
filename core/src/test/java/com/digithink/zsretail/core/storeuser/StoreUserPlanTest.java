package com.digithink.zsretail.core.storeuser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

	/** The secret of the store and its head office, for the marks of the badges. */
	private static final String SECRET = StoreUserRules.markSecret("the-key-of-the-store");

	private static StoreUserListDTO.User user(String login, String name, int badgeNumber, String badge) {
		return new StoreUserListDTO.User("k-" + login, login, name, "POS_USER", badgeNumber, badge, 1, true, null);
	}

	/** A user of the store: the head office's (by the key "k-login") when {@code password} says which first password they had. */
	private static UserRow row(String login, String name, boolean active, Integer password, Integer badgeNumber, String badge) {
		return new UserRow(login, name, "POS_USER", active, password == null ? null : "k-" + login,
				password == null ? null : password.longValue(), badgeNumber, StoreUserPlan.badgeMark(SECRET, badge), null);
	}

	private static StoreUserPlan plan(List<StoreUserListDTO.User> list, UserRow... rows) {
		return plan(list, Collections.emptyList(), rows);
	}

	private static StoreUserPlan plan(List<StoreUserListDTO.User> list, List<String> offNow, UserRow... rows) {
		StoreUserListDTO.Role cashier = new StoreUserListDTO.Role("r", "POS_USER", "Caissier", true, Arrays.asList("read:home"));
		return StoreUserPlan.of(StoreUserListDTO.of(Collections.singletonList(cashier), list, offNow),
				Collections.singletonList(new RoleRow("pos_user", "Caissier", true, Collections.singleton("till:discount"), null)),
				Arrays.asList(rows), SECRET);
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
	@DisplayName("A first password: for a new account and when a later one is given; never for an active user taken over")
	void password() {
		StoreUserListDTO.User again = user("bilel", "Bilel", 0, null);
		again.setPasswordNumber(2);
		assertEquals("amel TAKEN_OVER, bilel KEPT password |  | ", said(plan(Arrays.asList(user("amel", "Amel", 0, null), again),
				row("amel", "Amel", true, null, null, null), row("bilel", "Bilel", true, 1, null, null))));
	}

	@Test
	@DisplayName("Review, finding 10: a head office restored from a backup gives no older first password again; the one it gives after,"
			+ " at a later time, is applied")
	void olderPasswordNeverComesBack() {
		StoreUserListDTO.User restored = user("bilel", "Bilel", 0, null);
		restored.setPasswordNumber(1_000L); // the backup's; the store applied the one of 5,000 since
		UserRow has = row("bilel", "Bilel", true, 5_000, null, null);
		assertEquals("bilel KEPT |  | ", said(plan(Collections.singletonList(restored), has)));
		restored.setPasswordNumber(5_000L);
		assertEquals("bilel KEPT |  | ", said(plan(Collections.singletonList(restored), has)));
		restored.setPasswordNumber(1_767_000_000_000L); // a new one, given after the restore: its number is the time
		assertEquals("bilel KEPT password |  | ", said(plan(Collections.singletonList(restored), has)));
	}

	@Test
	@DisplayName("Review, finding 2: an inactive account of the store taken over starts as a new one, with the head office's first"
			+ " password and without the badge it had; that badge is free for somebody else in the same list")
	void inactiveAccountTakenOver() {
		StoreUserPlan plan = plan(Arrays.asList(user("amel", "Amel", 0, null), user("bilel", "Bilel", 1, "BADGE-01")),
				row("amel", "Amel", false, null, null, "BADGE-01"));
		assertEquals("amel TAKEN_OVER password, bilel CREATED password |  | ", said(plan));
		StoreUserPlan.Line amel = plan.getLines().get(0);
		assertTrue(amel.reactivated());
		assertTrue(amel.dropsOldBadge(), "the head office decided nothing on their badge: the old one goes all the same");
		assertFalse(plan.getLines().get(1).reactivated());

		StoreUserPlan given = plan(Collections.singletonList(user("amel", "Amel", 1, "BADGE-02")),
				row("amel", "Amel", false, null, null, "BADGE-01"));
		assertFalse(given.getLines().get(0).dropsOldBadge(), "the head office's badge replaces it");

		StoreUserPlan active = plan(Collections.singletonList(user("amel", "Amel", 0, null)),
				row("amel", "Amel", true, null, null, "BADGE-01"));
		assertFalse(active.getLines().get(0).reactivated());
		assertFalse(active.getLines().get(0).needsPassword(), "an active user taken over keeps their password");
		assertFalse(active.getLines().get(0).dropsOldBadge(), "and their badge");
	}

	@Test
	@DisplayName("Review, finding 1: the users the head office switched off at once are told by their key; the others wait for their closing")
	void switchedOffAtOnce() {
		UserRow gone = row("gone", "Gone", true, 1, null, null);
		UserRow later = row("later", "Later", true, 1, null, null);
		StoreUserPlan plan = plan(Collections.singletonList(user("amel", "Amel", 0, null)), Collections.singletonList("k-gone"),
				row("amel", "Amel", true, 1, null, null), gone, later, row("own", "Own", true, null, null, null));
		assertEquals("amel KEPT | gone,later | own", said(plan));
		assertTrue(plan.now(gone));
		assertFalse(plan.now(later));
		assertFalse(plan.now(row("own", "Own", true, null, null, null)));

		StoreUserListDTO.Role cashier = new StoreUserListDTO.Role("r", "POS_USER", "Caissier", true, Arrays.asList("read:home"));
		List<StoreUserListDTO.Role> roles = Collections.singletonList(cashier);
		String without = StoreUserListDTO.of(roles, new ArrayList<>()).getVersion();
		assertEquals(without, StoreUserListDTO.of(roles, new ArrayList<>(), new ArrayList<>()).getVersion());
		assertNotEquals(without, StoreUserListDTO.of(roles, new ArrayList<>(), Collections.singletonList("k-gone")).getVersion(),
				"switched off at once after: the store is told another version and asks for the list");
	}

	@Test
	@DisplayName("Review, finding 4: a list that switches off every active user of the head office a store has, two or more, is held; an"
			+ " empty list too; one user, one who stays, or one who already waits for their closing: applied as usual")
	void heldList() {
		UserRow amel = row("amel", "Amel", true, 1, null, null);
		UserRow bilel = row("bilel", "Bilel", true, 1, null, null);
		UserRow own = row("own", "Own", true, null, null, null);
		UserRow admin = row("admin", "Admin", true, null, null, null);

		StoreUserPlan empty = plan(new ArrayList<>(), amel, bilel, own, admin);
		assertTrue(empty.holds());
		assertEquals(2, empty.heldCount());
		assertTrue(plan(Collections.singletonList(user("chiheb", "Chiheb", 0, null)), amel, bilel, own).holds(),
				"other users instead of them: every user the store had is switched off all the same");
		assertTrue(plan(new ArrayList<>(), Arrays.asList("k-amel", "k-bilel"), amel, bilel).holds(), "at once or not");

		assertFalse(plan(new ArrayList<>(), amel, own, admin).holds(), "one user of the head office: a decision, not a mistake");
		assertFalse(plan(Collections.singletonList(user("amel", "Amel", 0, null)), amel, bilel).holds(), "one of them stays");
		assertFalse(plan(new ArrayList<>(), own, admin).holds(), "the store's own users are never switched off");
		assertFalse(plan(new ArrayList<>(), row("amel", "Amel", false, 1, null, null), row("bilel", "Bilel", false, 1, null, null))
				.holds(), "already inactive");

		UserRow waiting = row("bilel", "Bilel", true, 1, null, null);
		waiting.setWaiting(true); // switched off by an earlier list, their session still open
		assertFalse(plan(new ArrayList<>(), amel, waiting).holds(), "the second one switched off after the first: not everybody at once");
	}

	@Test
	@DisplayName("Review, finding 9: the mark of a badge is keyed with the secret of the store and its head office; the same badge"
			+ " whatever the capitals, another mark with another secret, never the code")
	void badgeMarkIsKeyed() {
		String mark = StoreUserPlan.badgeMark(SECRET, "Badge-01");
		assertEquals(16, mark.length());
		assertEquals(mark, StoreUserPlan.badgeMark(SECRET, " BADGE-01 "));
		assertNotEquals(mark, StoreUserPlan.badgeMark(SECRET, "BADGE-02"));
		assertNotEquals(mark, StoreUserPlan.badgeMark(StoreUserRules.markSecret("the-key-of-another-store"), "BADGE-01"));
		assertNotEquals(mark, com.digithink.zsretail.core.link.dto.SellerListDTO.mark("badge:BADGE-01"), "not the plain mark of before");
		assertFalse(mark.toUpperCase().contains("BADGE"));
		assertNull(StoreUserPlan.badgeMark(SECRET, null));
		assertNull(StoreUserPlan.badgeMark(SECRET, "  "));
		assertEquals(16, StoreUserPlan.badgeMark(null, "BADGE-01").length(), "a store without a key tells nobody: a mark all the same");
		// the secret is the text a head office keeps for the store (ho_store.api_key_hash): the SHA-256 of its key, in hexadecimal
		assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", StoreUserRules.markSecret("abc"));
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
