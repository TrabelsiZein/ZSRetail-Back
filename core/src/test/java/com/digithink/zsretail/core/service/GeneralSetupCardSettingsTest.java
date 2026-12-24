package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.exception.CodedRefusal;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupChangeLogRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;

/**
 * 3.12.0, after the review: General setup's save of the four settings of the payment methods' cards: stored without the spaces
 * around the value on every installation, and the listeners told before anything is written.
 */
class GeneralSetupCardSettingsTest {

	private final GeneralSetupRepository rows = mock(GeneralSetupRepository.class);
	private final GeneralSetupChangeListener listener = mock(GeneralSetupChangeListener.class);
	private final GeneralSetupService service = new GeneralSetupService();

	@BeforeEach
	void setUp() {
		ReflectionTestUtils.setField(service, "generalSetupRepository", rows);
		ReflectionTestUtils.setField(service, "generalSetupChangeLogRepository", mock(GeneralSetupChangeLogRepository.class));
		ReflectionTestUtils.setField(service, "currentUserProvider", mock(CurrentUserProvider.class));
		ReflectionTestUtils.setField(service, "changeListeners", Collections.singletonList(listener));
		when(rows.save(any())).thenAnswer(call -> call.getArgument(0));
	}

	@Test
	@DisplayName("The four settings are stored without the spaces around their value; another setting as it was sent")
	void storedWithoutSpaces() throws Exception {
		assertEquals(4, PaymentMethodService.settingCodes().size());
		long id = 0;
		for (String code : PaymentMethodService.settingCodes()) {
			row(++id, code, "1");
			assertEquals("60", service.updateFromAdmin(id, sent(" 60 "), null).getValeur(), code);
			verify(listener).changed(code, "1", "60");
		}
		row(9L, "TICKET_FOOTER", "x");
		assertEquals(" Merci ", service.updateFromAdmin(9L, sent(" Merci "), null).getValeur());
	}

	@Test
	@DisplayName("A store that follows its head office: the value it has is accepted with spaces and stored without; another is refused")
	void followingStore() throws Exception {
		ReflectionTestUtils.setField(service, "valueChecks", Collections.singletonList(new PaymentMethodSettingsCheck(rows)));
		GeneralSetup check = row(1L, "ENABLE_CASH_DISCREPANCY_CHECK", "true");
		assertEquals("true", service.updateFromAdmin(1L, sent("true "), null).getValeur());
		assertEquals("true", check.getValeur(), "never \"true \", which the closing reads as false");
		verify(listener, never()).changed(any(), any(), any());

		GeneralSetup days = row(2L, "RETURN_VOUCHER_VALIDITY_DAYS", "60");
		assertEquals("60", service.updateFromAdmin(2L, sent(" 60"), null).getValeur());
		IllegalStateException refused = assertThrows(IllegalStateException.class,
				() -> service.updateFromAdmin(2L, sent("90 "), null));
		assertEquals("PAYMENT_METHODS_HEAD_OFFICE", ((CodedRefusal) refused).getCode());
		assertEquals("60", days.getValeur());
	}

	@Test
	@DisplayName("The listeners are told the row before it is written (a head office locks its list there), also when the value is the same")
	void toldBeforeTheWrite() throws Exception {
		row(1L, "PLAFOND_ESPECE", "3000");
		service.updateFromAdmin(1L, sent("5000"), null);
		InOrder order = inOrder(listener, rows);
		order.verify(listener).changing("PLAFOND_ESPECE");
		order.verify(rows).save(any());
		order.verify(listener).changed("PLAFOND_ESPECE", "3000", "5000");

		service.updateFromAdmin(1L, sent("5000"), null);
		verify(listener, org.mockito.Mockito.times(2)).changing("PLAFOND_ESPECE");
		verify(listener, org.mockito.Mockito.times(1)).changed(any(), any(), any());
	}

	private GeneralSetup row(Long id, String code, String value) {
		GeneralSetup row = new GeneralSetup();
		row.setId(id);
		row.setCode(code);
		row.setValeur(value);
		when(rows.findById(id)).thenReturn(Optional.of(row));
		when(rows.findByCode(code)).thenReturn(Optional.of(row));
		return row;
	}

	private static GeneralSetup sent(String value) {
		GeneralSetup sent = new GeneralSetup();
		sent.setValeur(value);
		return sent;
	}
}
