package com.digithink.zsretail.store.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.LoyaltyMember;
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
}
