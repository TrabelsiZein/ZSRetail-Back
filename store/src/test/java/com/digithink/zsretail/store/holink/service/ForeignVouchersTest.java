package com.digithink.zsretail.store.holink.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.dto.HeadOfficeHeartbeatAnswerDTO;
import com.digithink.zsretail.core.link.dto.HeadOfficePingDTO;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.7.0, exchange step 3, part 3a: "Accepte les bons des autres magasins" at the store (hol_link_right in memory):
 * never received, off and nothing saved; a heartbeat answer without it (an older head office) changes nothing; saved only
 * when it changes; the heartbeat field read by this store, ignored by an older one, absent from an older head office.
 */
class ForeignVouchersTest {

	final Map<String, LinkRight> rights = new HashMap<>();
	LinkRightRepository repository;
	ForeignVouchers foreign;

	@BeforeEach
	void setUp() {
		repository = mock(LinkRightRepository.class);
		when(repository.findByCode(anyString())).thenAnswer(call -> Optional.ofNullable(rights.get(call.getArgument(0))));
		when(repository.save(any(LinkRight.class))).thenAnswer(call -> {
			LinkRight right = call.getArgument(0);
			rights.put(right.getCode(), right);
			return right;
		});
		foreign = new ForeignVouchers(repository);
	}

	@Test
	@DisplayName("Never received: off, nothing saved; an answer without the field (an older head office) changes nothing")
	void offByDefault() {
		assertFalse(foreign.on());
		assertNull(foreign.saved());
		foreign.received(null, LocalDateTime.now());
		assertFalse(foreign.on());
		assertTrue(rights.isEmpty(), "nothing saved");
		verify(repository, never()).save(any());
	}

	@Test
	@DisplayName("Saved when it changes only, kept when not sent, read again after a restart")
	void savedOnChange() {
		LocalDateTime at = LocalDateTime.of(2026, 12, 13, 10, 0);
		foreign.received(true, at);
		assertTrue(foreign.on());
		assertEquals(at, rights.get(ForeignVouchers.CODE).getReceivedAt());
		foreign.received(true, at.plusMinutes(1));
		foreign.received(null, at.plusMinutes(2));
		verify(repository, times(1)).save(any());
		assertTrue(foreign.on(), "kept when not sent");
		assertTrue(new ForeignVouchers(repository).on(), "after a restart: the saved value");
		foreign.received(false, at.plusMinutes(3));
		assertFalse(foreign.on());
		assertFalse(rights.get(ForeignVouchers.CODE).getGranted());
		verify(repository, times(2)).save(any());
	}

	@Test
	@DisplayName("Its own row of hol_link_right, code FOREIGN_VOUCHERS")
	void ownCode() {
		foreign.received(true, LocalDateTime.now());
		assertEquals(1, rights.size());
		assertTrue(rights.containsKey("FOREIGN_VOUCHERS"));
	}

	@Test
	@DisplayName("Independent of the exchanges switch (step 2): each its own row, one on and the other off")
	void independentOfForeignReturns() {
		ForeignReturns returns = new ForeignReturns(repository);
		foreign.received(true, LocalDateTime.now());
		assertTrue(foreign.on());
		assertFalse(returns.on(), "the vouchers switch does not turn the exchanges on");
		returns.received(true, LocalDateTime.now());
		foreign.received(false, LocalDateTime.now());
		assertTrue(returns.on());
		assertFalse(foreign.on());
		assertEquals(2, rights.size());
		HeadOfficeCallResult both = HeadOfficeCallResult.online("t").withForeignReturns(true).withForeignVouchers(false);
		assertTrue(both.getForeignReturns());
		assertFalse(both.getForeignVouchers());
		assertTrue(both.withConventionRequiresOnline(true).withCatalogueRights(true, true).withForeignReturns(false)
				.getForeignVouchers() == Boolean.FALSE, "kept through the other copies");
	}

	@Test
	@DisplayName("The heartbeat field: read by this store; an older store ignores it; an older head office sends none")
	void heartbeatField() throws Exception {
		ObjectMapper json = new ObjectMapper();
		HeadOfficeHeartbeatAnswerDTO answer = new HeadOfficeHeartbeatAnswerDTO("S1", "2026-12-13T10:00:00+01:00", false,
				false, false, false, false, false);
		answer.setForeignVouchers(true);
		String text = json.writeValueAsString(answer);
		assertTrue(text.contains("\"foreignVouchers\":true"), text);
		// this store reads it
		assertTrue(json.readValue(text, HeadOfficeHeartbeatAnswerDTO.class).getForeignVouchers());
		// an older store reads an answer of before (its own shape: here the ping's fields) and ignores the new one
		HeadOfficePingDTO older = json.readerFor(OlderAnswer.class).readValue(text);
		assertEquals("S1", older.getStoreCode());
		// an older head office sends no field: null, the saved value kept
		HeadOfficeHeartbeatAnswerDTO fromOlder = json.readValue("{\"storeCode\":\"S1\",\"canEditMembers\":true}",
				HeadOfficeHeartbeatAnswerDTO.class);
		assertNull(fromOlder.getForeignVouchers());
		HeadOfficeCallResult result = HeadOfficeCallResult.online("t", true, false, null, null)
				.withConventionRequiresOnline(true).withForeignVouchers(fromOlder.getForeignVouchers());
		assertNull(result.getForeignVouchers());
		assertTrue(result.getConventionRequiresOnline(), "the other switches untouched");
		assertTrue(HeadOfficeCallResult.online("t").withForeignVouchers(true).withTicketTemplatesManaged(false)
				.getForeignVouchers(), "kept through the other copies");
	}

	/** An older store's answer type: the known fields only, unknown ones ignored as the real DTO does. */
	@com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
	static class OlderAnswer extends HeadOfficePingDTO {
	}
}
