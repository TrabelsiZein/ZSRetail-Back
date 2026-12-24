package com.digithink.zsretail.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.repository.GeneralSetupChangeLogRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;

/**
 * 2.2.1, step 5: one tax stamp rule for both sides (TaxStampRule): ENABLE_TAX_STAMP reads as on with true in any case
 * or 1, AND the TAX_STAMP item exists. GET /config sends it as taxStampActive (AppConfigAPITest), the sale adds its line
 * by the same reading.
 */
public class TaxStampRuleTest {

	/** The rule over a database holding ENABLE_TAX_STAMP = value (null: no row) and, or not, the TAX_STAMP item. */
	public static TaxStampRule rule(String value, boolean itemExists) throws Exception {
		GeneralSetupRepository setup = mock(GeneralSetupRepository.class);
		GeneralSetup row = null;
		if (value != null) {
			row = new GeneralSetup();
			row.setCode(TaxStampRule.SETTING);
			row.setValeur(value);
		}
		when(setup.findByCode(TaxStampRule.SETTING)).thenReturn(Optional.ofNullable(row));
		ItemRepository items = mock(ItemRepository.class);
		Item stamp = new Item();
		stamp.setItemCode(TaxStampRule.ITEM_CODE);
		when(items.findByItemCode(TaxStampRule.ITEM_CODE)).thenReturn(itemExists ? Optional.of(stamp) : Optional.empty());
		TaxStampRule rule = new TaxStampRule();
		inject(rule, "generalSetupRepository", setup);
		inject(rule, "itemRepository", items);
		return rule;
	}

	@Test
	@DisplayName("A store with the normal value: true (what the General Setup screen writes) and the item is active, false is not; as in 2.2.0")
	void normalStoreUnchanged() throws Exception {
		assertTrue(rule("true", true).active());
		assertEquals(TaxStampRule.ITEM_CODE, rule("true", true).activeItem().get().getItemCode());
		assertFalse(rule("false", true).active());
		assertFalse(rule(null, true).active(), "no row: off, as in 2.2.0");
	}

	@Test
	@DisplayName("true, TRUE, True and 1 (spaces around ignored) read as on; anything else as off")
	void readings() throws Exception {
		for (String on : Arrays.asList("true", "TRUE", "True", "1", " true ", " 1")) {
			assertTrue(TaxStampRule.settingOn(on), on);
			assertTrue(rule(on, true).active(), on);
		}
		for (String off : Arrays.asList("false", "FALSE", "0", "", "yes", "on", "2", "01")) {
			assertFalse(TaxStampRule.settingOn(off), off);
			assertFalse(rule(off, true).active(), off);
		}
		assertFalse(TaxStampRule.settingOn(null));
	}

	@Test
	@DisplayName("Setting on but no TAX_STAMP item: not active (the server never adds the line, so the till must not either)")
	void itemMissing() throws Exception {
		assertFalse(rule("true", false).active());
		assertFalse(rule("1", false).active());
	}

	@Test
	@DisplayName("3.12.0: the amount from memory: read once, then no query; a setting saved by an administrator is seen at once")
	void amountInMemory() throws Exception {
		TaxStampRule rule = rule("true", true);
		GeneralSetupRepository setup = (GeneralSetupRepository) read(rule, "generalSetupRepository");
		GeneralSetup amount = new GeneralSetup();
		amount.setCode(TaxStampRule.AMOUNT_SETTING);
		amount.setValeur("1000");
		when(setup.findByCode(TaxStampRule.AMOUNT_SETTING)).thenReturn(Optional.of(amount));
		assertEquals(1.0, rule.amount());
		clearInvocations(setup, read(rule, "itemRepository"));
		assertEquals(1.0, rule.amount());
		assertEquals(1.0, rule.amount());
		verifyNoInteractions(setup, read(rule, "itemRepository"));

		rule.changed(TaxStampRule.AMOUNT_SETTING, "1000", "600");
		assertEquals(0.6, rule.amount());
		rule.changed("ANOTHER_SETTING", "true", "false");
		assertEquals(0.6, rule.amount());
		rule.changed(TaxStampRule.SETTING, "true", "false");
		assertEquals(0.0, rule.amount());
		rule.changed(TaxStampRule.SETTING, "false", "1");
		assertEquals(0.6, rule.amount());
	}

	@Test
	@DisplayName("3.12.0: 0 when the stamp is off or has no item; GET /config says again whether it is on; 100 millimes by default")
	void amountOffAndDefault() throws Exception {
		assertEquals(0.0, rule("false", true).amount());
		assertEquals(0.0, rule("true", false).amount());
		TaxStampRule rule = rule("true", true); // no row for the amount
		assertEquals(0.1, rule.amount());
		GeneralSetup off = new GeneralSetup();
		off.setValeur("false");
		when(((GeneralSetupRepository) read(rule, "generalSetupRepository")).findByCode(TaxStampRule.SETTING))
				.thenReturn(Optional.of(off)); // changed by hand in the database
		assertFalse(rule.active());
		assertEquals(0.0, rule.amount());
		for (String unreadable : Arrays.asList("", "  ", "abc", "1.5")) {
			assertEquals(0.1, TaxStampRule.amountOf(unreadable), unreadable);
		}
		assertEquals(0.1, TaxStampRule.amountOf(null));
		assertEquals(1.0, TaxStampRule.amountOf(" 1000 "));
	}

	@Test
	@DisplayName("3.12.0: saved on the General setup page (GeneralSetupService.updateFromAdmin), the switch and the amount are used at once, no restart")
	void changedOnTheGeneralSetupPage() throws Exception {
		TaxStampRule rule = rule("true", true);
		GeneralSetupRepository setup = (GeneralSetupRepository) read(rule, "generalSetupRepository");
		GeneralSetup active = setup.findByCode(TaxStampRule.SETTING).get();
		active.setId(1L);
		GeneralSetup amount = new GeneralSetup();
		amount.setId(2L);
		amount.setCode(TaxStampRule.AMOUNT_SETTING);
		amount.setValeur("1000");
		when(setup.findByCode(TaxStampRule.AMOUNT_SETTING)).thenReturn(Optional.of(amount));
		when(setup.findById(1L)).thenReturn(Optional.of(active));
		when(setup.findById(2L)).thenReturn(Optional.of(amount));
		when(setup.save(any(GeneralSetup.class))).thenAnswer(call -> call.getArgument(0));
		GeneralSetupService page = new GeneralSetupService();
		ReflectionTestUtils.setField(page, "generalSetupRepository", setup);
		ReflectionTestUtils.setField(page, "generalSetupChangeLogRepository", mock(GeneralSetupChangeLogRepository.class));
		ReflectionTestUtils.setField(page, "currentUserProvider", mock(CurrentUserProvider.class));
		ReflectionTestUtils.setField(page, "changeListeners", Arrays.asList(rule)); // as Spring gives it: every GeneralSetupChangeListener
		assertEquals(1.0, rule.amount());
		page.updateFromAdmin(2L, value("600"), null);
		assertEquals(0.6, rule.amount());
		page.updateFromAdmin(1L, value("false"), null);
		assertEquals(0.0, rule.amount());
		page.updateFromAdmin(2L, value("1000"), null);
		page.updateFromAdmin(1L, value("true"), null);
		assertEquals(1.0, rule.amount());
	}

	private static GeneralSetup value(String value) {
		GeneralSetup sent = new GeneralSetup();
		sent.setValeur(value);
		return sent;
	}

	private static Object read(TaxStampRule rule, String fieldName) throws Exception {
		Field field = TaxStampRule.class.getDeclaredField(fieldName);
		field.setAccessible(true);
		return field.get(rule);
	}

	private static void inject(Object target, String fieldName, Object value) throws Exception {
		Field field = TaxStampRule.class.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
