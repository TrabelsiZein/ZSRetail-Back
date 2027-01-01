package com.digithink.zsretail.headoffice.paymentmethod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.headoffice.model.Store;

/**
 * 3.12.0, after the review: a store that follows keeps its fixed methods (cash, card, cheque...) and takes the head office's
 * codes, the ones it then sends to the ERP. The head office says it before and after: store, method, old code, new code.
 */
class StorePaymentMethodCodesTest {

	private static final LocalDateTime DAY = LocalDateTime.parse("2026-12-24T10:00:00");

	private static Map<String, String> codes(String... typeThenCode) {
		Map<String, String> codes = new LinkedHashMap<>();
		for (int i = 0; i < typeThenCode.length; i += 2) {
			codes.put(typeThenCode[i], typeThenCode[i + 1]);
		}
		return codes;
	}

	private static PaymentMethodListDTO list(String... typeCodeName) {
		PaymentMethodListDTO list = new PaymentMethodListDTO();
		list.setMethods(new ArrayList<>());
		for (int i = 0; i < typeCodeName.length; i += 3) {
			PaymentMethodListDTO.Method method = new PaymentMethodListDTO.Method();
			method.setType(typeCodeName[i]);
			method.setCode(typeCodeName[i + 1]);
			method.setName(typeCodeName[i + 2]);
			list.getMethods().add(method);
		}
		return list;
	}

	private static Store store(long id, String code, String owner, String told) {
		Store store = new Store();
		store.setId(id);
		store.setCode(code);
		store.setName("Magasin " + code);
		store.setOwnerPaymentMethods(owner);
		store.setPaymentMethodCodes(told);
		return store;
	}

	private static List<String> shown(StorePaymentMethodCodes.View view) {
		return view.getRows().stream().map(row -> row.getStore() + " " + row.getName() + " (" + row.getType() + "): "
				+ row.getStoreCode() + " -> " + row.getHeadOfficeCode() + " " + row.getState()
				+ (row.getChangedAt() == null ? "" : " " + row.getChangedAt())).collect(Collectors.toList());
	}

	@Test
	@DisplayName("What the heartbeats told is kept: the present codes, and for a code that changed the one before with the date")
	void merged() {
		String first = StorePaymentMethodCodes.merged(null, codes("CLIENT_ESPECES", "ESPECES", "CLIENT_TPE", "TPE"), DAY);
		assertEquals("{\"now\":{\"CLIENT_ESPECES\":\"ESPECES\",\"CLIENT_TPE\":\"TPE\"},\"before\":{}}", first);
		assertSame(first, StorePaymentMethodCodes.merged(first, codes("CLIENT_ESPECES", "ESPECES", "CLIENT_TPE", "TPE"),
				DAY.plusMinutes(3)), "the same codes: the column is not rewritten");
		assertSame(first, StorePaymentMethodCodes.merged(first, null, DAY.plusMinutes(3)),
				"a heartbeat that tells none (the store decides itself, or could not read them): kept");

		String renamed = StorePaymentMethodCodes.merged(first, codes("CLIENT_ESPECES", "CLIENT_ESPECES", "CLIENT_TPE", "TPE"),
				DAY.plusMinutes(6));
		assertEquals("{\"now\":{\"CLIENT_ESPECES\":\"CLIENT_ESPECES\",\"CLIENT_TPE\":\"TPE\"},"
				+ "\"before\":{\"CLIENT_ESPECES\":{\"code\":\"ESPECES\",\"at\":\"2026-12-24T10:06\"}}}", renamed);
		String again = StorePaymentMethodCodes.merged(renamed, codes("CLIENT_ESPECES", "ESP", "CLIENT_TPE", "TPE"), DAY.plusDays(1));
		assertTrue(again.contains("\"before\":{\"CLIENT_ESPECES\":{\"code\":\"CLIENT_ESPECES\",\"at\":\"2026-12-25T10:00\"}}"),
				"the last change only: " + again);
		String without = StorePaymentMethodCodes.merged(again, codes("CLIENT_TPE", "TPE"), DAY.plusDays(2));
		assertEquals("{\"now\":{\"CLIENT_TPE\":\"TPE\"},\"before\":{}}", without, "a type the store no longer has");

		assertEquals("{\"now\":{\"CLIENT_TPE\":\"TPE\"},\"before\":{}}",
				StorePaymentMethodCodes.merged("not json", codes("CLIENT_TPE", "TPE"), DAY), "an unreadable column: started again");
		Map<String, String> tooLong = codes("CLIENT_TPE", String.join("", Collections.nCopies(300, "x")), null, "A", "B", null);
		assertEquals("{\"now\":{},\"before\":{}}", StorePaymentMethodCodes.merged(null, tooLong, DAY),
				"a value that cannot be a code is left out, the heartbeat is never refused");
		Map<String, String> many = new LinkedHashMap<>();
		for (int i = 0; i < 20; i++) {
			many.put("TYPE_" + i, String.join("", Collections.nCopies(200, "c")));
		}
		assertNull(StorePaymentMethodCodes.merged(null, many, DAY), "longer than the column: not told");
	}

	@Test
	@DisplayName("The page: for each store that follows, the fixed methods whose code the list will replace, or replaced; a store that"
			+ " decides itself is not shown, a store that told nothing yet is named")
	void view() {
		PaymentMethodListDTO list = list("CLIENT_ESPECES", "CLIENT_ESPECES", "Espèces", "CLIENT_TPE", "CB", "Carte bancaire",
				"CLIENT_CHEQUE", "CLIENT_CHEQUE", "Chèque", null, "VIR", "Virement");
		String before = StorePaymentMethodCodes.merged(null,
				codes("CLIENT_ESPECES", "ESPECES", "CLIENT_TPE", "TPE", "CLIENT_CHEQUE", "CLIENT_CHEQUE"), DAY);
		String after = StorePaymentMethodCodes.merged(before,
				codes("CLIENT_ESPECES", "CLIENT_ESPECES", "CLIENT_TPE", "CB", "CLIENT_CHEQUE", "CLIENT_CHEQUE"), DAY.plusMinutes(3));
		StorePaymentMethodCodes.View view = StorePaymentMethodCodes.view(Arrays.asList(
				store(2, "S2", "HEAD_OFFICE", after), store(1, "S1", "HEAD_OFFICE", before),
				store(3, "S3", "LOCAL", before), // decides itself: nothing of it changes
				store(4, "S4", "HEAD_OFFICE", null), // follows, no heartbeat with its codes yet
				store(5, "S5", null, null), // older than 3.12.0
				store(6, "S6", "HEAD_OFFICE", StorePaymentMethodCodes.merged(null, codes("CLIENT_ESPECES", "CLIENT_ESPECES"), DAY))),
				list);
		assertEquals(Arrays.asList(
				"S1 Espèces (CLIENT_ESPECES): ESPECES -> CLIENT_ESPECES WILL_CHANGE",
				"S1 Carte bancaire (CLIENT_TPE): TPE -> CB WILL_CHANGE",
				"S2 Espèces (CLIENT_ESPECES): ESPECES -> CLIENT_ESPECES CHANGED 2026-12-24T10:03",
				"S2 Carte bancaire (CLIENT_TPE): TPE -> CB CHANGED 2026-12-24T10:03"), shown(view));
		assertEquals(Collections.singletonList("S4"), view.getNotTelling());
		assertEquals("Magasin S1", view.getRows().get(0).getStoreName());
		assertEquals(Long.valueOf(1), view.getRows().get(0).getStoreId());

		list.getMethods().get(0).setActive(true);
		list.getMethods().get(1).setActive(false);
		assertEquals(Arrays.asList(true, false), StorePaymentMethodCodes.view(Collections.singletonList(store(1, "S1", "HEAD_OFFICE", before)),
				list).getRows().stream().map(StorePaymentMethodCodes.Row::isActive).collect(Collectors.toList()), "3.14.0: switched on or off here");

		// the head office renames its card again: the store that had it will change again
		list.getMethods().get(1).setCode("CARTE");
		assertEquals(Arrays.asList(
				"S1 Espèces (CLIENT_ESPECES): ESPECES -> CLIENT_ESPECES WILL_CHANGE",
				"S1 Carte bancaire (CLIENT_TPE): TPE -> CARTE WILL_CHANGE",
				"S2 Espèces (CLIENT_ESPECES): ESPECES -> CLIENT_ESPECES CHANGED 2026-12-24T10:03",
				"S2 Carte bancaire (CLIENT_TPE): CB -> CARTE WILL_CHANGE"),
				shown(StorePaymentMethodCodes.view(Arrays.asList(store(1, "S1", "HEAD_OFFICE", before),
						store(2, "S2", "HEAD_OFFICE", after)), list)));
	}
}
