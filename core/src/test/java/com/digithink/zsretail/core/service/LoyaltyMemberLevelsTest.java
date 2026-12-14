package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.CreateLoyaltyMemberRequestDTO;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.8.0, loyalty member levels, step B2 (docs/modules/loyalty.md, "Levels (3.8.0)"): the member's level after each
 * balance change of LoyaltyService (earn, redeem, return, adjustment) and at the enrolment, and the last purchase.
 * Levels Member 0 / Ambassador 201 / Legend 401; 1 point per dinar, a point worth 10 millimes.
 */
class LoyaltyMemberLevelsTest {

	private static final String MEMBER = "Member";
	private static final String AMBASSADOR = "Ambassador";
	private static final String LEGEND = "Legend";

	private InMemoryLoyalty db;
	private LoyaltyService service;
	private LoyaltyProgram program;
	private int sales;

	@BeforeEach
	void setUp() {
		db = new InMemoryLoyalty(100);
		service = db.loyaltyService(null); // loyalty local to the installation (a store's own, or a head office)
		program = db.program("FID", 1.0, true, RecordOrigin.LOCAL);
		program.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel(MEMBER, 0),
				new LoyaltyProgramLevel(AMBASSADOR, 201), new LoyaltyProgramLevel(LEGEND, 401))));
	}

	// ─── Switch off ──────────────────────────────────────────────

	@Test
	@DisplayName("Switch off: no level, no date, nothing written beyond today's (one member save per movement)")
	void switchOff() {
		levels(false, 0);
		LoyaltyMember m = member(null, 0);
		assertEquals(250, earn(m, 250).points);
		assertNull(m.getLevelName());
		assertNull(m.getLastPurchaseAt());
		assertEquals(1, db.memberSaves);
		redeem(m, 200);
		service.adjustPoints(m.getId(), 500, "gift", "admin");
		assertNull(m.getLevelName());
		assertNull(m.getLastPurchaseAt());
		assertEquals(3, db.memberSaves);

		LoyaltyMember kept = member(AMBASSADOR, 300); // a level from when the switch was on: kept, never recomputed
		earn(kept, 500);
		assertEquals(AMBASSADOR, kept.getLevelName());
		assertNull(service.createMember(request("22000001")).getLevelName());
	}

	@Test
	@DisplayName("Switch on: still one member save per movement; a sale earning 0 points writes nothing, as today")
	void noExtraWrite() {
		levels(true, 0);
		LoyaltyMember m = member(null, 0);
		earn(m, 250);
		assertEquals(1, db.memberSaves);
		assertEquals(0, earn(m, 0.5).points);
		assertEquals(1, db.memberSaves);
		assertEquals(1, db.transactions.size());
	}

	// ─── Validity 0: the level of the balance ────────────────────

	@Test
	@DisplayName("Validity 0: up after an earn, down after a spend and after a return, both ways after adjustments")
	void validityZero() {
		levels(true, 0);
		LoyaltyMember m = member(MEMBER, 0);
		earn(m, 250);
		assertEquals(AMBASSADOR, m.getLevelName());
		redeem(m, 200); // 50
		assertEquals(MEMBER, m.getLevelName());
		SalesHeader big = earn(m, 450).sale; // 500
		assertEquals(LEGEND, m.getLevelName());
		returnAll(m, big, 450); // 50
		assertEquals(MEMBER, m.getLevelName());
		service.adjustPoints(m.getId(), 400, "gift", "admin"); // 450
		assertEquals(LEGEND, m.getLevelName());
		service.adjustPoints(m.getId(), -300, "correction", "admin"); // 150
		assertEquals(MEMBER, m.getLevelName());
		assertEquals(150, m.getLoyaltyPoints());
	}

	@Test
	@DisplayName("A return of a ticket of a programme closed since: the levels of the active programme")
	void returnAfterTheProgrammeChanged() {
		levels(true, 0);
		LoyaltyMember m = member(MEMBER, 0);
		SalesHeader sale = earn(m, 450).sale;
		assertEquals(LEGEND, m.getLevelName());

		program.setActive(false); // closed by a new programme: other names, validity 0
		LoyaltyProgram next = db.program("FID-2", 1.0, true, RecordOrigin.LOCAL);
		next.setLevelsEnabled(true);
		next.setLevelValidityMonths(0);
		next.setLevels(new ArrayList<>(Arrays.asList(new LoyaltyProgramLevel("Bronze", 0),
				new LoyaltyProgramLevel("Or", 300))));
		returnAll(m, sale, 450);
		assertEquals(0, m.getLoyaltyPoints());
		assertEquals("Bronze", m.getLevelName());
	}

	// ─── Validity 6: up only ─────────────────────────────────────

	@Test
	@DisplayName("Validity 6, the customer's example: 250 Ambassador; spend 200 (50) Ambassador; 300 Ambassador; 700 Legend")
	void customerExample() {
		levels(true, 6);
		LoyaltyMember m = member(MEMBER, 0);
		earn(m, 250);
		assertEquals(AMBASSADOR, m.getLevelName());
		redeem(m, 200);
		assertEquals(50, m.getLoyaltyPoints());
		assertEquals(AMBASSADOR, m.getLevelName());
		earn(m, 250);
		assertEquals(300, m.getLoyaltyPoints());
		assertEquals(AMBASSADOR, m.getLevelName());
		earn(m, 400);
		assertEquals(700, m.getLoyaltyPoints());
		assertEquals(LEGEND, m.getLevelName());
	}

	@Test
	@DisplayName("Validity 6: a return that removes points and a negative adjustment never lower")
	void validitySixNeverLowers() {
		levels(true, 6);
		LoyaltyMember m = member(MEMBER, 0);
		SalesHeader sale = earn(m, 450).sale;
		assertEquals(LEGEND, m.getLevelName());
		returnAll(m, sale, 450);
		assertEquals(0, m.getLoyaltyPoints());
		assertEquals(LEGEND, m.getLevelName());
		service.adjustPoints(m.getId(), 100, "gift", "admin");
		service.adjustPoints(m.getId(), -100, "correction", "admin");
		assertEquals(LEGEND, m.getLevelName());
	}

	@Test
	@DisplayName("Validity 6: a positive adjustment and points given back after a return can raise")
	void validitySixRaises() {
		levels(true, 6);
		LoyaltyMember adjusted = member(MEMBER, 0);
		service.adjustPoints(adjusted.getId(), 250, "gift", "admin");
		assertEquals(AMBASSADOR, adjusted.getLevelName());

		// a member whose level is below its balance (Member with 380 points, the list changed since): the points given
		// back after a return take it up
		LoyaltyMember givenBack = member(MEMBER, 380);
		SalesHeader sale = redeem(givenBack, 200); // 180
		assertEquals(MEMBER, givenBack.getLevelName());
		returnAll(givenBack, sale, 100);
		assertEquals(380, givenBack.getLoyaltyPoints());
		assertEquals(AMBASSADOR, givenBack.getLevelName());
	}

	// ─── No level yet, a level removed from the list ─────────────

	@Test
	@DisplayName("No level yet, or a level no longer in the list: the level for the new balance, in both modes (down too)")
	void noLevelOrUnknownLevel() {
		for (int validity : new int[] { 0, 6 }) {
			levels(true, validity);
			LoyaltyMember none = member(null, 500);
			redeem(none, 200); // 300
			assertEquals(AMBASSADOR, none.getLevelName(), "validity " + validity);

			LoyaltyMember removed = member("Gold", 500); // "Gold" was taken out of the list
			redeem(removed, 200); // 300
			assertEquals(AMBASSADOR, removed.getLevelName(), "validity " + validity);

			// B3: a name is the list's ignoring case; validity 6 keeps it (spelt as the list spells it), 0 recomputes
			LoyaltyMember otherCase = member("legend", 500);
			redeem(otherCase, 200);
			assertEquals(validity == 0 ? AMBASSADOR : LEGEND, otherCase.getLevelName(), "validity " + validity);
		}
	}

	@Test
	@DisplayName("B3: a level name is matched ignoring case; an increase raises from it, a merge counts as an increase")
	void namesIgnoringCase() {
		List<LoyaltyProgramLevel> list = program.getLevels();
		assertEquals(LEGEND, LoyaltyLevels.afterBalanceChange(list, 6, false, "LEGEND", 500, 100));
		assertEquals(LEGEND, LoyaltyLevels.afterBalanceChange(list, 6, false, "member", 100, 450));
		assertEquals(MEMBER, LoyaltyLevels.afterBalanceChange(list, 6, false, "member", 100, 150));
		assertEquals("ambassador", LoyaltyLevels.afterBalanceChange(list, 6, true, "ambassador", 100, 450)); // untouched
		assertEquals(AMBASSADOR, LoyaltyLevels.asIncrease(list, 6, "member", 300));
		assertEquals(LEGEND, LoyaltyLevels.asIncrease(list, 6, LEGEND, 0)); // never lowered
		assertEquals(MEMBER, LoyaltyLevels.asIncrease(list, 0, LEGEND, 0)); // validity 0: the balance's level
		assertEquals(AMBASSADOR, LoyaltyLevels.asIncrease(list, 6, null, 300));
		assertEquals(AMBASSADOR, LoyaltyLevels.asIncrease(list, 6, "Gold", 300));
	}

	// ─── Enrolment ───────────────────────────────────────────────

	@Test
	@DisplayName("New member, switch on: the level that starts at 0; no purchase date")
	void newMember() {
		levels(true, 6);
		LoyaltyMember created = db.members.get(service.createMember(request("22000002")).getId());
		assertEquals(MEMBER, created.getLevelName());
		assertNull(created.getLastPurchaseAt());
		assertEquals(MEMBER, service.toMemberDTO(created).getLevelName());
	}

	// ─── Last purchase ───────────────────────────────────────────

	@Test
	@DisplayName("Last purchase: set by an earn and a redeem; a return and an adjustment leave it")
	void lastPurchase() {
		levels(true, 0);
		LoyaltyMember m = member(MEMBER, 300);
		service.adjustPoints(m.getId(), 10, "gift", "admin");
		assertNull(m.getLastPurchaseAt());
		SalesHeader sale = redeem(m, 200);
		assertNotNull(m.getLastPurchaseAt());
		m.setLastPurchaseAt(null);
		returnAll(m, sale, 100);
		assertNull(m.getLastPurchaseAt());
		earn(m, 50);
		assertNotNull(m.getLastPurchaseAt());
		assertNotNull(service.toMemberDTO(m).getLastPurchaseAt());
	}

	// ─── A store whose loyalty the head office owns ──────────────

	@Test
	@DisplayName("Store owned by the head office, validity 0: the level of the balance the store shows, up and down")
	void heldByHeadOfficeValidityZero() {
		service = db.loyaltyService(storeHooks());
		levels(true, 0);
		LoyaltyMember m = member(MEMBER, 0);
		earn(m, 250);
		assertEquals(AMBASSADOR, m.getLevelName());
		redeem(m, 200);
		assertEquals(MEMBER, m.getLevelName());
		assertNotNull(m.getLastPurchaseAt());
	}

	@Test
	@DisplayName("Store owned by the head office, validity 6: the store never touches the level (the head office's comes down)")
	void heldByHeadOfficeValiditySix() {
		service = db.loyaltyService(storeHooks());
		levels(true, 6);
		LoyaltyMember m = member(MEMBER, 0);
		earn(m, 450);
		assertEquals(MEMBER, m.getLevelName());
		LoyaltyMember none = member(null, 500);
		redeem(none, 200);
		assertNull(none.getLevelName());
		LoyaltyMember legend = member(LEGEND, 500);
		service.adjustPoints(legend.getId(), -400, "correction", "admin");
		assertEquals(LEGEND, legend.getLevelName());
		assertNotNull(m.getLastPurchaseAt());
		// enrolled here: the level at 0, as everywhere
		assertEquals(MEMBER, service.createMember(request("22000003")).getLevelName());
	}

	// ─── The helper alone ────────────────────────────────────────

	@Test
	@DisplayName("Helper: the level for a balance (highest start at or below it), and the rules after a change")
	void helperAlone() {
		List<LoyaltyProgramLevel> list = Arrays.asList(new LoyaltyProgramLevel(LEGEND, 401),
				new LoyaltyProgramLevel(MEMBER, 0), new LoyaltyProgramLevel(AMBASSADOR, 201)); // any order
		assertEquals(MEMBER, LoyaltyLevels.levelFor(list, 0));
		assertEquals(MEMBER, LoyaltyLevels.levelFor(list, 200));
		assertEquals(AMBASSADOR, LoyaltyLevels.levelFor(list, 201));
		assertEquals(LEGEND, LoyaltyLevels.levelFor(list, 100000));
		assertNull(LoyaltyLevels.levelFor(new ArrayList<>(), 500));

		assertEquals(MEMBER, LoyaltyLevels.afterBalanceChange(list, 0, false, LEGEND, 500, 100));
		assertEquals(LEGEND, LoyaltyLevels.afterBalanceChange(list, 6, false, LEGEND, 500, 100));
		assertEquals(LEGEND, LoyaltyLevels.afterBalanceChange(list, 6, false, LEGEND, 500, 300)); // never down
		assertEquals(AMBASSADOR, LoyaltyLevels.afterBalanceChange(list, 6, false, MEMBER, 100, 300));
		assertEquals(LEGEND, LoyaltyLevels.afterBalanceChange(list, 6, false, LEGEND, 100, 300)); // up, not higher
		assertEquals(MEMBER, LoyaltyLevels.afterBalanceChange(list, 6, false, MEMBER, 300, 300)); // unchanged balance
		assertEquals(AMBASSADOR, LoyaltyLevels.afterBalanceChange(list, 6, false, null, 500, 300));
		assertEquals(AMBASSADOR, LoyaltyLevels.afterBalanceChange(list, 0, true, LEGEND, 500, 300));
		assertNull(LoyaltyLevels.afterBalanceChange(list, 6, true, null, 0, 500));
	}

	// ─── Fixtures ────────────────────────────────────────────────

	private void levels(boolean on, int validityMonths) {
		program.setLevelsEnabled(on);
		program.setLevelValidityMonths(validityMonths);
	}

	private LoyaltyMember member(String level, int points) {
		LoyaltyMember m = db.member("LYL-" + db.nextId(), "A", "B", "2" + (2000000 + db.nextId()), true, RecordOrigin.LOCAL);
		m.setLoyaltyPoints(points);
		m.setTotalPointsEarned(points);
		m.setTotalPointsRedeemed(0);
		m.setLevelName(level);
		return m;
	}

	private static final class Earned {
		final SalesHeader sale;
		final int points;

		Earned(SalesHeader sale, int points) {
			this.sale = sale;
			this.points = points;
		}
	}

	private Earned earn(LoyaltyMember m, double total) {
		SalesHeader sale = sale(total);
		return new Earned(sale, service.earnPoints(m.getId(), sale, null));
	}

	private SalesHeader redeem(LoyaltyMember m, int points) {
		SalesHeader sale = sale(100);
		service.redeemPoints(m.getId(), points, sale, null);
		return sale;
	}

	/** The whole ticket returned: its converted points given back, its earned points removed. */
	private void returnAll(LoyaltyMember m, SalesHeader sale, double goods) {
		ReturnHeader ret = new ReturnHeader();
		ret.setReturnNumber("R-" + (++sales));
		service.applyReturn(m.getId(), sale, ret, goods, goods, 0.0);
	}

	private SalesHeader sale(double total) {
		SalesHeader s = new SalesHeader();
		s.setSalesNumber("T-" + (++sales));
		s.setTotalAmount(total);
		return s;
	}

	private static CreateLoyaltyMemberRequestDTO request(String phone) {
		CreateLoyaltyMemberRequestDTO r = new CreateLoyaltyMemberRequestDTO();
		r.setFirstName("New");
		r.setLastName("Member");
		r.setPhone(phone);
		return r;
	}

	/** The hooks of a store whose loyalty the head office owns, as far as the levels are concerned. */
	private LoyaltyNetworkHooks storeHooks() {
		List<String> cards = new ArrayList<>();
		return new LoyaltyNetworkHooks() {
			@Override
			public String nextCardNumber() {
				cards.add("LYL-RS01-" + (cards.size() + 1));
				return cards.get(cards.size() - 1);
			}

			@Override
			public boolean holdsPhone(LoyaltyMember member) {
				return true;
			}

			@Override
			public void beforeMemberCreated(LoyaltyMember member) {
				member.setOrigin(RecordOrigin.HEAD_OFFICE);
			}

			@Override
			public void afterMemberSaved(LoyaltyMember member, boolean created) {
			}

			@Override
			public void afterProgramSaved(LoyaltyProgram program) {
			}

			@Override
			public void beforeProgramDeleted(LoyaltyProgram program) {
			}

			@Override
			public boolean levelsHeldByHeadOffice() {
				return true;
			}
		};
	}
}
