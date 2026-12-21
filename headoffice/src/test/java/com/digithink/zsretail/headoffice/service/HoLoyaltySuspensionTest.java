package com.digithink.zsretail.headoffice.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMemberResultDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyMovementCopyDTO;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.support.InMemoryLoyalty;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.support.InMemoryHoLoyalty;

/**
 * 3.10.0, ZEN (docs/modules/loyalty.md, "Suspension of the use of points"), the head office's side: a programme that
 * suspends the use of points is sent again to the store that reaches 3.10.0, and a use a store already made is applied.
 */
class HoLoyaltySuspensionTest {

	private static final LocalDate TODAY = LocalDate.now();

	private final InMemoryLoyalty db = new InMemoryLoyalty(1);
	private final InMemoryHoLoyalty hoDb = new InMemoryHoLoyalty(db);
	private final Store rs01 = store(1L, "RS01");
	private final Store rs02 = store(2L, "RS02");
	private HoLoyaltyService register;
	private CopiesDownFeed feed;
	private HoLoyaltyReceiver receiver;
	private LoyaltyService loyaltyService;

	@BeforeEach
	void setUp() {
		CopiesDownFeed[] holder = new CopiesDownFeed[1];
		register = new HoLoyaltyService(db.memberRepository(), db.programRepository(), () -> holder[0]);
		feed = new InMemoryDownTables().feed(Collections.singletonList(register));
		holder[0] = feed;
		receiver = new HoLoyaltyReceiver(db.memberRepository(), db.programRepository(), db.transactionRepository(),
				db.functionRepository(), db.customerRepository(), hoDb.aliasRepository(), hoDb.movementRepository(),
				register, () -> loyaltyService, TransactionOperations.withoutTransaction());
		loyaltyService = db.loyaltyService(register);
	}

	@Test
	@DisplayName("A store that reaches 3.10.0 gets a programme without levels again when it has the two days, it alone")
	void sentAgainToAnUpgradedStore() {
		LoyaltyProgram program = new LoyaltyProgram();
		program.setProgramCode("FID");
		program.setName("No level");
		program.setRedemptionSuspendedFrom(TODAY);
		program.setRedemptionSuspendedTo(TODAY.plusDays(30));
		loyaltyService.activateNewProgram(program);
		String cursor = feed.pull(rs01, "LOYALTY", "", 100).getCursor();
		String other = feed.pull(rs02, "LOYALTY", "", 100).getCursor();

		register.levelKeysForStore(rs01.getId());
		CopiesDownAnswerDTO page = feed.pull(rs01, "LOYALTY", cursor, 100);
		assertEquals(1, page.getRecords().size());
		assertTrue(page.getRecords().get(0).hasNonNull("redemptionSuspendedFrom"));
		assertTrue(page.getRecords().get(0).hasNonNull("redemptionSuspendedTo"));
		assertEquals(0, feed.pull(rs02, "LOYALTY", other, 100).getRecords().size());
	}

	@Test
	@DisplayName("A use of points a store made (an older one, or before the days reached it) is applied, never refused")
	void movementOfAStoreApplied() {
		LoyaltyProgram program = db.program("FID", 1.0, true, null);
		program.setRedemptionSuspendedFrom(TODAY);
		program.setRedemptionSuspendedTo(TODAY);
		LoyaltyMember member = db.member("LYL-HO-000001", "SAMI", "BEN", "29954290", true, null);
		member.setLoyaltyPoints(500);
		LoyaltyMovementCopyDTO used = new LoyaltyMovementCopyDTO();
		used.setKey("1");
		used.setCardNumber("LYL-HO-000001");
		used.setType("REDEEMED");
		used.setPoints(100);
		used.setDelta(-100);
		used.setSalesNumber("S1");
		used.setProgramCode("FID");
		used.setDate(LocalDateTime.now());
		receiver.receiveMovements(rs01, Collections.singletonList(used));
		assertEquals(400, member.getLoyaltyPoints());
	}

	@Test
	@DisplayName("3.11.0: a member a store sends with a typed card is received though the numbers are automatic: never lost")
	void typedMemberOfAStoreReceived() {
		db.program("FID", 1.0, true, null).setCardNumberAutomatic(true);
		com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO sent =
				new com.digithink.zsretail.core.link.dto.LoyaltyMemberCopyDTO();
		sent.setCardNumber("ZEN00012345");
		sent.setFirstName("SAMI");
		sent.setLastName("BEN");
		sent.setPhone("29954290");
		sent.setActive(true);
		assertEquals(LoyaltyMemberResultDTO.CREATED, receiver.receiveMembers(rs01, Collections.singletonList(sent)).get(0)
				.getOutcome());
		assertTrue(db.card("ZEN00012345").isPresent());
	}

	@Test
	@DisplayName("3.11.0: a store that reaches 3.11.0 gets the programme again when its card numbers are automatic, it alone")
	void cardSettingSentAgain() {
		LoyaltyProgram program = new LoyaltyProgram();
		program.setProgramCode("FID");
		program.setName("Automatic");
		Long id = loyaltyService.activateNewProgram(program).getId();
		String cursor = feed.pull(rs01, "LOYALTY", "", 100).getCursor();
		register.cardSettingForStore(rs01.getId());
		assertEquals(0, feed.pull(rs01, "LOYALTY", cursor, 100).getRecords().size(), "free entry: nothing to bring");

		LoyaltyProgram patch = new LoyaltyProgram();
		patch.setCardNumberAutomatic(true);
		loyaltyService.updateProgram(id, patch);
		cursor = feed.pull(rs01, "LOYALTY", cursor, 100).getCursor();
		String other = feed.pull(rs02, "LOYALTY", "", 100).getCursor();
		register.cardSettingForStore(rs01.getId());
		CopiesDownAnswerDTO page = feed.pull(rs01, "LOYALTY", cursor, 100);
		assertEquals(1, page.getRecords().size());
		assertTrue(page.getRecords().get(0).get("cardNumberAutomatic").asBoolean());
		assertEquals(0, feed.pull(rs02, "LOYALTY", other, 100).getRecords().size());
	}

	private static Store store(long id, String code) {
		Store store = new Store();
		store.setId(id);
		store.setCode(code);
		store.setName("Store " + code);
		return store;
	}
}
