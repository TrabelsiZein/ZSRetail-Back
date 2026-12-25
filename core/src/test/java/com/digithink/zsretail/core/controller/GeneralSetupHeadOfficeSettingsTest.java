package com.digithink.zsretail.core.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.service.PaymentMethodSettingsCheck;

/** 3.12.0: POST and DELETE /general-setup of the four settings of the payment methods' cards. */
class GeneralSetupHeadOfficeSettingsTest {

	private final GeneralSetupRepository rows = mock(GeneralSetupRepository.class);
	private final GeneralSetupService service = mock(GeneralSetupService.class);
	private final GeneralSetupAPI api = new GeneralSetupAPI();

	@BeforeEach
	void setUp() throws Exception {
		ReflectionTestUtils.setField(api, "service", service);
		GeneralSetupApiAccessTest.withTheRight(api);
		when(service.save(any())).thenAnswer(call -> call.getArgument(0));
		when(rows.findById(anyLong())).thenReturn(Optional.empty());
	}

	@Test
	@DisplayName("A store that follows the head office: the four settings are not created, not written over by their id, not deleted")
	void followsTheHeadOffice() throws Exception {
		ReflectionTestUtils.setField(api, "paymentMethodSettings", new PaymentMethodSettingsCheck(rows));
		assertEquals(4, PaymentMethodService.settingCodes().size());
		long id = 10;
		for (String code : PaymentMethodService.settingCodes()) {
			when(rows.findById(++id)).thenReturn(Optional.of(row(id, code)));
			assertRefused(code, api.create(row(null, code)));
			assertRefused(code, api.create(row(id, "ANOTHER_CODE")));
			assertRefused(code, api.deleteById(id));
		}
		verify(service, never()).save(any());
		verify(service, never()).deleteById(any());

		when(rows.findById(20L)).thenReturn(Optional.of(row(20L, "DEFAULT_LOCATION")));
		assertEquals(201, api.create(row(null, "ANOTHER_CODE")).getStatusCodeValue());
		assertEquals(204, api.deleteById(20L).getStatusCodeValue());
		verify(service).deleteById(20L);
	}

	@Test
	@DisplayName("Any other installation: as before, and nothing more is read")
	void decidesItself() throws Exception {
		assertEquals(201, api.create(row(null, "PLAFOND_ESPECE")).getStatusCodeValue());
		assertEquals(204, api.deleteById(11L).getStatusCodeValue());
		verify(service).deleteById(11L);
		verifyNoInteractions(rows);
	}

	private static void assertRefused(String setting, ResponseEntity<?> answer) {
		assertEquals(400, answer.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals("PAYMENT_METHODS_HEAD_OFFICE", body.get("code"));
		assertEquals(Collections.singletonMap("setting", setting), body.get("params"));
	}

	private static GeneralSetup row(Long id, String code) {
		GeneralSetup row = new GeneralSetup();
		row.setId(id);
		row.setCode(code);
		row.setValeur("1");
		return row;
	}
}
