package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

import javax.persistence.Column;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.CreateLoyaltyMemberRequestDTO;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/** 3.11.0 (ZEN): loyalty_program.card_number_automatic: the card numbers made by the application only. */
class LoyaltyCardAutomaticTest {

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
	@DisplayName("Automatic: a typed number is refused with its code, nothing saved; empty: the number is made; free (null, false): as before")
	void creation() {
		assertEquals("ZEN1", service.createMember(member("ZEN1", "29954290")).getCardNumber(), "null: free");
		program.setCardNumberAutomatic(false);
		assertEquals("ZEN2", service.createMember(member("ZEN2", "29954291")).getCardNumber());

		program.setCardNumberAutomatic(true);
		int saves = db.memberSaves;
		LoyaltyCardException refused = assertThrows(LoyaltyCardException.class,
				() -> service.createMember(member("ZEN3", "29954292")));
		assertEquals("LOYALTY_CARD_AUTOMATIC", refused.getRefusal().getCode());
		assertEquals(400, refused.getRefusal().getStatus());
		assertEquals(saves, db.memberSaves);
		assertEquals("LYL-000001", service.createMember(member("  ", "29954292")).getCardNumber());

		service.updateMember(db.card("ZEN1").get().getId(), member("ZEN1", "29954290")); // its own typed number stays
	}

	@Test
	@DisplayName("The check shared with the Excel import and the head office's reception does not know the setting")
	void sharedCheckUntouched() {
		program.setCardNumberAutomatic(true);
		assertNull(LoyaltyCardCheck.formOf("ZEN00012345"));
	}

	@Test
	@DisplayName("Changed at any time, transactions or not; absent = unchanged; in the programme list and GET /loyalty/config")
	void programmeField() {
		assertFalse(service.getLoyaltyConfig().getActiveProgram().isCardNumberAutomatic());
		service.adjustPoints(db.member("LYL-HO-000001", "SAMI", "BEN", "22984935", true, null).getId(), 10, "x", "admin");
		LoyaltyProgram patch = new LoyaltyProgram();
		patch.setCardNumberAutomatic(true);
		assertEquals(Boolean.TRUE, service.updateProgram(program.getId(), patch).getCardNumberAutomatic());
		assertTrue(service.getLoyaltyConfig().getActiveProgram().isCardNumberAutomatic());
		service.updateProgram(program.getId(), new LoyaltyProgram());
		assertEquals(Boolean.TRUE, program.getCardNumberAutomatic(), "absent: unchanged");
		assertEquals("Oui", AdminEvents.describe(program).get("Numéro de carte automatique"));
		patch.setCardNumberAutomatic(false);
		service.updateProgram(program.getId(), patch);
		Map<String, String> event = AdminEvents.describe(program);
		assertNull(event.get("Numéro de carte automatique"));
	}

	@Test
	@DisplayName("A new programme takes the setting of the one before (the active one, else the latest); sent, its own")
	void newProgramme() {
		program.setCardNumberAutomatic(true);
		assertEquals(Boolean.TRUE, service.activateNewProgram(programme("FID2")).getCardNumberAutomatic());
		db.programs.values().forEach(p -> p.setActive(false)); // none active: the latest that started
		db.programs.values().stream().filter(p -> "FID".equals(p.getProgramCode()))
				.forEach(p -> p.setStartDate(LocalDate.now().minusYears(1)));
		assertEquals(Boolean.TRUE, service.activateNewProgram(programme("FID3")).getCardNumberAutomatic());
		LoyaltyProgram free = programme("FID4");
		free.setCardNumberAutomatic(false);
		assertEquals(Boolean.FALSE, service.activateNewProgram(free).getCardNumberAutomatic());
	}

	@Test
	@DisplayName("db/3.11.0/update.sql: one nullable bit column, added only where it is missing, no data")
	void script() throws Exception {
		Column mapped = LoyaltyProgram.class.getDeclaredField("cardNumberAutomatic").getAnnotation(Column.class);
		assertTrue(mapped.nullable());
		try (InputStream in = getClass().getResourceAsStream("/db/3.11.0/update.sql")) {
			String whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			String section = whole.substring(whole.indexOf("-- >>> section loyalty-card-automatic"),
					whole.indexOf("-- <<< section loyalty-card-automatic")).replaceAll("(?m)^--.*$", " ").replaceAll("\\s+", " ").trim();
			assertEquals("IF OBJECT_ID(N'loyalty_program', N'U') IS NOT NULL AND COL_LENGTH(N'loyalty_program', N'"
					+ mapped.name() + "') IS NULL alter table loyalty_program add " + mapped.name() + " bit; GO", section);
		}
	}

	private static LoyaltyProgram programme(String code) {
		LoyaltyProgram p = new LoyaltyProgram();
		p.setProgramCode(code);
		p.setName(code);
		return p;
	}

	private static CreateLoyaltyMemberRequestDTO member(String card, String phone) {
		CreateLoyaltyMemberRequestDTO r = new CreateLoyaltyMemberRequestDTO();
		r.setCardNumber(card);
		r.setFirstName("SAMI");
		r.setLastName("BEN");
		r.setPhone(phone);
		return r;
	}
}
