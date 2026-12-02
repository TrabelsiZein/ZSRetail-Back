package com.digithink.zsretail.headoffice.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.link.dto.ConventionUsageAnswerDTO;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.HoConventionUsageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * 3.6.0, conventions step 6, part N1: GET /ho/conventions/usage passes the authenticated store (never a parameter),
 * the codes and the store's day to the service; 400 {error} for a missing parameter or a day that is not a date; the
 * answer's JSON (a found card, a card not found). Plain JUnit.
 */
class HeadOfficeConventionAPITest {

	private final HoConventionUsageService service = mock(HoConventionUsageService.class);
	private final HeadOfficeConventionAPI api = new HeadOfficeConventionAPI(service);
	private final Store store = new Store();
	private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

	@Test
	@DisplayName("The asking store is the principal; the day parsed; the answer as the service gives it")
	void asked() throws Exception {
		store.setId(7L);
		ConventionUsageAnswerDTO answer = new ConventionUsageAnswerDTO();
		answer.setFound(true);
		answer.setConventionCode("D2-SANTE");
		answer.setCardNumber("D2-SANTE-00011");
		answer.setDay(LocalDate.of(2026, 12, 2));
		answer.setUsesToday(1L);
		answer.setUsesThisMonth(1L);
		answer.setAmountThisMonth(95.2);
		answer.setConventionStatus("ACTIVE");
		answer.setCardStatus("ACTIVE");
		when(service.usage(eq(store), eq("D2-SANTE"), eq("D2-SANTE-00011"), eq(LocalDate.of(2026, 12, 2))))
				.thenReturn(answer);

		ResponseEntity<?> response = api.usage(store, "D2-SANTE", "D2-SANTE-00011", "2026-12-02");

		assertEquals(200, response.getStatusCodeValue());
		assertEquals("{\"found\":true,\"conventionCode\":\"D2-SANTE\",\"cardNumber\":\"D2-SANTE-00011\",\"day\":"
				+ "\"2026-12-02\",\"usesToday\":1,\"usesThisMonth\":1,\"amountThisMonth\":95.2,\"conventionStatus\":"
				+ "\"ACTIVE\",\"cardStatus\":\"ACTIVE\"}", json.writeValueAsString(response.getBody()));
	}

	@Test
	@DisplayName("Not found is a 200 answer, not an error: found false, which one, no figure")
	void notFound() throws Exception {
		ConventionUsageAnswerDTO answer = new ConventionUsageAnswerDTO();
		answer.setNotFound(ConventionUsageAnswerDTO.NO_CARD);
		answer.setConventionCode("D2-SANTE");
		answer.setCardNumber("D2-SANTE-99999");
		answer.setDay(LocalDate.of(2026, 12, 2));
		answer.setConventionStatus("ACTIVE");
		when(service.usage(any(), any(), any(), any())).thenReturn(answer);

		ResponseEntity<?> response = api.usage(store, "D2-SANTE", "D2-SANTE-99999", "2026-12-02");

		assertEquals(200, response.getStatusCodeValue());
		assertEquals("{\"found\":false,\"notFound\":\"CARD\",\"conventionCode\":\"D2-SANTE\",\"cardNumber\":"
				+ "\"D2-SANTE-99999\",\"day\":\"2026-12-02\",\"conventionStatus\":\"ACTIVE\"}",
				json.writeValueAsString(response.getBody()));
	}

	@Test
	@DisplayName("400 {error}: a day that is not a date; a parameter the service says is missing")
	void badRequests() {
		ResponseEntity<?> notADate = api.usage(store, "D2-SANTE", "D2-SANTE-00011", "02/12/2026");
		assertEquals(400, notADate.getStatusCodeValue());
		assertEquals("day is not a date (yyyy-MM-dd): 02/12/2026", ((Map<?, ?>) notADate.getBody()).get("error"));

		when(service.usage(any(), any(), any(), any())).thenThrow(new IllegalArgumentException("card is required"));
		ResponseEntity<?> missing = api.usage(store, "D2-SANTE", null, "2026-12-02");
		assertEquals(400, missing.getStatusCodeValue());
		assertEquals("card is required", ((Map<?, ?>) missing.getBody()).get("error"));
		verify(service).usage(store, "D2-SANTE", null, LocalDate.of(2026, 12, 2));
	}
}
