package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.LoyaltyConfigDTO;
import com.digithink.zsretail.core.dto.LoyaltyProgramDTO;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.exception.LoyaltyRedeemRefusal;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.core.support.InMemoryLoyalty;
import com.digithink.zsretail.core.support.InMemoryStock;

/**
 * 3.10.0, ZEN (docs/modules/loyalty.md, "Suspension of the use of points"): between two days of the programme, both
 * included, points cannot be used; they are still earned, and given back by a return. Empty: nothing changes. A real
 * LoyaltyService over in-memory tables, loyalty LOCAL. The programme: 1 point a dinar, 10 millimes a point, minimum 100.
 */
class LoyaltySuspensionTest {

	private static final LocalDate TODAY = LocalDate.now();
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
	private static final String FROM = "Utilisation des points suspendue du";
	private static final String TO = "Utilisation des points suspendue jusqu'au";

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
	@DisplayName("The day before, the first day, the last day, the day after; one day alone; empty or half filled: none")
	void days() {
		LocalDate from = LocalDate.of(2027, 1, 10);
		LocalDate to = LocalDate.of(2027, 2, 20);
		suspend(from, to);
		assertFalse(LoyaltyService.redemptionSuspended(program, from.minusDays(1)));
		assertTrue(LoyaltyService.redemptionSuspended(program, from));
		assertTrue(LoyaltyService.redemptionSuspended(program, to));
		assertFalse(LoyaltyService.redemptionSuspended(program, to.plusDays(1)));
		suspend(from, from);
		assertTrue(LoyaltyService.redemptionSuspended(program, from));
		assertFalse(LoyaltyService.redemptionSuspended(program, from.plusDays(1)));
		suspend(null, null);
		assertFalse(LoyaltyService.redemptionSuspended(program, from));
		suspend(from, null);
		assertFalse(LoyaltyService.redemptionSuspended(program, from));
		suspend(null, to);
		assertFalse(LoyaltyService.redemptionSuspended(program, to));
	}

	@Test
	@DisplayName("Today is the first day, then the last: refused with its code and the days, nothing written; suspended"
			+ " from tomorrow or until yesterday: accepted")
	void refusedToday() {
		LoyaltyMember member = member(500);
		for (LocalDate[] days : new LocalDate[][] { { TODAY, TODAY.plusDays(5) }, { TODAY.minusDays(5), TODAY } }) {
			suspend(days[0], days[1]);
			LoyaltyRedeemRefusal refused = assertThrows(LoyaltyRedeemRefusal.class,
					() -> service.redeemPoints(member.getId(), 100, sale(99.0, "S1"), null));
			assertEquals("LOYALTY_REDEMPTION_SUSPENDED", refused.body().get("code"));
			assertEquals(days[0].toString(), refused.getParams().get("from"));
			assertEquals(days[1].toString(), refused.getParams().get("to"));
		}
		assertEquals(500, member.getLoyaltyPoints());
		assertNull(member.getFirstConversionAt());
		assertTrue(db.transactions.isEmpty(), "nothing written");

		suspend(TODAY.plusDays(1), TODAY.plusDays(9));
		assertEquals(1.0, service.redeemPoints(member.getId(), 100, sale(99.0, "S2"), null));
		suspend(TODAY.minusDays(9), TODAY.minusDays(1));
		assertEquals(1.0, service.redeemPoints(member.getId(), 100, sale(99.0, "S3"), null));
	}

	@Test
	@DisplayName("During the suspension: a ticket without points passes and earns; a return of a ticket that used points"
			+ " before gives them back and takes the earned ones, as without a suspension; a manual adjustment passes")
	void earningAndReturnsUntouched() {
		LoyaltyMember member = member(500);
		SalesHeader before = sale(97.0, "S1");
		service.redeemPoints(member.getId(), 300, before, null);
		assertEquals(97, service.earnPoints(member.getId(), before, null));
		suspend(TODAY, TODAY);

		SalesHeader during = sale(50.0, "S2");
		assertEquals(0.0, service.redeemPoints(member.getId(), 0, during, null), "no point asked: not refused");
		assertEquals(50, service.earnPoints(member.getId(), during, null));
		assertEquals(347, member.getLoyaltyPoints());

		ReturnHeader ret = new ReturnHeader();
		ret.setReturnNumber("R1");
		service.applyReturn(member.getId(), before, ret, 100.0, 100.0, 0.0);
		assertEquals(550, member.getLoyaltyPoints(), "300 given back, 97 taken");
		assertEquals(540, service.adjustPoints(member.getId(), -10, "correction", "admin").getLoyaltyPoints());
	}

	@Test
	@DisplayName("The programme: set at creation, changed and cleared after transactions (not locked); in the programme"
			+ " list and GET /loyalty/config, with whether today is suspended")
	void programmeField() {
		LoyaltyConfigDTO.LoyaltyProgramDTO plain = service.getLoyaltyConfig().getActiveProgram();
		assertNull(plain.getRedemptionSuspendedFrom());
		assertFalse(plain.isRedemptionSuspended());

		LoyaltyProgramDTO created = service
				.activateNewProgram(request("FID2", TODAY.plusDays(1), TODAY.plusDays(9)));
		assertEquals(TODAY.plusDays(1).toString(), created.getRedemptionSuspendedFrom());
		assertEquals(TODAY.plusDays(9).toString(), created.getRedemptionSuspendedTo());
		assertFalse(service.getLoyaltyConfig().getActiveProgram().isRedemptionSuspended());

		service.redeemPoints(member(500).getId(), 100, sale(99.0, "S1"), null); // the programme now has a transaction
		service.updateProgram(created.getId(), request(null, TODAY, TODAY.plusDays(9)));
		LoyaltyConfigDTO.LoyaltyProgramDTO config = service.getLoyaltyConfig().getActiveProgram();
		assertEquals(TODAY.toString(), config.getRedemptionSuspendedFrom());
		assertEquals(TODAY.plusDays(9).toString(), config.getRedemptionSuspendedTo());
		assertTrue(config.isRedemptionSuspended());

		LoyaltyProgramDTO cleared = service.updateProgram(created.getId(), request(null, null, null));
		assertNull(cleared.getRedemptionSuspendedFrom());
		assertNull(cleared.getRedemptionSuspendedTo());
	}

	@Test
	@DisplayName("One day without the other, or the last before the first: refused, at the creation (the current programme"
			+ " stays) and at a change (the days not written)")
	void wrongDays() {
		LocalDate[][] wrong = { { TODAY, null }, { null, TODAY }, { TODAY, TODAY.minusDays(1) } };
		for (LocalDate[] days : wrong) {
			assertThrows(IllegalArgumentException.class,
					() -> service.activateNewProgram(request("NEW", days[0], days[1])));
			assertThrows(IllegalArgumentException.class,
					() -> service.updateProgram(program.getId(), request(null, days[0], days[1])));
		}
		assertTrue(program.getActive());
		assertNull(program.getRedemptionSuspendedFrom());
		assertNull(program.getRedemptionSuspendedTo());
	}

	@Test
	@DisplayName("The event's description: the two days when set, absent for a programme without a suspension")
	void describedInTheEvent() {
		Map<String, String> before = AdminEvents.describe(program);
		assertNull(before.get(FROM));
		assertNull(before.get(TO));
		suspend(TODAY, TODAY.plusDays(3));
		Map<String, String> after = AdminEvents.describe(program);
		assertEquals(TODAY.format(DAY), after.get(FROM));
		assertEquals(TODAY.plusDays(3).format(DAY), after.get(TO));
	}

	@Test
	@DisplayName("The event \"Programme de fidélité enregistré\" of a save: the two days before and after, when set, changed"
			+ " and cleared; a day that did not change is not named")
	void eventBeforeAndAfter() {
		InMemoryEventLog log = new InMemoryEventLog();
		InMemoryStock.set(service, LoyaltyService.class, "adminEvents", new AdminEvents(log.eventLog()));
		program.setName("Fidélité");
		LocalDate from = LocalDate.of(2027, 1, 10);
		LocalDate to = LocalDate.of(2027, 2, 20);
		service.updateProgram(program.getId(), request(null, from, to));
		service.updateProgram(program.getId(), request(null, from, to.plusDays(2)));
		service.updateProgram(program.getId(), request(null, null, null));

		String changed = "Programme de fidélité FID modifié : ";
		assertEquals(List.of("LOYALTY_PROGRAM_SAVED", "LOYALTY_PROGRAM_SAVED", "LOYALTY_PROGRAM_SAVED"), log.codes());
		assertEquals(List.of(
				changed + FROM + " : — → 10/01/2027 ; " + TO + " : — → 20/02/2027.",
				changed + TO + " : 20/02/2027 → 22/02/2027.",
				changed + FROM + " : 10/01/2027 → — ; " + TO + " : 22/02/2027 → —."),
				log.rows.stream().map(row -> row.getDetails()).collect(Collectors.toList()));
	}

	// ─── Fixtures ────────────────────────────────────────────────

	private void suspend(LocalDate from, LocalDate to) {
		program.setRedemptionSuspendedFrom(from);
		program.setRedemptionSuspendedTo(to);
	}

	/** A new programme (a code) or a change of one (null). */
	private static LoyaltyProgram request(String code, LocalDate from, LocalDate to) {
		LoyaltyProgram request = new LoyaltyProgram();
		request.setProgramCode(code);
		request.setName(code);
		request.setRedemptionSuspendedFrom(from);
		request.setRedemptionSuspendedTo(to);
		return request;
	}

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
