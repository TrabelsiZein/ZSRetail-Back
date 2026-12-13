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
 * 3.7.0, exchange step 2, part 2a: "Participe aux échanges inter-magasins" at the store (hol_link_right in memory):
 * never received, off and nothing saved; a heartbeat answer without it (an older head office) changes nothing; saved only
 * when it changes; the heartbeat field read by this store, ignored by an older one, absent from an older head office.
 */
class ForeignReturnsTest {

	final Map<String, LinkRight> rights = new HashMap<>();
	LinkRightRepository repository;
	ForeignReturns foreign;

	@BeforeEach
	void setUp() {
		repository = mock(LinkRightRepository.class);
		when(repository.findByCode(anyString())).thenAnswer(call -> Optional.ofNullable(rights.get(call.getArgument(0))));
		when(repository.save(any(LinkRight.class))).thenAnswer(call -> {
			LinkRight right = call.getArgument(0);
			rights.put(right.getCode(), right);
			return right;
		});
		foreign = new ForeignReturns(repository);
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
		assertEquals(at, rights.get(ForeignReturns.CODE).getReceivedAt());
		foreign.received(true, at.plusMinutes(1));
		foreign.received(null, at.plusMinutes(2));
		verify(repository, times(1)).save(any());
		assertTrue(foreign.on(), "kept when not sent");
		assertTrue(new ForeignReturns(repository).on(), "after a restart: the saved value");
		foreign.received(false, at.plusMinutes(3));
		assertFalse(foreign.on());
		assertFalse(rights.get(ForeignReturns.CODE).getGranted());
		verify(repository, times(2)).save(any());
	}

	@Test
	@DisplayName("Its own row of hol_link_right, code FOREIGN_RETURNS")
	void ownCode() {
		foreign.received(true, LocalDateTime.now());
		assertEquals(1, rights.size());
		assertTrue(rights.containsKey("FOREIGN_RETURNS"));
	}

	@Test
	@DisplayName("The heartbeat field: read by this store; an older store ignores it; an older head office sends none")
	void heartbeatField() throws Exception {
		ObjectMapper json = new ObjectMapper();
		HeadOfficeHeartbeatAnswerDTO answer = new HeadOfficeHeartbeatAnswerDTO("S1", "2026-12-13T10:00:00+01:00", false,
				false, false, false, false, false);
		answer.setForeignReturns(true);
		String text = json.writeValueAsString(answer);
		assertTrue(text.contains("\"foreignReturns\":true"), text);
		// this store reads it
		assertTrue(json.readValue(text, HeadOfficeHeartbeatAnswerDTO.class).getForeignReturns());
		// an older store reads an answer of before (its own shape: here the ping's fields) and ignores the new one
		HeadOfficePingDTO older = json.readerFor(OlderAnswer.class).readValue(text);
		assertEquals("S1", older.getStoreCode());
		// an older head office sends no field: null, the saved value kept
		HeadOfficeHeartbeatAnswerDTO fromOlder = json.readValue("{\"storeCode\":\"S1\",\"canEditMembers\":true}",
				HeadOfficeHeartbeatAnswerDTO.class);
		assertNull(fromOlder.getForeignReturns());
		HeadOfficeCallResult result = HeadOfficeCallResult.online("t", true, false, null, null)
				.withConventionRequiresOnline(true).withForeignReturns(fromOlder.getForeignReturns());
		assertNull(result.getForeignReturns());
		assertTrue(result.getConventionRequiresOnline(), "the other switches untouched");
		assertTrue(HeadOfficeCallResult.online("t").withForeignReturns(true).withTicketTemplatesManaged(false)
				.getForeignReturns(), "kept through the other copies");
	}

	/** An older store's answer type: the known fields only, unknown ones ignored as the real DTO does. */
	@com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
	static class OlderAnswer extends HeadOfficePingDTO {
	}
}
