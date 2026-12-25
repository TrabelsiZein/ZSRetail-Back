package com.digithink.zsretail.core.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.model.AcceptedTicket;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.AcceptedTicketService;
import com.digithink.zsretail.core.service.CommonTicketIssuers;
import com.digithink.zsretail.core.service.PaymentMethodService;

/** 3.12.0: the accepted tickets of a store whose payment methods are the head office's: consulted, never written. */
class AcceptedTicketHeadOfficeDecidesTest {

	@Test
	@DisplayName("Every write of the accepted tickets: 409 HEAD_OFFICE_DECIDES, nothing asked to the service")
	void refused() throws Exception {
		AcceptedTicketAPI api = new AcceptedTicketAPI();
		AcceptedTicketService service = mock(AcceptedTicketService.class);
		CurrentUserProvider users = mock(CurrentUserProvider.class);
		ApplicationModeService modes = mock(ApplicationModeService.class);
		when(users.currentUserHasPermission(PaymentMethodService.WRITE_PERMISSION)).thenReturn(true);
		when(modes.isPaymentMethodsOwnedByHeadOffice()).thenReturn(true);
		ReflectionTestUtils.setField(api, null, service, AcceptedTicketService.class);
		ReflectionTestUtils.setField(api, "currentUserProvider", users);
		ReflectionTestUtils.setField(api, "modes", modes);
		for (ResponseEntity<?> answer : Arrays.asList(api.add(1L, new AcceptedTicket()),
				api.edit(1L, 2L, new AcceptedTicket()), api.delete(1L, 2L),
				api.addCommon(1L, CommonTicketIssuers.Kind.values()[0]))) {
			assertEquals(409, answer.getStatusCodeValue());
			assertEquals("HEAD_OFFICE_DECIDES", ((Map<?, ?>) answer.getBody()).get("reason"));
		}
		verifyNoInteractions(service);
	}
}
