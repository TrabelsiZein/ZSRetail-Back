package com.digithink.zsretail.store.cashierchange;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.store.cashierchange.service.CashierChangeSetting;
import com.digithink.zsretail.store.cashierchange.service.CashierChangeSettingCheck;
import com.digithink.zsretail.store.posmachine.DrawerOwner;
import com.digithink.zsretail.store.posmachine.DrawerRuleException;
import com.digithink.zsretail.store.support.InMemoryRfid;

/**
 * 3.9.0, "passation de caisse": the General setup choice CASHIER_CHANGE: how it is read (OFF without a row, or while the
 * drawer belongs to the cashier), and its refusals: not a choice, the drawer not to the POS machine, a session open; and
 * the drawer not given back to the cashier while it is on.
 */
class CashierChangeSettingTest {

	private final InMemoryRfid store = new InMemoryRfid();
	/** The row's value; null: no row. */
	private String row;
	/** The same of CASHIER_CHANGE_COUNT. */
	private String countRow;
	private final CashierChangeSetting setting = new CashierChangeSetting(
			(GeneralSetupRepository) java.lang.reflect.Proxy.newProxyInstance(GeneralSetupRepository.class.getClassLoader(),
					new Class<?>[] { GeneralSetupRepository.class }, (proxy, method, args) -> {
						boolean count = AppConfigAPI.CASHIER_CHANGE_COUNT.equals(args[0]);
						if (!"findByCode".equals(method.getName())
								|| !count && !AppConfigAPI.CASHIER_CHANGE.equals(args[0])) {
							throw new UnsupportedOperationException(method.getName());
						}
						String value = count ? countRow : row;
						if (value == null) {
							return Optional.empty();
						}
						GeneralSetup setup = new GeneralSetup();
						setup.setCode((String) args[0]);
						setup.setValeur(value);
						return Optional.of(setup);
					}),
			store.drawer);
	private final CashierChangeSettingCheck check = new CashierChangeSettingCheck(setting, store.drawer,
			store.cashierSessionRepository);

	private DrawerRuleException refused(String code, String value) {
		return assertThrows(DrawerRuleException.class, () -> check.check(code, value));
	}

	@Test
	@DisplayName("Read: OFF without a row, blank or unknown; on only while the drawer belongs to the POS machine")
	void read() {
		store.drawerOwner = DrawerOwner.POS_MACHINE;
		for (String value : new String[] { null, "", "OFF", "yes" }) {
			row = value;
			assertEquals(CashierChangeMode.OFF, setting.mode(), String.valueOf(value));
		}
		row = " without_count ";
		assertEquals(CashierChangeMode.WITHOUT_COUNT, setting.mode());
		store.drawerOwner = DrawerOwner.CASHIER;
		assertEquals(CashierChangeMode.OFF, setting.mode(), "a row changed by hand");
	}

	@Test
	@DisplayName("Turned on and off with the drawer of the POS machine and no session open")
	void turnedOnAndOff() {
		store.drawerOwner = DrawerOwner.POS_MACHINE;
		store.session(1L, "amira", SessionStatus.CLOSED, null);
		assertDoesNotThrow(() -> check.check(AppConfigAPI.CASHIER_CHANGE, "WITHOUT_COUNT"));
		row = "WITHOUT_COUNT";
		assertDoesNotThrow(() -> check.check(AppConfigAPI.CASHIER_CHANGE, "OFF"));
	}

	@Test
	@DisplayName("The drawer belongs to the cashier: not turned on; OFF, the value it has, passes")
	void needsThePosMachine() {
		assertEquals("CASHIER_CHANGE_NEEDS_POS_MACHINE", refused(AppConfigAPI.CASHIER_CHANGE, "WITHOUT_COUNT").getCode());
		assertDoesNotThrow(() -> check.check(AppConfigAPI.CASHIER_CHANGE, "OFF"));
	}

	@Test
	@DisplayName("A session open: not changed either way, with the number of open sessions; the same value passes")
	void sessionOpen() {
		store.drawerOwner = DrawerOwner.POS_MACHINE;
		store.session(1L, "amira", SessionStatus.OPENED, null);
		DrawerRuleException on = refused(AppConfigAPI.CASHIER_CHANGE, "WITHOUT_COUNT");
		assertEquals("CASHIER_CHANGE_SESSIONS_OPEN", on.getCode());
		assertEquals(1L, on.getParams().get("count"));
		row = "WITHOUT_COUNT";
		assertEquals("CASHIER_CHANGE_SESSIONS_OPEN", refused(AppConfigAPI.CASHIER_CHANGE, "OFF").getCode());
		assertDoesNotThrow(() -> check.check(AppConfigAPI.CASHIER_CHANGE, "without_count"));
	}

	@Test
	@DisplayName("Not a choice: refused, WITH_COUNT too (the count is a setting of its own)")
	void invalid() {
		store.drawerOwner = DrawerOwner.POS_MACHINE;
		for (String value : new String[] { "WITH_COUNT", "true", "", null }) {
			assertEquals("CASHIER_CHANGE_INVALID", refused(AppConfigAPI.CASHIER_CHANGE, value).getCode());
		}
	}

	@Test
	@DisplayName("The count, read: NEVER without a row, blank or unknown, and whatever is written while the change is off")
	void countRead() {
		store.drawerOwner = DrawerOwner.POS_MACHINE;
		row = "WITHOUT_COUNT";
		for (String value : new String[] { null, "", "NEVER", "yes" }) {
			countRow = value;
			assertEquals(CashierChangeCount.NEVER, setting.count(), String.valueOf(value));
		}
		countRow = " mandatory ";
		assertEquals(CashierChangeCount.MANDATORY, setting.count());
		countRow = "OPTIONAL";
		assertEquals(CashierChangeCount.OPTIONAL, setting.count());
		row = "OFF";
		assertEquals(CashierChangeCount.NEVER, setting.count());
		row = "WITHOUT_COUNT";
		store.drawerOwner = DrawerOwner.CASHIER;
		assertEquals(CashierChangeCount.NEVER, setting.count(), "the change of cashier does not apply");
	}

	@Test
	@DisplayName("The count, written: one of the three choices, not while a session is open; the value it has passes; with the"
			+ " change of cashier off it may be written, and does nothing")
	void countWritten() {
		store.drawerOwner = DrawerOwner.POS_MACHINE;
		for (String value : new String[] { "WITH_COUNT", "true", "", null }) {
			assertEquals("CASHIER_CHANGE_COUNT_INVALID", refused(AppConfigAPI.CASHIER_CHANGE_COUNT, value).getCode());
		}
		for (String value : new String[] { "NEVER", "OPTIONAL", "mandatory" }) {
			assertDoesNotThrow(() -> check.check(AppConfigAPI.CASHIER_CHANGE_COUNT, value));
		}
		store.session(1L, "amira", SessionStatus.OPENED, null);
		DrawerRuleException open = refused(AppConfigAPI.CASHIER_CHANGE_COUNT, "OPTIONAL");
		assertEquals("CASHIER_CHANGE_COUNT_SESSIONS_OPEN", open.getCode());
		assertEquals(1L, open.getParams().get("count"));
		assertDoesNotThrow(() -> check.check(AppConfigAPI.CASHIER_CHANGE_COUNT, "NEVER"));
		countRow = "MANDATORY";
		assertEquals("CASHIER_CHANGE_COUNT_SESSIONS_OPEN", refused(AppConfigAPI.CASHIER_CHANGE_COUNT, "NEVER").getCode());
	}

	@Test
	@DisplayName("On: the drawer is not given back to the cashier; off, or the value it has: nothing said")
	void drawerOwner() {
		store.drawerOwner = DrawerOwner.POS_MACHINE;
		assertDoesNotThrow(() -> check.check(AppConfigAPI.CASH_DRAWER_OWNER, "CASHIER"), "off");
		row = "WITHOUT_COUNT";
		assertEquals("CASH_DRAWER_OWNER_CASHIER_CHANGE_ON", refused(AppConfigAPI.CASH_DRAWER_OWNER, " cashier ").getCode());
		assertDoesNotThrow(() -> check.check(AppConfigAPI.CASH_DRAWER_OWNER, "POS_MACHINE"));
		assertDoesNotThrow(() -> check.check("TILL_GRANT_MAX_MINUTES", "anything"));
	}
}
