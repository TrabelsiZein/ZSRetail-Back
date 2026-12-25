package com.digithink.zsretail.headoffice.paymentmethod;

import static com.digithink.zsretail.headoffice.paymentmethod.HoPaymentBed.reason;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.GeneralSetupAPI;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.PaymentMethodService;

/**
 * 3.12.0, after the review: what a head office no longer lets through once its stores may hold the list (a method deleted then
 * created again, the rows of the four settings created or deleted), and the one order of its locks.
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
	@DisplayName("Before the first validation an added method is deleted; after it, never: it is switched off")
	void deleteLockedOnceValidated() {
		bed.method("WALLET", "Wallet", null, PaymentMethodBehaviour.AMOUNT);
		bed.method("DRAFT", "Brouillon", null, PaymentMethodBehaviour.AMOUNT);
		assertEquals(204, bed.api.deleteById(bed.sent("DRAFT").getId()).getStatusCodeValue());
		assertFalse(bed.methods.findByCode("DRAFT").isPresent());

		bed.lists.validate("Zein");
		String version = bed.lists.version();
		ResponseEntity<?> refused = bed.api.deleteById(bed.sent("WALLET").getId());
		assertEquals(409, refused.getStatusCodeValue());
		assertEquals("DELETE_LOCKED", reason(refused));
		assertTrue(bed.methods.findByCode("WALLET").isPresent(), "nothing deleted");
		assertEquals(version, bed.lists.version(), "nothing told to the stores");

		// The same code with another behaviour cannot come back: the code is taken, the behaviour locked
		PaymentMethod again = new PaymentMethod();
		again.setCode("WALLET");
		again.setName("Wallet");
		again.setBehaviour(PaymentMethodBehaviour.SCANNED_TICKETS);
		assertEquals("CODE_TAKEN", reason(bed.api.create(again)));
		assertEquals(PaymentMethodBehaviour.AMOUNT, bed.sent("WALLET").getBehaviour());

		PaymentMethod off = bed.sent("WALLET");
		off.setActive(false);
		assertEquals(200, bed.update(off).getStatusCodeValue());
		assertFalse(bed.sent("WALLET").getActive());
	}

	@Test
	@DisplayName("A fixed method keeps its own refusal: FIXED_TYPE, before and after the validation")
	void fixedMethodNeverDeleted() {
		assertEquals("FIXED_TYPE", reason(bed.api.deleteById(bed.sent("CLIENT_CHEQUE").getId())));
		bed.lists.validate("Zein");
		ResponseEntity<?> refused = bed.api.deleteById(bed.sent("CLIENT_CHEQUE").getId());
		assertEquals(409, refused.getStatusCodeValue());
		assertEquals("FIXED_TYPE", reason(refused));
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

	private int sequences() {
		return bed.jdbc.queryForObject("select count(*) from ho_down_sequence where domain = 'PAYMENT_METHODS'", Integer.class);
	}

}
