package com.digithink.zsretail.headoffice.paymentmethod;

import static com.digithink.zsretail.headoffice.paymentmethod.HoPaymentBed.reason;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.util.ReflectionUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.controller.GeneralSetupAPI;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.PaymentMethodService;

/**
 * 3.12.0, after the review: what a head office no longer lets through (the rows of the four settings created or deleted), and the
 * one order of its locks.
 */
class HoPaymentMethodLocksTest {

	private HoPaymentBed bed;

	@BeforeEach
	void setUp() {
		bed = new HoPaymentBed("ho_payment_locks").usual();
	}

	@AfterEach
	void tearDown() {
		bed.close();
	}

	@Test
	@DisplayName("POST and DELETE /general-setup: the rows of the four settings are not created, written over nor deleted; no version, no history")
	void settingRowsRefused() throws Exception {
		bed.lists.validate("Zein");
		String version = bed.lists.version();
		int history = history();
		GeneralSetupAPI api = new GeneralSetupAPI();
		set(api, "service", bed.context.getBean(GeneralSetupService.class));
		set(api, "paymentMethodSettings", bed.context.getBean(HoPaymentMethods.class));
		assertEquals(4, PaymentMethodService.settingCodes().size());
		for (String code : PaymentMethodService.settingCodes()) {
			GeneralSetup stored = bed.settings.findByCode(code).get();
			assertRefused(code, api.create(row(null, code, "1")));
			assertRefused(code, api.create(row(stored.getId(), "ANOTHER_CODE", "1")));
			assertRefused(code, api.deleteById(stored.getId()));
			assertEquals(stored.getValeur(), bed.settings.findByCode(code).get().getValeur());
		}
		assertEquals(version, bed.lists.version());
		assertEquals(history, history());
		assertFalse(bed.settings.findByCode("ANOTHER_CODE").isPresent());

		// Any other row as before
		ResponseEntity<?> created = api.create(row(null, "ANOTHER_CODE", "1"));
		assertEquals(201, created.getStatusCodeValue());
		assertEquals(204, api.deleteById(bed.settings.findByCode("ANOTHER_CODE").get().getId()).getStatusCodeValue());
	}

	@Test
	@DisplayName("A setting of the cards saved by General setup: the list's lock is taken before the row is written; another setting takes none")
	void settingSaveLocksFirst() {
		HoPaymentMethods methods = bed.context.getBean(HoPaymentMethods.class);
		TransactionTemplate transaction = new TransactionTemplate(bed.context.getBean(PlatformTransactionManager.class));
		assertEquals(0, sequences(), "no change of the list yet: no sequence row");
		transaction.executeWithoutResult(status -> methods.changing("DEFAULT_LOCATION"));
		assertEquals(0, sequences());
		transaction.executeWithoutResult(status -> methods.changing("PLAFOND_ESPECE"));
		assertEquals(1, sequences(), "the row every change of the list locks first");
	}

	@Test
	@DisplayName("A setting of the cards saved with spaces around its value: stored without them, one version")
	void settingStoredWithoutSpaces() throws Exception {
		bed.lists.validate("Zein");
		GeneralSetup sent = new GeneralSetup();
		sent.setValeur(" true ");
		GeneralSetupService service = bed.context.getBean(GeneralSetupService.class);
		String before = bed.lists.version();
		service.updateFromAdmin(bed.settings.findByCode("ENABLE_CASH_DISCREPANCY_CHECK").get().getId(), sent, null);
		assertEquals("true", bed.settings.findByCode("ENABLE_CASH_DISCREPANCY_CHECK").get().getValeur());
		String after = bed.lists.version();
		assertFalse(before.equals(after));
		sent.setValeur("true   ");
		service.updateFromAdmin(bed.settings.findByCode("ENABLE_CASH_DISCREPANCY_CHECK").get().getId(), sent, null);
		assertEquals(after, bed.lists.version(), "the same value: nothing told to the stores");
	}

	/** Not ReflectionTestUtils: it writes the value in a debug text, and the text of a transactional bean is not made on Java 21. */
	private static void set(Object target, String name, Object value) {
		java.lang.reflect.Field field = ReflectionUtils.findField(target.getClass(), name);
		ReflectionUtils.makeAccessible(field);
		ReflectionUtils.setField(field, target, value);
	}

	private int sequences() {
		return bed.jdbc.queryForObject("select count(*) from ho_down_sequence where domain = 'PAYMENT_METHODS'", Integer.class);
	}

	private int history() {
		return bed.jdbc.queryForObject("select count(*) from ho_payment_method_change", Integer.class);
	}

	private static void assertRefused(String setting, ResponseEntity<?> answer) {
		assertEquals(400, answer.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals("PAYMENT_METHODS_SETTING_ROW", body.get("code"));
		assertEquals(Collections.singletonMap("setting", setting), body.get("params"));
	}

	private static GeneralSetup row(Long id, String code, String value) {
		GeneralSetup row = new GeneralSetup();
		row.setId(id);
		row.setCode(code);
		row.setValeur(value);
		row.setConfigType(ConfigType.STRING);
		return row;
	}
}
