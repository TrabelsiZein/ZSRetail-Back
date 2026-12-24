package com.digithink.zsretail.store.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;

/** 3.9.1: the loyalty member of a held ticket in GET /sales-header/pending-sales and /table-tickets. */
class HeldTicketMemberAnswerTest {

	@Test
	@DisplayName("A held ticket with a member gives the till what it shows of it; one without gives nothing")
	void heldMember() {
		Map<String, Object> answer = new HashMap<>();
		SalesHeader ticket = new SalesHeader();
		SalesHeaderAPI.putHeldMember(answer, ticket);
		assertTrue(answer.isEmpty());

		LoyaltyMember member = new LoyaltyMember();
		member.setId(12L);
		member.setCardNumber("LYL-000012");
		member.setFirstName("Leila");
		member.setLastName("M");
		member.setLoyaltyPoints(340);
		ticket.setLoyaltyMember(member);
		SalesHeaderAPI.putHeldMember(answer, ticket);
		Map<String, Object> expected = new HashMap<>();
		expected.put("id", 12L);
		expected.put("cardNumber", "LYL-000012");
		expected.put("firstName", "Leila");
		expected.put("lastName", "M");
		expected.put("loyaltyPoints", 340);
		assertEquals(expected, answer.get("loyaltyMember"));
	}

	@Test
	@DisplayName("3.10.0, F2: a ticket held with a ticket discount for members says it; one for everybody, or none, nothing")
	void heldMemberOffer() {
		Map<String, Object> answer = new HashMap<>();
		SalesHeader ticket = new SalesHeader();
		Promotion offer = new Promotion();
		ticket.setPromotion(offer);
		SalesHeaderAPI.putHeldMember(answer, ticket);
		assertTrue(answer.isEmpty());
		offer.setMemberOnly(true);
		SalesHeaderAPI.putHeldMember(answer, ticket);
		assertEquals(Boolean.TRUE, answer.get("memberOffer"));
	}

	@Test
	@DisplayName("3.12.0: a held ticket gives the till its promo codes; without one, nothing")
	void heldCodes() {
		Map<String, Object> answer = new HashMap<>();
		SalesHeader ticket = new SalesHeader();
		SalesHeaderAPI.putHeldCodes(answer, ticket);
		assertTrue(answer.isEmpty());
		ticket.setAppliedCodes(java.util.List.of("T2L10", "ETE"));
		SalesHeaderAPI.putHeldCodes(answer, ticket);
		assertEquals(java.util.List.of("T2L10", "ETE"), answer.get("appliedCodes"));
	}
}
