package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;

/** 3.12.0: General setup on a store whose payment methods are the head office's. */
class PaymentMethodSettingsCheckTest {

	private static final String[] COPIED = { "PLAFOND_ESPECE", "AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE",
			"ENABLE_CASH_DISCREPANCY_CHECK", "RETURN_VOUCHER_VALIDITY_DAYS" };

	@Test
	@DisplayName("The four settings of the cards refused with their code; the value they have and any other setting accepted")
	void check() {
		assertEquals(new java.util.HashSet<>(java.util.Arrays.asList(COPIED)),
				new java.util.HashSet<>(PaymentMethodService.settingCodes()));
		GeneralSetupRepository settings = mock(GeneralSetupRepository.class);
		GeneralSetup row = new GeneralSetup();
		row.setValeur("300");
		when(settings.findByCode(anyString())).thenReturn(Optional.of(row));
		PaymentMethodSettingsCheck check = new PaymentMethodSettingsCheck(settings);
		for (String code : COPIED) {
			IllegalStateException refused = assertThrows(IllegalStateException.class, () -> check.check(code, "500"));
			assertEquals("PAYMENT_METHODS_HEAD_OFFICE", ((CodedRefusal) refused).getCode());
			assertEquals(code, ((CodedRefusal) refused).getParams().get("setting"));
			assertDoesNotThrow(() -> check.check(code, " 300 "));
		}
		assertDoesNotThrow(() -> check.check("DEFAULT_LOCATION", "X"));
		assertEquals(Installation.PAYMENT_METHODS_FROM_HEAD_OFFICE,
				PaymentMethodSettingsCheck.class.getAnnotation(ConditionalOnInstallation.class).value());
	}
}
