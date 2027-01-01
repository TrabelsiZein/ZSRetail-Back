package com.digithink.zsretail.headoffice.paymentmethod;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.model.enumeration.DataOwner;
import com.digithink.zsretail.headoffice.model.Store;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.Getter;

/**
 * 3.12.0 (ZEN), after the review: the codes of the fixed payment methods (cash, card, cheque...) of the stores that follow the
 * head office. A store keeps its row of a fixed method and gives it the head office's code: the code it then sends to the ERP at
 * each closing. The head office's page says it before it happens and after: store, method, old code, new code.
 *
 * <p>A store that follows tells its codes in each heartbeat; the head office keeps them in ho_store.payment_method_codes with
 * the code each had before its last change ({@code {"now": {type: code}, "before": {type: {code, at}}}}). Nothing here refuses a
 * heartbeat or asks a store anything.
 */
public final class StorePaymentMethodCodes {

	private static final ObjectMapper MAPPER = new ObjectMapper();
	/** More than the fixed types there are: a heartbeat with more is cut. */
	private static final int MOST_CODES = 20;
	private static final int TYPE_LENGTH = 40;
	private static final int CODE_LENGTH = 255;

	private StorePaymentMethodCodes() {
	}

	/** The column's JSON. */
	static final class Stored {
		public Map<String, String> now = new LinkedHashMap<>();
		public Map<String, Before> before = new LinkedHashMap<>();
	}

	static final class Before {
		public String code;
		/** The head office's clock at the heartbeat that told another code. */
		public String at;
	}

	// ─── From a heartbeat ────────────────────────────────────────────

	/**
	 * The column after a heartbeat that told {@code told} (type to code). A heartbeat that tells none (a store that decides
	 * itself, an older one, a store that could not read them) keeps what was known. A code that differs from the one told before
	 * is remembered as the code "before", with the date.
	 */
	public static String merged(String stored, Map<String, String> told, LocalDateTime when) {
		if (told == null) {
			return stored;
		}
		Map<String, String> now = new LinkedHashMap<>();
		told.forEach((type, code) -> {
			if (type != null && code != null && type.length() <= TYPE_LENGTH && code.length() <= CODE_LENGTH
					&& now.size() < MOST_CODES) {
				now.put(type, code);
			}
		});
		Stored known = read(stored);
		if (stored != null && known.now.equals(now)) {
			return stored;
		}
		now.forEach((type, code) -> {
			String old = known.now.get(type);
			if (old != null && !old.equals(code)) {
				Before before = new Before();
				before.code = old;
				before.at = when == null ? null : when.withNano(0).toString();
				known.before.put(type, before);
			}
		});
		known.before.keySet().retainAll(now.keySet());
		known.now = now;
		String text = write(known);
		if (text.length() > Store.PAYMENT_METHOD_CODES_LENGTH) { // never with real codes: the present codes first
			known.before.clear();
			text = write(known);
		}
		return text.length() > Store.PAYMENT_METHOD_CODES_LENGTH ? null : text;
	}

	// ─── For the head office's page ──────────────────────────────────

	public enum State {
		/** The store's code is another one: its row takes the head office's code when it applies the list. */
		WILL_CHANGE,
		/** The store had another code: the list replaced it ({@code changedAt}: when the head office saw it). */
		CHANGED
	}

	/** One fixed method of one store whose code the head office's list replaces, or replaced. */
	@Getter
	public static final class Row {
		private final Long storeId;
		private final String store;
		private final String storeName;
		private final String type;
		/** The method's name at the head office. */
		private final String name;
		private final String storeCode;
		private final String headOfficeCode;
		private final State state;
		private final String changedAt;
		/** 3.14.0: false: the head office has the method switched off, so the store switches it off as well. */
		private final boolean active;

		private Row(Store store, PaymentMethodListDTO.Method method, String storeCode, State state, String changedAt) {
			this.storeId = store.getId();
			this.store = store.getCode();
			this.storeName = store.getName();
			this.type = method.getType();
			this.name = method.getName();
			this.storeCode = storeCode;
			this.headOfficeCode = method.getCode();
			this.state = state;
			this.changedAt = changedAt;
			this.active = method.isActive();
		}
	}

	/** What the page shows: the codes replaced, and the stores that follow but did not tell their codes yet. */
	@Getter
	public static final class View {
		private final List<Row> rows = new ArrayList<>();
		/** Codes of the stores that follow the head office and never told their codes (no heartbeat since they follow). */
		private final List<String> notTelling = new ArrayList<>();
	}

	/** Only the stores that follow the head office (their last heartbeat); the fixed methods of the head office's list. */
	public static View view(Collection<Store> stores, PaymentMethodListDTO list) {
		View view = new View();
		List<PaymentMethodListDTO.Method> fixed = list.getMethods().stream().filter(method -> method.getType() != null)
				.collect(Collectors.toList());
		stores.stream().filter(store -> DataOwner.HEAD_OFFICE.name().equals(store.getOwnerPaymentMethods()))
				.sorted(Comparator.comparing(Store::getCode, Comparator.nullsLast(Comparator.naturalOrder()))).forEach(store -> {
					if (store.getPaymentMethodCodes() == null) {
						view.notTelling.add(store.getCode());
						return;
					}
					Stored known = read(store.getPaymentMethodCodes());
					for (PaymentMethodListDTO.Method method : fixed) {
						String here = known.now.get(method.getType());
						Before before = known.before.get(method.getType());
						if (here == null) {
							continue; // the store has no row of this type: the list creates it, nothing is replaced
						}
						if (!here.equals(method.getCode())) {
							view.rows.add(new Row(store, method, here, State.WILL_CHANGE, null));
						} else if (before != null && before.code != null && !before.code.equals(here)) {
							view.rows.add(new Row(store, method, before.code, State.CHANGED, before.at));
						}
					}
				});
		return view;
	}

	private static Stored read(String text) {
		try {
			Stored stored = text == null ? new Stored() : MAPPER.readValue(text, Stored.class);
			stored.now = stored.now == null ? new LinkedHashMap<>() : stored.now;
			stored.before = stored.before == null ? new LinkedHashMap<>() : stored.before;
			return stored;
		} catch (JsonProcessingException e) {
			return new Stored();
		}
	}

	private static String write(Stored stored) {
		try {
			return MAPPER.writeValueAsString(stored);
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}
}
