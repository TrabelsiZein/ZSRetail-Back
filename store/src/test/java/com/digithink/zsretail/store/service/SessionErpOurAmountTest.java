package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.math.BigDecimal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.store.dto.SessionDashboardDTO;
import com.digithink.zsretail.store.erp.service.SessionExportService;

/**
 * 3.6.0, "already in the ERP with a different amount", a session: the screens show our receipts next to the ERP's
 * (SessionDashboardDTO.erpOurAmount), the sum of the payment lines the closing sends, read only for a session in
 * conflict (erpConflictAmount set); every other session reads nothing more.
 */
class SessionErpOurAmountTest {

	@Test
	@DisplayName("In conflict: our receipts from the export's own sum; not in conflict: nothing read, null")
	void onlyInConflict() throws Exception {
		SessionExportService exports = mock(SessionExportService.class);
		when(exports.closingPaymentsSum(any())).thenReturn(new BigDecimal("46.800"));
		SessionFiguresService figures = new SessionFiguresService();
		Field field = SessionFiguresService.class.getDeclaredField("sessionExportService");
		field.setAccessible(true);
		field.set(figures, exports);

		CashierSession ours = new CashierSession();
		SessionDashboardDTO plain = new SessionDashboardDTO();
		figures.addErpOurAmount(plain, ours);
		assertNull(plain.getErpOurAmount());
		verify(exports, never()).closingPaymentsSum(any());

		CashierSession conflict = new CashierSession();
		conflict.setErpConflictAmount(1048.5);
		SessionDashboardDTO dto = new SessionDashboardDTO();
		figures.addErpOurAmount(dto, conflict);
		assertEquals(Double.valueOf(46.8), dto.getErpOurAmount());
	}

	@Test
	@DisplayName("Without the export service (a test built by hand): nothing, no error")
	void withoutTheService() {
		CashierSession conflict = new CashierSession();
		conflict.setErpConflictAmount(1048.5);
		SessionDashboardDTO dto = new SessionDashboardDTO();
		new SessionFiguresService().addErpOurAmount(dto, conflict);
		assertNull(dto.getErpOurAmount());
	}
}
