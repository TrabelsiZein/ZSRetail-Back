package com.digithink.zsretail.store.holink.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.support.TransactionOperations;

import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.headoffice.model.HoVoucher;
import com.digithink.zsretail.headoffice.model.HoVoucherUse;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoVoucherUseRepository;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.HoVoucherUsesDownProvider;
import com.digithink.zsretail.headoffice.service.InMemoryDownTables;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.HeadOfficeCallResult;
import com.digithink.zsretail.store.holink.dto.PullAnswer;
import com.digithink.zsretail.store.holink.model.DownCursor;
import com.digithink.zsretail.store.holink.model.LinkRight;
import com.digithink.zsretail.store.holink.repository.DownCursorRepository;
import com.digithink.zsretail.store.holink.repository.LinkExchangeRepository;
import com.digithink.zsretail.store.holink.repository.LinkRightRepository;
import com.digithink.zsretail.store.holink.service.CopiesDownPuller;
import com.digithink.zsretail.store.holink.service.ForeignVouchers;
import com.digithink.zsretail.store.holink.service.HeadOfficeLinkStatus;
import com.digithink.zsretail.store.holink.service.LinkExchangeLog;
import com.digithink.zsretail.store.holink.service.VoucherUsesDownHandler;
import com.digithink.zsretail.store.model.ReturnVoucherUse;
import com.digithink.zsretail.store.repository.ReturnVoucherRepository;
import com.digithink.zsretail.store.repository.ReturnVoucherUseRepository;

/**
 * 3.7.0, exchange step 3, after the screen test (A1): the head office confirms a use of store D's voucher by store B,
 * and store D has it after one heartbeat, without a COPIES_DOWN run. The head office's side is real (CopiesDownFeed over
 * the tables in memory, HoVoucherUsesDownProvider; the change recorded as HoVoucherUseConfirmer records it, the
 * heartbeat's version as HeadOfficeHeartbeatAPI reads it); the store's too (HeartbeatJob, CopiesDownPuller,
 * VoucherUsesDownHandler); only the HTTP between them is a mock that calls the feed. The screen test's case: VOU-…-1 of
 * 23.800, 22.610 used at store B, and D's balance follows before an offline sale could take the whole 23.800.
 */
class VoucherUsesEarlyPullRoundTripTest {

	private static final String NUMBER = "VOU-202612-000001";

	private final List<HoVoucherUse> confirmed = new ArrayList<>();
	private final List<ReturnVoucherUse> storeUses = new ArrayList<>();
	private final Map<DataDomain, DownCursor> cursors = new EnumMap<>(DataDomain.class);
	private final Map<String, LinkRight> rights = new HashMap<>();

	private CopiesDownFeed feed;
	private Store storeB;
	private Store storeD;
	private HoVoucher registry;
	private ReturnVoucher voucher;
	private HeartbeatJob heartbeat;
	private int pulls;

	@BeforeEach
	void setUp() throws Exception {
		// the head office: the uses confirmed elsewhere, the provider, a real feed
		HoVoucherUseRepository uses = mock(HoVoucherUseRepository.class);
		when(uses.findConfirmedElsewhere(anyCollection(), anyLong())).thenAnswer(call -> confirmed.stream()
				.filter(use -> ((java.util.Collection<?>) call.getArgument(0)).contains(use.getId())
						&& !use.getStore().getId().equals(call.getArgument(1)))
				.collect(Collectors.toList()));
		when(uses.findAllConfirmedElsewhere()).thenAnswer(call -> confirmed.stream()
				.map(use -> new Object[] { use.getId(), use.getVoucher().getStore().getId() }).collect(Collectors.toList()));
		feed = new InMemoryDownTables().feed(Collections.singletonList(new HoVoucherUsesDownProvider(uses)));
		feed.initialise();
		storeB = store(5L, "STORE-B", "Store B");
		storeD = store(7L, "STORE-D", "Store D");
		registry = new HoVoucher();
		registry.setId(29L);
		registry.setStore(storeD);
		registry.setVoucherNumber(NUMBER);
		registry.setAmount(23.8);

		// store D: its voucher, the uses copied down, the cursors, the switch on
		voucher = new ReturnVoucher();
		voucher.setId(1L);
		voucher.setVoucherNumber(NUMBER);
		voucher.setVoucherAmount(23.8);
		voucher.setUsedAmount(0.0);
		voucher.setStatus(TransactionStatus.PENDING);
		ReturnVoucherRepository vouchers = mock(ReturnVoucherRepository.class);
		when(vouchers.lockByVoucherNumber(NUMBER)).thenAnswer(call -> Optional.of(voucher));
		when(vouchers.save(any(ReturnVoucher.class))).thenAnswer(call -> call.getArgument(0));
		ReturnVoucherUseRepository useRows = mock(ReturnVoucherUseRepository.class);
		when(useRows.existsByReturnVoucherIdAndStoreCodeAndSalesNumber(anyLong(), anyString(), anyString()))
				.thenAnswer(call -> storeUses.stream().anyMatch(use -> use.getStoreCode().equals(call.getArgument(1))
						&& use.getSalesNumber().equals(call.getArgument(2))));
		when(useRows.save(any(ReturnVoucherUse.class))).thenAnswer(call -> {
			storeUses.add(call.getArgument(0));
			return call.getArgument(0);
		});
		DownCursorRepository cursorRows = mock(DownCursorRepository.class);
		when(cursorRows.findByDomain(any(DataDomain.class)))
				.thenAnswer(call -> Optional.ofNullable(cursors.get(call.getArgument(0))));
		when(cursorRows.save(any(DownCursor.class))).thenAnswer(call -> {
			DownCursor saved = call.getArgument(0);
			cursors.put(saved.getDomain(), saved);
			return saved;
		});
		ForeignVouchers foreignVouchers = new ForeignVouchers(linkRights());
		VoucherUsesDownHandler handler = new VoucherUsesDownHandler(foreignVouchers, vouchers, useRows, cursorRows,
				TransactionOperations.withoutTransaction(), () -> LocalDateTime.of(2026, 12, 13, 18, 4, 37));

		// the HTTP between them: the heartbeat answered as HeadOfficeHeartbeatAPI does, the pull by the feed
		HeadOfficeClient client = mock(HeadOfficeClient.class);
		when(client.heartbeat()).thenAnswer(call -> HeadOfficeCallResult.online("2026-12-13T18:04:37.000+01:00")
				.withForeignVouchers(true)
				.withVoucherUsesVersion(feed.lastVersionForStore(DataDomain.VOUCHER_USES, storeD.getId())));
		when(client.pull(eq(DataDomain.VOUCHER_USES), any(), anyInt())).thenAnswer(call -> {
			pulls++;
			return PullAnswer.delivered(feed.pull(storeD, DataDomain.VOUCHER_USES.name(), call.getArgument(1),
					call.getArgument(2)));
		});
		LinkExchangeLog exchangeLog = new LinkExchangeLog(proxy(LinkExchangeRepository.class),
				TransactionOperations.withoutTransaction(), 30);
		CopiesDownPuller puller = new CopiesDownPuller(client, Collections.singletonList(handler), cursorRows, exchangeLog,
				TransactionOperations.withoutTransaction());
		heartbeat = new HeartbeatJob(client, new HeadOfficeLinkStatus(), exchangeLog, 180);
		provide("foreignVouchers", ForeignVouchers.class, foreignVouchers);
		provide("voucherUses", VoucherUsesDownHandler.class, handler);
		provide("copiesDown", CopiesDownPuller.class, puller);
	}

	@Test
	@DisplayName("B's use confirmed at the head office reaches D's balance at D's next heartbeat, then nothing more")
	void confirmedUseReachesTheIssuingStoreAtTheNextHeartbeat() {
		heartbeat.run();
		assertEquals(0, pulls, "nothing announced: no pull");
		assertNull(feed.lastVersionForStore(DataDomain.VOUCHER_USES, storeD.getId()));

		confirm(1L, "STORE-B261213019", 22.61); // as HoVoucherUseConfirmer: the use, then the change for the issuer
		heartbeat.run();

		assertEquals(1, pulls, "pulled at the heartbeat, no COPIES_DOWN run");
		assertEquals(1, storeUses.size());
		assertEquals("STORE-B", storeUses.get(0).getStoreCode());
		assertEquals(22.61, voucher.getUsedAmount(), 0.0005);
		assertEquals(22.61, voucher.getCheckedUsedAmount(), 0.0005, "never reported back to the head office");
		assertEquals(1.19, voucher.getVoucherAmount() - voucher.getUsedAmount(), 0.0005,
				"the balance an offline sale would use now");
		assertTrue(cursors.containsKey(DataDomain.VOUCHER_USES));

		heartbeat.run();
		assertEquals(1, pulls, "the cursor at the announced change: no pull");
		assertEquals(1, storeUses.size());
	}

	private void confirm(Long id, String salesNumber, double amount) {
		HoVoucherUse use = new HoVoucherUse();
		use.setId(id);
		use.setVoucher(registry);
		use.setStore(storeB);
		use.setSalesNumber(salesNumber);
		use.setAmount(amount);
		use.setStatus(HoVoucherUse.CONFIRMED);
		use.setHeldAt(LocalDateTime.of(2026, 12, 13, 18, 3, 22));
		use.setConfirmedAt(LocalDateTime.of(2026, 12, 13, 18, 4, 33));
		confirmed.add(use);
		feed.recordChange(DataDomain.VOUCHER_USES, "USE:" + id, StoreTargets.of(Collections.singleton(storeD.getId())));
	}

	private static Store store(Long id, String code, String name) {
		Store store = new Store();
		store.setId(id);
		store.setCode(code);
		store.setName(name);
		store.setActive(true);
		return store;
	}

	private LinkRightRepository linkRights() {
		LinkRightRepository repository = mock(LinkRightRepository.class);
		when(repository.findByCode(anyString())).thenAnswer(call -> Optional.ofNullable(rights.get(call.getArgument(0))));
		when(repository.save(any(LinkRight.class))).thenAnswer(call -> {
			LinkRight row = call.getArgument(0);
			rights.put(row.getCode(), row);
			return row;
		});
		return repository;
	}

	@SuppressWarnings("unchecked")
	private static <T> T proxy(Class<T> type) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type },
				(proxy, method, args) -> args == null ? null : args[0]);
	}

	private <T> void provide(String name, Class<T> type, T bean) throws Exception {
		Field field = HeartbeatJob.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(heartbeat, new StaticListableBeanFactory(Collections.singletonMap("s1", bean)).getBeanProvider(type));
	}
}
