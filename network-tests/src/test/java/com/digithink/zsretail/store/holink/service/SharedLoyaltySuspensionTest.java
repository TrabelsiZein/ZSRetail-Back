package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.exception.LoyaltyRedeemRefusal;
import com.digithink.zsretail.core.link.dto.CopiesDownAnswerDTO;
import com.digithink.zsretail.core.link.dto.LoyaltyProgramCopyDTO;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.support.InMemoryLoyalty;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.HoLoyaltyService;
import com.digithink.zsretail.headoffice.service.InMemoryDownTables;
import com.digithink.zsretail.store.support.InMemoryStoreLink;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 3.10.0, ZEN (docs/modules/loyalty.md, "Suspension of the use of points"): the two days typed at the head office, read in
 * the JSON its feed answers and written by the store's LoyaltyCopyWriter, then followed at the store by its LoyaltyService.
 */
class SharedLoyaltySuspensionTest {

	private static final LocalDate TODAY = LocalDate.now();
	private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

	private final InMemoryLoyalty ho = new InMemoryLoyalty(1);
	private final InMemoryLoyalty db = new InMemoryLoyalty(100_000);
	private final InMemoryStoreLink link = new InMemoryStoreLink(db);
	private final Store rs01 = new Store();
	private HoLoyaltyService register;
	private CopiesDownFeed feed;
	private LoyaltyService hoLoyalty;
	private LoyaltyService storeLoyalty;
	private LoyaltyCopyWriter writer;
	private Long programId;
	private LoyaltyMember member;
	private String cursor = "";

	@BeforeEach
	void setUp() throws Exception {
		CopiesDownFeed[] holder = new CopiesDownFeed[1];
		register = new HoLoyaltyService(ho.memberRepository(), ho.programRepository(), () -> holder[0]);
		feed = new InMemoryDownTables().feed(Collections.singletonList(register));
		holder[0] = feed;
		hoLoyalty = ho.loyaltyService(register);
		rs01.setId(1L);
		rs01.setCode("RS01");
		LoyaltyProgram program = new LoyaltyProgram();
		program.setProgramCode("FID");
		program.setName("Fidelity");
		programId = hoLoyalty.activateNewProgram(program).getId();

		storeLoyalty = db.loyaltyService(null);
		writer = new LoyaltyCopyWriter(db.memberRepository(), db.programRepository(), db.functionRepository(),
				db.customerRepository(), link.memberCopyRepository(), link.movementCopyRepository());
		member = db.member("LYL-HO-000001", "SAMI", "BEN", null, true, RecordOrigin.HEAD_OFFICE);
		member.setLoyaltyPoints(1000);
		assertTrue(pull(false), "the programme, without a suspension");
	}

	@Test
	@DisplayName("Set, changed and cleared at the head office: each change of one day alone is written at the store and"
			+ " followed there; the same copy again writes nothing")
	void setChangedCleared() throws Exception {
		redeem();
		suspend(TODAY, TODAY.plusDays(30));
		assertTrue(pull(false));
		assertEquals(TODAY, here().getRedemptionSuspendedFrom());
		assertEquals(TODAY.plusDays(30), here().getRedemptionSuspendedTo());
		LoyaltyRedeemRefusal refused = assertThrows(LoyaltyRedeemRefusal.class, this::redeem);
		assertEquals(LoyaltyRedeemRefusal.REDEMPTION_SUSPENDED, refused.getCode());
		assertFalse(writer.saveProgram(LoyaltyProgramCopyDTO.of(ho.programs.get(programId))).isWritten(), "unchanged");

		suspend(TODAY, TODAY.plusDays(40));
		assertTrue(pull(false), "the last day alone");
		suspend(TODAY.plusDays(2), TODAY.plusDays(40));
		assertTrue(pull(false), "the first day alone");
		redeem();

		suspend(TODAY, TODAY);
		assertTrue(pull(false));
		assertThrows(LoyaltyRedeemRefusal.class, this::redeem);
		suspend(null, null);
		assertTrue(pull(false));
		assertNull(here().getRedemptionSuspendedFrom());
		assertNull(here().getRedemptionSuspendedTo());
		redeem();
	}

	@Test
	@DisplayName("A store before 3.10.0 drops the two days and keeps accepting points; when it reaches 3.10.0 the programme"
			+ " comes again without a save, and points are refused")
	void olderStoreThenUpgraded() throws Exception {
		suspend(TODAY, TODAY.plusDays(30));
		assertFalse(pull(true), "nothing this store knows has changed");
		assertNull(here().getRedemptionSuspendedFrom());
		redeem();

		register.levelKeysForStore(rs01.getId()); // the heartbeat that says 3.10.0 (StoreServiceTest)
		assertTrue(pull(false));
		assertThrows(LoyaltyRedeemRefusal.class, this::redeem);
	}

	@Test
	@DisplayName("A copy from a head office before 3.10.0, without the two fields: no suspension; a field the store does not"
			+ " know is ignored, not refused")
	void olderHeadOffice() throws Exception {
		ObjectNode copy = MAPPER.valueToTree(LoyaltyProgramCopyDTO.of(ho.programs.get(programId)));
		withoutTheDays(copy);
		copy.put("aFieldOfLater", "2027-01-10");
		assertFalse(writer.saveProgram(MAPPER.treeToValue(copy, LoyaltyProgramCopyDTO.class)).isWritten());
		assertNull(here().getRedemptionSuspendedFrom());
		redeem();
	}

	@Test
	@DisplayName("3.11.0: the card number setting alone is written at the store and followed there; from an older head"
			+ " office (absent), free entry")
	void cardNumberSetting() throws Exception {
		automatic(true);
		assertTrue(pull(false));
		assertEquals(Boolean.TRUE, here().getCardNumberAutomatic());
		assertThrows(com.digithink.zsretail.core.service.LoyaltyCardException.class,
				() -> storeLoyalty.createMember(typedMember()));

		ObjectNode older = MAPPER.valueToTree(LoyaltyProgramCopyDTO.of(ho.programs.get(programId)));
		older.remove("cardNumberAutomatic");
		assertTrue(writer.saveProgram(MAPPER.treeToValue(older, LoyaltyProgramCopyDTO.class)).isWritten());
		assertEquals("ZEN1", storeLoyalty.createMember(typedMember()).getCardNumber());

		automatic(false);
		pull(false);
		assertEquals(Boolean.FALSE, here().getCardNumberAutomatic());
	}

	private void automatic(boolean value) {
		LoyaltyProgram patch = new LoyaltyProgram();
		patch.setCardNumberAutomatic(value);
		hoLoyalty.updateProgram(programId, patch);
	}

	private static com.digithink.zsretail.core.dto.CreateLoyaltyMemberRequestDTO typedMember() {
		com.digithink.zsretail.core.dto.CreateLoyaltyMemberRequestDTO r =
				new com.digithink.zsretail.core.dto.CreateLoyaltyMemberRequestDTO();
		r.setCardNumber("ZEN1");
		r.setFirstName("ALI");
		r.setLastName("BEN");
		r.setPhone("22984935");
		return r;
	}

	// ─── Fixtures ────────────────────────────────────────────────

	/** The programme's record since the last pull, through its JSON, written as the store does; whether it was. */
	private boolean pull(boolean olderStore) throws Exception {
		CopiesDownAnswerDTO page = feed.pull(rs01, "LOYALTY", cursor, 100);
		cursor = page.getCursor();
		assertEquals(1, page.getRecords().size(), "the programme sent");
		ObjectNode copy = MAPPER.readValue(MAPPER.writeValueAsString(page.getRecords().get(0)), ObjectNode.class);
		if (olderStore) {
			withoutTheDays(copy);
		}
		return writer.saveProgram(MAPPER.treeToValue(copy, LoyaltyProgramCopyDTO.class)).isWritten();
	}

	private static void withoutTheDays(ObjectNode copy) {
		copy.remove(Arrays.asList("redemptionSuspendedFrom", "redemptionSuspendedTo"));
	}

	private void suspend(LocalDate from, LocalDate to) {
		LoyaltyProgram patch = new LoyaltyProgram();
		patch.setRedemptionSuspendedFrom(from);
		patch.setRedemptionSuspendedTo(to);
		hoLoyalty.updateProgram(programId, patch);
	}

	private LoyaltyProgram here() {
		return storeLoyalty.getActiveProgram().get();
	}

	/** 100 points on a ticket of 100 TND. */
	private void redeem() {
		SalesHeader sale = new SalesHeader();
		sale.setId(db.nextId());
		sale.setSalesNumber("S" + sale.getId());
		sale.setTotalAmount(99.0);
		storeLoyalty.redeemPoints(member.getId(), 100, sale, null);
	}
}
