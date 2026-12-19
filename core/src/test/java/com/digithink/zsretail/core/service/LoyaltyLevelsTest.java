package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.LoyaltyConfigDTO;
import com.digithink.zsretail.core.dto.LoyaltyProgramDTO;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.exception.LoyaltyLevelRefusal;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.LoyaltyTransaction;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.8.0, loyalty member levels, step B1 (docs/modules/loyalty.md, "Levels (3.8.0)"): the programme's settings only.
 * The switch (off by default), the validity in months (0 by default), the levels (a name, the points a level starts
 * at): checked only with the switch on, saved and read back sorted, never locked by the programme's transactions, in
 * the till's config and the event log's description; with the switch off nothing else changes.
 */
class LoyaltyLevelsTest {

	private InMemoryLoyalty db;
	private LoyaltyService service;

	@BeforeEach
	void setUp() {
		db = new InMemoryLoyalty(100);
		service = db.loyaltyService(null);
	}

	// ─── 3.10.0: the key of a member's level (promotions for members) ───

	@Test
	@DisplayName("The key of the level held: by name, case ignored; without one or an unknown name, the balance's level")
	void keyHeld() {
		LoyaltyProgram program = new LoyaltyProgram();
		program.setLevelsEnabled(true);
		program.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Gold", 1000, "G"),
				new LoyaltyProgramLevel("Bronze", 0, "B"))));
		assertEquals("G", LoyaltyLevels.keyHeld(program, "gold", 0), "the level held, whatever the balance (validity)");
		assertEquals("B", LoyaltyLevels.keyHeld(program, "Bronze", 1500));
		assertEquals("B", LoyaltyLevels.keyHeld(program, null, null));
		assertEquals("G", LoyaltyLevels.keyHeld(program, "Platinum", 1000));
		program.setLevelsEnabled(false);
		assertNull(LoyaltyLevels.keyHeld(program, "Gold", 1500));
		assertNull(LoyaltyLevels.keyHeld(null, "Gold", 1500));
		program.setLevelsEnabled(true);
		program.setLevels(new ArrayList<>());
		assertNull(LoyaltyLevels.keyHeld(program, "Gold", 1500));
	}

	// ─── A new programme ─────────────────────────────────────────

	@Test
	@DisplayName("New programme without the levels' fields: off, 0 months, no level (a programme as before)")
	void newProgramDefaults() {
		LoyaltyProgram request = request();
		LoyaltyProgramDTO dto = service.activateNewProgram(request);
		assertEquals(Boolean.FALSE, request.getLevelsEnabled());
		assertEquals(0, request.getLevelValidityMonths());
		assertTrue(request.getLevels().isEmpty());
		assertEquals(Boolean.FALSE, dto.getLevelsEnabled());
		assertEquals(0, dto.getLevelValidityMonths());
		assertTrue(dto.getLevels().isEmpty());
	}

	@Test
	@DisplayName("New programme with levels on: the form's levels saved, names trimmed, sorted by starting points")
	void newProgramCarriesItsLevels() {
		LoyaltyProgram request = request();
		request.setLevelsEnabled(true);
		request.setLevelValidityMonths(12);
		request.setLevels(levels(level(" Or ", 5000), level("Bronze", 0), level("Argent", 1000)));
		LoyaltyProgramDTO dto = service.activateNewProgram(request);

		List<LoyaltyProgramLevel> expected = levels(level("Bronze", 0), level("Argent", 1000), level("Or", 5000));
		LoyaltyProgram saved = db.programs.get(dto.getId());
		assertEquals(expected, saved.getLevels());
		assertEquals(Boolean.TRUE, saved.getLevelsEnabled());
		assertEquals(12, saved.getLevelValidityMonths());
		assertEquals(expected, dto.getLevels());
		assertEquals(12, dto.getLevelValidityMonths());
	}

	@Test
	@DisplayName("New programme: refused levels leave the current programme open and active")
	void newProgramRefusedBeforeClosingTheCurrentOne() {
		LoyaltyProgram current = db.program("CUR", 1.0, true, RecordOrigin.LOCAL);
		LoyaltyProgram request = request();
		request.setLevelsEnabled(true);
		request.setLevels(levels(level("Argent", 1000)));
		LoyaltyLevelRefusal refusal = assertThrows(LoyaltyLevelRefusal.class, () -> service.activateNewProgram(request));
		assertEquals(LoyaltyLevelRefusal.NONE_AT_ZERO, refusal.getCode());
		assertEquals(Boolean.TRUE, current.getActive());
		assertNull(current.getEndDate());
		assertEquals(1, db.programs.size());
	}

	// ─── The rules, levels on ────────────────────────────────────

	@Test
	@DisplayName("Levels on: each refusal has its code and its values")
	void refusalsWithTheSwitchOn() {
		String fiftyOne = String.join("", Collections.nCopies(51, "x"));
		List<LoyaltyProgramLevel> eleven = new ArrayList<>();
		for (int i = 0; i < 11; i++) {
			eleven.add(level("N" + i, i * 100));
		}
		refused(LoyaltyLevelRefusal.COUNT, new ArrayList<>(), "count", 0);
		refused(LoyaltyLevelRefusal.COUNT, eleven, "count", 11);
		refused(LoyaltyLevelRefusal.NAME_EMPTY, levels(level("Bronze", 0), level("   ", 100)), "level", 2);
		refused(LoyaltyLevelRefusal.NAME_EMPTY, levels(level("Bronze", 0), level(null, 100)), "level", 2);
		refused(LoyaltyLevelRefusal.NAME_EMPTY, Arrays.asList(level("Bronze", 0), null), "level", 2);
		refused(LoyaltyLevelRefusal.NAME_TOO_LONG, levels(level(fiftyOne, 0)), "max", 50);
		refused(LoyaltyLevelRefusal.NAME_DUPLICATE, levels(level("Bronze", 0), level(" bronze ", 100)), "name", "bronze");
		refused(LoyaltyLevelRefusal.MIN_POINTS_INVALID, levels(level("Bronze", 0), level("Argent", -1)), "value", -1);
		refused(LoyaltyLevelRefusal.MIN_POINTS_INVALID, levels(level("Bronze", 0), level("Argent", null)), "level", 2);
		refused(LoyaltyLevelRefusal.MIN_POINTS_DUPLICATE, levels(level("Bronze", 0), level("Argent", 0)), "minPoints", 0);
		refused(LoyaltyLevelRefusal.NONE_AT_ZERO, levels(level("Argent", 100), level("Or", 500)), null, null);

		LoyaltyProgram request = request();
		request.setLevelsEnabled(true);
		request.setLevelValidityMonths(-1);
		request.setLevels(levels(level("Bronze", 0)));
		LoyaltyLevelRefusal validity = assertThrows(LoyaltyLevelRefusal.class, () -> service.activateNewProgram(request));
		assertEquals(LoyaltyLevelRefusal.VALIDITY_INVALID, validity.getCode());
		assertEquals(-1, validity.getParams().get("value"));
		assertEquals(LoyaltyLevelRefusal.VALIDITY_INVALID, validity.body().get("code"));
	}

	@Test
	@DisplayName("Levels on: the limits that pass (1 level at 0, 10 levels, a name of 50, 0 months)")
	void limitsThatPass() {
		String fifty = String.join("", Collections.nCopies(50, "x"));
		List<LoyaltyProgramLevel> ten = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			ten.add(level(i == 0 ? fifty : "N" + i, i * 100));
		}
		for (List<LoyaltyProgramLevel> ok : Arrays.asList(levels(level("Membre", 0)), ten)) {
			LoyaltyProgram request = request();
			request.setLevelsEnabled(true);
			request.setLevelValidityMonths(0);
			request.setLevels(ok);
			assertEquals(ok.size(), service.activateNewProgram(request).getLevels().size());
		}
	}

	// ─── Levels off: kept as given ──────────────────────────────

	@Test
	@DisplayName("Levels off: the list and the validity are saved as given (sorted), never checked beyond what a level is")
	void switchOffSavesAsGiven() {
		LoyaltyProgram request = request();
		request.setLevelsEnabled(false);
		request.setLevelValidityMonths(-3);
		request.setLevels(levels(level("Or", 100), level(" or ", 100), level("", -5)));
		LoyaltyProgramDTO dto = service.activateNewProgram(request);
		assertEquals(levels(level("", -5), level(" or ", 100), level("Or", 100)), dto.getLevels());
		assertEquals(-3, dto.getLevelValidityMonths());
		assertEquals(Boolean.FALSE, dto.getLevelsEnabled());

		// what a level is, whatever the switch: a name of at most 50, starting points
		LoyaltyProgram noName = request();
		noName.setLevels(levels(level(null, 0)));
		assertEquals(LoyaltyLevelRefusal.NAME_EMPTY,
				assertThrows(LoyaltyLevelRefusal.class, () -> service.activateNewProgram(noName)).getCode());
		LoyaltyProgram noPoints = request();
		noPoints.setLevels(levels(level("Bronze", null)));
		assertEquals(LoyaltyLevelRefusal.MIN_POINTS_INVALID,
				assertThrows(LoyaltyLevelRefusal.class, () -> service.activateNewProgram(noPoints)).getCode());
	}

	// ─── Update ──────────────────────────────────────────────────

	@Test
	@DisplayName("Update: absent = unchanged, a list replaces, [] removes; read back sorted")
	void updateSemantics() {
		LoyaltyProgram existing = db.program("P1", 1.0, true, RecordOrigin.LOCAL);

		LoyaltyProgram on = new LoyaltyProgram();
		on.setLevelsEnabled(true);
		on.setLevelValidityMonths(6);
		on.setLevels(levels(level("Argent", 1000), level("Bronze", 0)));
		LoyaltyProgramDTO dto = service.updateProgram(existing.getId(), on);
		assertEquals(levels(level("Bronze", 0), level("Argent", 1000)), existing.getLevels());
		assertEquals(levels(level("Bronze", 0), level("Argent", 1000)), dto.getLevels());
		assertEquals(Boolean.TRUE, existing.getLevelsEnabled());
		assertEquals(6, existing.getLevelValidityMonths());

		service.updateProgram(existing.getId(), new LoyaltyProgram()); // nothing of the levels sent
		assertEquals(levels(level("Bronze", 0), level("Argent", 1000)), existing.getLevels());
		assertEquals(Boolean.TRUE, existing.getLevelsEnabled());
		assertEquals(6, existing.getLevelValidityMonths());

		LoyaltyProgram off = new LoyaltyProgram();
		off.setLevelsEnabled(false);
		off.setLevels(new ArrayList<>());
		service.updateProgram(existing.getId(), off);
		assertTrue(existing.getLevels().isEmpty());
		assertEquals(Boolean.FALSE, existing.getLevelsEnabled());
		assertEquals(6, existing.getLevelValidityMonths()); // kept: not sent
		assertTrue(service.getAllPrograms().get(0).getLevels().isEmpty());
	}

	@Test
	@DisplayName("Update: the state the programme will have is checked (switching on checks the levels it holds)")
	void switchingOnChecksTheExistingLevels() {
		LoyaltyProgram existing = db.program("P1", 1.0, true, RecordOrigin.LOCAL);
		existing.setLevelsEnabled(false);
		existing.setLevels(levels(level("Argent", 1000))); // saved while off: no level at 0

		LoyaltyProgram on = new LoyaltyProgram();
		on.setLevelsEnabled(true);
		LoyaltyLevelRefusal refusal = assertThrows(LoyaltyLevelRefusal.class,
				() -> service.updateProgram(existing.getId(), on));
		assertEquals(LoyaltyLevelRefusal.NONE_AT_ZERO, refusal.getCode());
		assertEquals(Boolean.FALSE, existing.getLevelsEnabled());

		// on already: a list sent is checked; the validity too
		existing.setLevelsEnabled(true);
		existing.setLevels(levels(level("Bronze", 0)));
		LoyaltyProgram duplicate = new LoyaltyProgram();
		duplicate.setLevels(levels(level("Bronze", 0), level("BRONZE", 10)));
		assertEquals(LoyaltyLevelRefusal.NAME_DUPLICATE,
				assertThrows(LoyaltyLevelRefusal.class, () -> service.updateProgram(existing.getId(), duplicate)).getCode());
		LoyaltyProgram validity = new LoyaltyProgram();
		validity.setLevelValidityMonths(-1);
		assertEquals(LoyaltyLevelRefusal.VALIDITY_INVALID,
				assertThrows(LoyaltyLevelRefusal.class, () -> service.updateProgram(existing.getId(), validity)).getCode());
		assertEquals(levels(level("Bronze", 0)), existing.getLevels());
	}

	@Test
	@DisplayName("Update: the levels are never locked by the programme's transactions (as rules A, B and D)")
	void neverLockedByTransactions() {
		LoyaltyProgram existing = db.program("P1", 1.0, true, RecordOrigin.LOCAL);
		LoyaltyMember member = db.member("LYL-1", "A", "B", "20000000", true, RecordOrigin.LOCAL);
		member.setLoyaltyPoints(0);
		member.setTotalPointsEarned(0);
		assertTrue(service.earnPoints(member.getId(), sale(100), null) > 0);
		assertTrue(db.transactions.stream().anyMatch(t -> t.getLoyaltyProgram() == existing));

		LoyaltyProgram patch = new LoyaltyProgram();
		patch.setLevelsEnabled(true);
		patch.setLevelValidityMonths(3);
		patch.setLevels(levels(level("Bronze", 0), level("Or", 2000)));
		service.updateProgram(existing.getId(), patch);
		assertEquals(levels(level("Bronze", 0), level("Or", 2000)), existing.getLevels());
		assertEquals(3, existing.getLevelValidityMonths());

		LoyaltyProgram again = new LoyaltyProgram();
		again.setLevels(levels(level("Bronze", 0), level("Or", 3000)));
		service.updateProgram(existing.getId(), again);
		assertEquals(levels(level("Bronze", 0), level("Or", 3000)), existing.getLevels());
	}

	// ─── B5: the reclassification asked ──────────────────────────

	@Test
	@DisplayName("B5: a new programme with levels on, the switch going on, a level added, removed, renamed, its points"
			+ " changed, the validity changed ask for a reclassification; a save that changes nothing in the levels, a"
			+ " switch going off, a new programme with levels off do not")
	void reclassificationAsked() {
		LoyaltyProgram on = request();
		on.setLevelsEnabled(true);
		on.setLevelValidityMonths(6);
		on.setLevels(levels(level("Member", 0), level("Ambassador", 201)));
		LoyaltyProgram created = db.programs.get(service.activateNewProgram(on).getId());
		assertTrue(created.getLevelsReclassRequestedAt() != null, "a new programme with its levels on");
		LoyaltyProgram off = request();
		off.setProgramCode("P-OFF");
		assertNull(db.programs.get(service.activateNewProgram(off).getId()).getLevelsReclassRequestedAt(),
				"a new programme with its levels off");

		LoyaltyProgram p = db.program("P1", 1.0, true, RecordOrigin.LOCAL);
		LoyaltyProgram switchOn = new LoyaltyProgram();
		switchOn.setLevelsEnabled(true);
		switchOn.setLevelValidityMonths(6);
		switchOn.setLevels(levels(level("Member", 0), level("Ambassador", 201)));
		asked(p, switchOn, true, "the switch going on");

		asked(p, new LoyaltyProgram(), false, "nothing of the levels sent");
		LoyaltyProgram same = new LoyaltyProgram();
		same.setLevelsEnabled(true);
		same.setLevelValidityMonths(6);
		same.setLevels(levels(level("Ambassador", 201), level("Member", 0)));
		same.setName("Another name");
		asked(p, same, false, "the same levels sent, another field changed");

		LoyaltyProgram validity = new LoyaltyProgram();
		validity.setLevelValidityMonths(12);
		asked(p, validity, true, "the validity");
		LoyaltyProgram added = new LoyaltyProgram();
		added.setLevels(levels(level("Member", 0), level("Ambassador", 201), level("Legend", 401)));
		asked(p, added, true, "a level added");
		LoyaltyProgram renamed = new LoyaltyProgram();
		renamed.setLevels(levels(level("Member", 0), level("Ambassadeur", 201), level("Legend", 401)));
		asked(p, renamed, true, "a level renamed");
		LoyaltyProgram moved = new LoyaltyProgram();
		moved.setLevels(levels(level("Member", 0), level("Ambassadeur", 250), level("Legend", 401)));
		asked(p, moved, true, "its starting points");
		LoyaltyProgram removed = new LoyaltyProgram();
		removed.setLevels(levels(level("Member", 0), level("Legend", 401)));
		asked(p, removed, true, "a level removed");

		LoyaltyProgram switchOff = new LoyaltyProgram();
		switchOff.setLevelsEnabled(false);
		asked(p, switchOff, false, "the switch going off");
		LoyaltyProgram backOn = new LoyaltyProgram();
		backOn.setLevelsEnabled(true);
		asked(p, backOn, true, "on again with the list it kept");
	}

	/** The marker cleared, the update, then set or not. */
	private void asked(LoyaltyProgram p, LoyaltyProgram patch, boolean expected, String what) {
		p.setLevelsReclassRequestedAt(null);
		service.updateProgram(p.getId(), patch);
		assertEquals(expected, p.getLevelsReclassRequestedAt() != null, what);
	}

	// ─── 3.10.0: the levels' fixed keys ──────────────────────────

	@Test
	@DisplayName("3.10.0: each level gets its own key once; renamed, moved or saved again it keeps it; only a new level gets"
			+ " a new one; a key is never the caller's choice")
	void fixedKeys() {
		LoyaltyProgram request = request();
		request.setLevelsEnabled(true);
		request.setLevels(levels(new LoyaltyProgramLevel("Bronze", 0, "mine"), level("Or", 1000)));
		LoyaltyProgramDTO dto = service.activateNewProgram(request);
		LoyaltyProgram p = db.programs.get(dto.getId());
		String bronze = key(p, "Bronze");
		String or = key(p, "Or");
		assertEquals(36, bronze.length());
		assertFalse(bronze.equals(or));
		assertEquals(Arrays.asList(bronze, or), LoyaltyLevels.keys(dto.getLevels()), "the page reads them");

		service.updateProgram(p.getId(), new LoyaltyProgram()); // nothing of the levels sent
		assertEquals(Arrays.asList(bronze, or), LoyaltyLevels.keys(p.getLevels()));

		// "Or" renamed and moved, a new level named "Or"
		save(p, new LoyaltyProgramLevel("Bronze", 0, bronze), new LoyaltyProgramLevel("Gold", 2000, or), level("Or", 500));
		assertEquals(bronze, key(p, "Bronze"));
		assertEquals(or, key(p, "Gold"));
		String second = key(p, "Or");
		assertFalse(Arrays.asList(bronze, or).contains(second));

		// two names exchanged: each key stays with its level
		save(p, new LoyaltyProgramLevel("Bronze", 0, bronze), new LoyaltyProgramLevel("Or", 2000, or),
				new LoyaltyProgramLevel("Gold", 500, second));
		assertEquals(or, key(p, "Or"));
		assertEquals(second, key(p, "Gold"));

		// a page of before sends no key: the same names keep theirs; a key sent twice or unknown is not taken
		save(p, level("BRONZE", 0), level("Or", 2000), level("Gold", 500));
		assertEquals(Arrays.asList(bronze, second, or), LoyaltyLevels.keys(p.getLevels()));
		save(p, new LoyaltyProgramLevel("Bronze", 0, bronze), new LoyaltyProgramLevel("X", 1, bronze),
				new LoyaltyProgramLevel("Y", 2, "unknown"));
		assertEquals(bronze, key(p, "Bronze"));
		assertEquals(3, new java.util.HashSet<>(LoyaltyLevels.keys(p.getLevels())).size());
		assertFalse("unknown".equals(key(p, "Y")));

		// a new programme made from this one: new keys
		LoyaltyProgram next = request();
		next.setProgramCode("P-NEXT");
		next.setLevelsEnabled(true);
		next.setLevels(levels(new LoyaltyProgramLevel("Bronze", 0, bronze)));
		assertFalse(bronze.equals(key(db.programs.get(service.activateNewProgram(next).getId()), "Bronze")));
	}

	@Test
	@DisplayName("3.10.0: a level without a key gets it at the next save: written, no reclassification, no change in the"
			+ " event's text; two levels are equal whatever their keys")
	void keyAloneIsNotAChange() {
		assertEquals(level("Or", 1), new LoyaltyProgramLevel("Or", 1, "k"));
		LoyaltyProgram p = db.program("P1", 1.0, true, RecordOrigin.LOCAL);
		p.setLevelsEnabled(true);
		p.setLevels(levels(level("Bronze", 0), level("Or", 1000))); // saved by an older version
		Map<String, String> described = AdminEvents.describe(p);
		asked(p, new LoyaltyProgram(), false, "the keys given");
		assertFalse(LoyaltyLevels.keys(p.getLevels()).contains(null));
		assertEquals(described, AdminEvents.describe(p));
		LoyaltyProgram same = new LoyaltyProgram();
		same.setLevelsEnabled(true);
		same.setLevels(LoyaltyLevels.sorted(p));
		asked(p, same, false, "the same levels sent back with their keys");
	}

	private void save(LoyaltyProgram p, LoyaltyProgramLevel... levels) {
		LoyaltyProgram patch = new LoyaltyProgram();
		patch.setLevels(levels(levels));
		service.updateProgram(p.getId(), patch);
	}

	private static String key(LoyaltyProgram p, String name) {
		return p.getLevels().stream().filter(l -> name.equals(l.getName())).findFirst().get().getLevelKey();
	}

	// ─── Read back: config, events ───────────────────────────────

	@Test
	@DisplayName("Config: the active programme's switch, validity and levels sorted; a programme of before: off, 0, []")
	void configCarriesTheLevels() {
		LoyaltyProgram p = db.program("P1", 1.0, true, RecordOrigin.LOCAL);
		LoyaltyConfigDTO.LoyaltyProgramDTO before = service.getLoyaltyConfig().getActiveProgram();
		assertEquals(Boolean.FALSE, before.getLevelsEnabled());
		assertEquals(0, before.getLevelValidityMonths());
		assertTrue(before.getLevels().isEmpty());

		p.setLevelsEnabled(true);
		p.setLevelValidityMonths(12);
		p.setLevels(levels(level("Or", 5000), level("Bronze", 0)));
		LoyaltyConfigDTO.LoyaltyProgramDTO after = service.getLoyaltyConfig().getActiveProgram();
		assertEquals(Boolean.TRUE, after.getLevelsEnabled());
		assertEquals(12, after.getLevelValidityMonths());
		assertEquals(levels(level("Bronze", 0), level("Or", 5000)), after.getLevels());
	}

	@Test
	@DisplayName("Event log: the switch, the validity and the levels when set; a change reads before → after")
	void eventDescription() {
		LoyaltyProgram p = db.program("P1", 1.0, true, RecordOrigin.LOCAL);
		Map<String, String> none = AdminEvents.describe(p);
		assertNull(none.get("Niveaux de fidélité"));
		assertNull(none.get("Validité des niveaux (mois)"));
		assertNull(none.get("Niveaux"));

		p.setLevelsEnabled(true);
		p.setLevelValidityMonths(12);
		p.setLevels(levels(level("Or", 5000), level("Bronze", 0)));
		Map<String, String> on = AdminEvents.describe(p);
		assertEquals("Oui", on.get("Niveaux de fidélité"));
		assertEquals("12", on.get("Validité des niveaux (mois)"));
		assertEquals("Bronze dès 0 pts | Or dès 5000 pts", on.get("Niveaux"));
		assertEquals(Arrays.asList("Niveaux de fidélité : — → Oui", "Validité des niveaux (mois) : — → 12",
				"Niveaux : — → Bronze dès 0 pts | Or dès 5000 pts"), AdminEvents.changes(none, on));

		p.setLevelsEnabled(false);
		assertEquals(Collections.singletonList("Niveaux de fidélité : Oui → —"),
				AdminEvents.changes(on, AdminEvents.describe(p)));
	}

	// ─── Nothing else changes ────────────────────────────────────

	@Test
	@DisplayName("Levels on or off, the points earned and the balance are the same (a level is a setting only)")
	void earningUnchanged() {
		LoyaltyProgram p = db.program("P1", 1.5, true, RecordOrigin.LOCAL);
		int[] earned = new int[2];
		for (int i = 0; i < 2; i++) {
			if (i == 1) {
				p.setLevelsEnabled(true);
				p.setLevelValidityMonths(1);
				p.setLevels(levels(level("Bronze", 0), level("Or", 10)));
			}
			LoyaltyMember m = db.member("LYL-E" + i, "A", "B", "2100000" + i, true, RecordOrigin.LOCAL);
			m.setLoyaltyPoints(0);
			m.setTotalPointsEarned(0);
			earned[i] = service.earnPoints(m.getId(), sale(200), null);
			assertEquals(earned[i], m.getLoyaltyPoints());
		}
		assertEquals(earned[0], earned[1]);
		LoyaltyTransaction last = db.transactions.get(db.transactions.size() - 1);
		assertEquals(LoyaltyTransactionType.EARNED, last.getType());
		assertFalse(last.getDescription().contains("niveau"));
	}

	// ─── Fixtures ────────────────────────────────────────────────

	private void refused(String code, List<LoyaltyProgramLevel> given, String param, Object value) {
		LoyaltyProgram request = request();
		request.setLevelsEnabled(true);
		request.setLevels(given == null ? null : new ArrayList<>(given));
		LoyaltyLevelRefusal refusal = assertThrows(LoyaltyLevelRefusal.class, () -> service.activateNewProgram(request),
				code + " " + given);
		assertEquals(code, refusal.getCode(), String.valueOf(given));
		if (param != null) {
			assertEquals(value, refusal.getParams().get(param), code);
		}
		assertTrue(db.programs.isEmpty(), "nothing saved");
	}

	private static LoyaltyProgramLevel level(String name, Integer minPoints) {
		return new LoyaltyProgramLevel(name, minPoints);
	}

	private static List<LoyaltyProgramLevel> levels(LoyaltyProgramLevel... levels) {
		return new ArrayList<>(Arrays.asList(levels));
	}

	private LoyaltyProgram request() {
		LoyaltyProgram p = new LoyaltyProgram();
		p.setProgramCode("NEW-" + db.nextId());
		p.setName("New programme");
		p.setStartDate(LocalDate.now());
		p.setPointsPerDinar(1.0);
		p.setPointValueMillimes(10);
		p.setMinimumRedemptionPoints(100);
		p.setMaximumRedemptionPercentage(30.0);
		return p;
	}

	private static SalesHeader sale(double total) {
		SalesHeader s = new SalesHeader();
		s.setSalesNumber("T-1");
		s.setTotalAmount(total);
		return s;
	}
}
