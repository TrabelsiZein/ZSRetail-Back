package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.LoyaltyProgramDTO;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.exception.LoyaltyRedeemRefusal;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyTransaction;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.6.0, loyalty rule D (docs/modules/loyalty.md, "Minimum balance for the first conversion"): a member who has never
 * converted points cannot convert until the balance reaches the programme's minimum balance for the first conversion;
 * after the first conversion only the minimum of before applies. A real LoyaltyService over in-memory tables, loyalty
 * LOCAL (no network hooks). The programme: 10 millimes a point, minimum 100 points, 30% of the ticket at most.
 */
class LoyaltyFirstConversionTest {

	private InMemoryLoyalty db;
	private LoyaltyService service;
	private LoyaltyProgram program;

	@BeforeEach
	void setUp() {
		db = new InMemoryLoyalty(1);
		service = db.loyaltyService(null);
		program = db.program("FID", 1.0, true, null);
	}

	@Test
	@DisplayName("Off by default: a programme without the value (null) or with 0 converts as before, below any balance")
	void offByDefault() {
		assertNull(program.getFirstConversionMinBalance(), "a programme of before");
		LoyaltyMember member = member(150);
		assertEquals(1.0, service.redeemPoints(member.getId(), 100, sale(99.0, "S1"), null));
		assertEquals(50, member.getLoyaltyPoints());

		program.setFirstConversionMinBalance(0);
		LoyaltyMember other = member(150);
		assertEquals(1.0, service.redeemPoints(other.getId(), 100, sale(99.0, "S2"), null));
	}

	@Test
	@DisplayName("Refused below N with its code, N and the balance; nothing written")
	void refusedBelowMinimumBalance() {
		program.setFirstConversionMinBalance(1000);
		LoyaltyMember member = member(999);
		LoyaltyRedeemRefusal refused = assertThrows(LoyaltyRedeemRefusal.class,
				() -> service.redeemPoints(member.getId(), 100, sale(99.0, "S1"), null));
		assertEquals(LoyaltyRedeemRefusal.FIRST_CONVERSION_BALANCE, refused.getCode());
		assertEquals(1000, refused.getParams().get("minBalance"));
		assertEquals(999, refused.getParams().get("balance"));
		Map<String, Object> body = refused.body();
		assertEquals("LOYALTY_FIRST_CONVERSION_BALANCE", body.get("code"));
		assertNotNull(body.get("error"));
		assertTrue(refused instanceof IllegalArgumentException, "an endpoint that does not know it still answers 400");
		assertEquals(999, member.getLoyaltyPoints());
		assertNull(member.getFirstConversionAt());
		assertTrue(db.transactions.isEmpty(), "nothing written");
	}

	@Test
	@DisplayName("At N: accepted with the normal minimum (100 points out of 1000); the date is set; below the normal"
			+ " minimum still refused with today's message")
	void acceptedAtMinimumBalance() {
		program.setFirstConversionMinBalance(1000);
		LoyaltyMember member = member(1000);
		IllegalArgumentException belowMinimum = assertThrows(IllegalArgumentException.class,
				() -> service.redeemPoints(member.getId(), 50, sale(99.0, "S1"), null));
		assertEquals("Minimum redemption is 100 points", belowMinimum.getMessage());
		assertNull(member.getFirstConversionAt());

		LocalDateTime before = LocalDateTime.now();
		assertEquals(1.0, service.redeemPoints(member.getId(), 100, sale(99.0, "S2"), null));
		assertEquals(900, member.getLoyaltyPoints());
		assertNotNull(member.getFirstConversionAt());
		assertTrue(!member.getFirstConversionAt().isBefore(before));
		assertEquals(member.getFirstConversionAt().toString(), service.toMemberDTO(member).getFirstConversionAt());
	}

	@Test
	@DisplayName("Second conversion: not checked, the balance below N; the first date kept")
	void secondConversionNotChecked() {
		program.setFirstConversionMinBalance(1000);
		LoyaltyMember member = member(1000);
		service.redeemPoints(member.getId(), 100, sale(99.0, "S1"), null);
		LocalDateTime first = member.getFirstConversionAt();
		assertEquals(1.0, service.redeemPoints(member.getId(), 100, sale(99.0, "S2"), null), "900 < 1000: accepted");
		assertEquals(800, member.getLoyaltyPoints());
		assertEquals(first, member.getFirstConversionAt());
	}

	@Test
	@DisplayName("A full return of the first converted ticket gives the points back but does not make the member new again")
	void fullReturnDoesNotReset() {
		program.setFirstConversionMinBalance(1000);
		LoyaltyMember member = member(1000);
		SalesHeader sale = sale(97.0, "S1");
		service.redeemPoints(member.getId(), 300, sale, null);
		LocalDateTime first = member.getFirstConversionAt();
		ReturnHeader ret = new ReturnHeader();
		ret.setReturnNumber("R1");
		service.applyReturn(member.getId(), sale, ret, 100.0, 100.0, 0.0);
		assertEquals(1000, member.getLoyaltyPoints(), "the 300 points given back");
		assertEquals(first, member.getFirstConversionAt(), "never cleared");

		program.setFirstConversionMinBalance(5000); // raised later: the member has converted, not concerned
		assertEquals(1.0, service.redeemPoints(member.getId(), 100, sale(99.0, "S2"), null));
	}

	@Test
	@DisplayName("A member who converted before 3.6.0, without the date (backfill script not run): a REDEEMED row counts")
	void conversionOfBeforeWithoutDate() {
		program.setFirstConversionMinBalance(1000);
		LoyaltyMember member = member(200);
		LoyaltyTransaction old = new LoyaltyTransaction();
		old.setLoyaltyMember(member);
		old.setType(LoyaltyTransactionType.REDEEMED);
		old.setPoints(100);
		db.transactionRepository().save(old);
		assertNull(member.getFirstConversionAt());
		assertEquals(1.0, service.redeemPoints(member.getId(), 100, sale(99.0, "S1"), null));
		assertNotNull(member.getFirstConversionAt(), "set now");
	}

	@Test
	@DisplayName("The programme: set at creation, changed after transactions (not locked), absent = unchanged, 0 = off,"
			+ " negative refused; in the programme list, GET /loyalty/config and the event's description")
	void programmeField() {
		program.setActive(false);
		LoyaltyProgram request = new LoyaltyProgram();
		request.setProgramCode("FID2");
		request.setName("Fidelity 2");
		request.setFirstConversionMinBalance(1000);
		LoyaltyProgramDTO created = service.activateNewProgram(request);
		assertEquals(1000, created.getFirstConversionMinBalance());
		assertEquals(1000, service.getLoyaltyConfig().getActiveProgram().getFirstConversionMinBalance());
		assertEquals("1000", AdminEvents.describe(db.programs.get(created.getId())).get("Solde minimum pour la 1re conversion"));

		LoyaltyMember member = member(1500);
		service.redeemPoints(member.getId(), 100, sale(99.0, "S1"), null); // the programme now has a transaction
		LoyaltyProgram patch = new LoyaltyProgram();
		patch.setFirstConversionMinBalance(2000);
		LoyaltyProgramDTO changed = service.updateProgram(created.getId(), patch);
		assertEquals(false, changed.isCanEditAll(), "the rates are locked");
		assertEquals(2000, changed.getFirstConversionMinBalance(), "this one is not");

		assertEquals(2000, service.updateProgram(created.getId(), new LoyaltyProgram()).getFirstConversionMinBalance(),
				"absent: unchanged");
		patch.setFirstConversionMinBalance(0);
		assertEquals(0, service.updateProgram(created.getId(), patch).getFirstConversionMinBalance());
		assertNull(AdminEvents.describe(db.programs.get(created.getId())).get("Solde minimum pour la 1re conversion"),
				"off is not written");

		patch.setFirstConversionMinBalance(-1);
		assertThrows(IllegalArgumentException.class, () -> service.updateProgram(created.getId(), patch));
		LoyaltyProgram negative = new LoyaltyProgram();
		negative.setProgramCode("FID3");
		negative.setName("Fidelity 3");
		negative.setFirstConversionMinBalance(-5);
		assertThrows(IllegalArgumentException.class, () -> service.activateNewProgram(negative));
		assertEquals(Boolean.TRUE, db.programs.get(created.getId()).getActive(), "refused before closing the current one");
	}

	// ─── Fixtures ────────────────────────────────────────────────

	private LoyaltyMember member(int points) {
		LoyaltyMember member = db.member("LYL-" + db.nextId(), "SAMI", "BEN", null, true, null);
		member.setLoyaltyPoints(points);
		member.setTotalPointsEarned(points);
		return member;
	}

	private SalesHeader sale(double total, String number) {
		SalesHeader sale = new SalesHeader();
		sale.setId(db.nextId());
		sale.setSalesNumber(number);
		sale.setTotalAmount(total);
		return sale;
	}
}
