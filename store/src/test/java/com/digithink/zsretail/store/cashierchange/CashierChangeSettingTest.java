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
	private final CashierChangeSetting setting = new CashierChangeSetting(
			(GeneralSetupRepository) java.lang.reflect.Proxy.newProxyInstance(GeneralSetupRepository.class.getClassLoader(),
					new Class<?>[] { GeneralSetupRepository.class }, (proxy, method, args) -> {
						if (!"findByCode".equals(method.getName()) || !AppConfigAPI.CASHIER_CHANGE.equals(args[0])) {
							throw new UnsupportedOperationException(method.getName());
						}
						if (row == null) {
							return Optional.empty();
						}
						GeneralSetup setup = new GeneralSetup();
						setup.setCode(AppConfigAPI.CASHIER_CHANGE);
						setup.setValeur(row);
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
	@DisplayName("Not a choice: refused, WITH_COUNT too until its step is built")
	void invalid() {
		store.drawerOwner = DrawerOwner.POS_MACHINE;
		for (String value : new String[] { "WITH_COUNT", "true", "", null }) {
			assertEquals("CASHIER_CHANGE_INVALID", refused(AppConfigAPI.CASHIER_CHANGE, value).getCode());
		}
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
