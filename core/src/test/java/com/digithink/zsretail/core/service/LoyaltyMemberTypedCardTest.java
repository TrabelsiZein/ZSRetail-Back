package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.CreateLoyaltyMemberRequestDTO;
import com.digithink.zsretail.core.dto.LoyaltyMemberDTO;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.service.LoyaltyCardPlaces.Place;
import com.digithink.zsretail.core.support.InMemoryLoyalty;

/**
 * 3.7.0, loyalty members step 2a: a card number typed (or scanned) in the member form of a store or head office whose
 * loyalty is its own. Empty: the number is made as before; typed: checked (LoyaltyCardCheck) and kept as typed, trimmed;
 * never changed afterwards.
 */
class LoyaltyMemberTypedCardTest {

	private InMemoryLoyalty db;
	private LoyaltyService service;

	@BeforeEach
	void setUp() {
		db = new InMemoryLoyalty(1);
		service = db.loyaltyService(null);
	}

	private static CreateLoyaltyMemberRequestDTO request(String card, String first, String phone) {
		CreateLoyaltyMemberRequestDTO r = new CreateLoyaltyMemberRequestDTO();
		r.setCardNumber(card);
		r.setFirstName(first);
		r.setLastName("BEN");
		r.setPhone(phone);
		return r;
	}

	@Test
	@DisplayName("Empty or blank: the number is made as before (LYL-000001, LYL-000002), nothing looked up")
	void emptyIsGenerated() {
		assertEquals("LYL-000001", service.createMember(request(null, "SAMI", "29954290")).getCardNumber());
		assertEquals("LYL-000002", service.createMember(request("   ", "ALI", "22984935")).getCardNumber());
		assertEquals(0, db.placeLookups.size());
	}

	@Test
	@DisplayName("Typed: kept as typed, trimmed; the numbering goes on after it")
	void typedIsKept() {
		LoyaltyMemberDTO sami = service.createMember(request("  Zen00012345 ", "SAMI", "29954290"));
		assertEquals("Zen00012345", sami.getCardNumber());
		assertEquals("SAMI", db.card("Zen00012345").get().getFirstName());
		assertEquals("LYL-000001", service.createMember(request("", "ALI", "22984935")).getCardNumber());
	}

	@Test
	@DisplayName("Typed and refused (a member's card in another case, a convention card, LYL-...): nothing saved")
	void refusedSavesNothing() {
		db.member("ZEN00012345", "Amel", "Trabelsi", "22333444", false, null);
		db.holdElsewhere(Place.CONVENTION, "CNV-0001");
		int saves = db.memberSaves;
		assertEquals(LoyaltyCardRefusal.TAKEN, refused("zen00012345"));
		assertEquals(LoyaltyCardRefusal.CONVENTION, refused("CNV-0001"));
		assertEquals(LoyaltyCardRefusal.LOYALTY_RANGE, refused("LYL-000009"));
		assertEquals(saves, db.memberSaves, "nothing written");
		assertEquals(1, db.members.size());
	}

	private String refused(String card) {
		return assertThrows(LoyaltyCardException.class,
				() -> service.createMember(request(card, "SAMI", "29954290"))).getRefusal().getCode();
	}

	@Test
	@DisplayName("Update: no card or the member's own (any case, spaces around) is fine; another one is refused,"
			+ " LOYALTY_CARD_IMMUTABLE, nothing changed")
	void updateNeverChangesTheCard() {
		LoyaltyMemberDTO created = service.createMember(request("ZEN00012345", "SAMI", "29954290"));
		LoyaltyMember sami = db.card(created.getCardNumber()).get();
		service.updateMember(sami.getId(), request(null, "SAMIR", "29954290"));
		service.updateMember(sami.getId(), request(" zen00012345 ", "SAMIR", "29954290"));
		assertEquals("SAMIR", sami.getFirstName());
		LoyaltyCardException e = assertThrows(LoyaltyCardException.class,
				() -> service.updateMember(sami.getId(), request("ZEN00099999", "SAMY", "29954290")));
		assertEquals(LoyaltyCardRefusal.IMMUTABLE, e.getRefusal().getCode());
		assertEquals(409, e.getRefusal().getStatus());
		assertEquals("ZEN00012345", sami.getCardNumber());
		assertEquals("SAMIR", sami.getFirstName(), "refused before any change");
	}
}
