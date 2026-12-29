package com.digithink.zsretail.headoffice.seller;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.seller.model.HoSeller;
import com.digithink.zsretail.headoffice.seller.model.HoSellerChange;
import com.digithink.zsretail.headoffice.seller.model.HoSellerChange.Action;
import com.digithink.zsretail.headoffice.seller.repository.HoSellerChangeRepository;
import com.digithink.zsretail.headoffice.service.ChangeFilter;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0 (ZEN): the history of the head office's sellers, written in the transaction of the change; nothing when nothing changed. The
 * same answer as the payment methods' (HoPaymentMethodHistory).
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE_SELLERS)
public class HoSellerHistory {

	/** The stores of a seller of every store. */
	static final String EVERY_STORE = "ALL";

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final TypeReference<List<Map<String, String>>> CHANGES = new TypeReference<List<Map<String, String>>>() {
	};

	private final HoSellerChangeRepository rows;
	private final StoreRepository stores;

	public HoSellerHistory(HoSellerChangeRepository rows, StoreRepository stores) {
		this.rows = rows;
		this.stores = stores;
	}

	void validated(String user) {
		save(user, Action.VALIDATED, null, null, new ArrayList<>());
	}

	/** A seller as the history says him: code, name, cardNumber, stores. */
	Map<String, String> fields(HoSeller seller, StoreTargets chosen) {
		Map<String, String> fields = new LinkedHashMap<>();
		fields.put("code", seller.getCode());
		fields.put("name", seller.getName());
		fields.put("cardNumber", seller.getCardNumber());
		fields.put("stores", chosen.isAllStores() ? EVERY_STORE
				: stores.findAllById(chosen.getStoreIds()).stream().map(Store::getCode).sorted().collect(Collectors.joining(", ")));
		return fields;
	}

	/** Before or after null: he was created, or deleted. The same on both sides: nothing, unless he was switched on or off. */
	void changed(String user, Action action, Map<String, String> before, Map<String, String> after) {
		List<Map<String, String>> changes = new ArrayList<>();
		Map<String, String> seller = after == null ? before : after;
		for (String field : seller.keySet()) {
			String old = before == null ? null : before.get(field);
			String present = after == null ? null : after.get(field);
			if (!Objects.equals(old, present)) {
				Map<String, String> change = new LinkedHashMap<>();
				change.put("field", field);
				if (old != null) {
					change.put("old", old);
				}
				if (present != null) {
					change.put("new", present);
				}
				changes.add(change);
			}
		}
		if (!changes.isEmpty() || action == Action.SWITCHED_ON || action == Action.SWITCHED_OFF) {
			save(user, action, seller.get("code"), seller.get("name"), changes);
		}
	}

	private void save(String user, Action action, String code, String name, List<Map<String, String>> changes) {
		HoSellerChange row = new HoSellerChange();
		row.setChangedAt(LocalDateTime.now());
		row.setChangedBy(user == null ? "" : user);
		row.setAction(action);
		row.setSellerCode(code);
		row.setSellerName(name);
		try {
			row.setChanges(changes.isEmpty() ? null : MAPPER.writeValueAsString(changes));
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
		rows.save(row);
	}

	/** {total, page, size, rows: [{id, changedAt, changedBy, action, sellerCode, sellerName, changes}]}, the last first. */
	Map<String, Object> page(int page, int size) {
		return page(new ChangeFilter(), page, size);
	}

	/**
	 * The same, of the changes the filters keep (ChangeFilter: the period, the action, who did it, a part of the seller's code or name); `total` counts them. `people`: who appears in the whole history, for the filter's list.
	 */
	Map<String, Object> page(ChangeFilter filter, int page, int size) {
		Page<HoSellerChange> found = rows.findAll(filter.<HoSellerChange, Action>spec(Action.class, Collections.emptyMap(), "sellerCode", "sellerName"),
				ChangeFilter.page(page, size));
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("total", found.getTotalElements());
		answer.put("page", found.getNumber());
		answer.put("size", found.getSize());
		answer.put("rows", found.getContent().stream().map(HoSellerHistory::shown).collect(Collectors.toList()));
		answer.put("people", ChangeFilter.people(rows.people()));
		return answer;
	}

	private static Map<String, Object> shown(HoSellerChange row) {
		Map<String, Object> line = new LinkedHashMap<>();
		line.put("id", row.getId());
		line.put("changedAt", row.getChangedAt());
		line.put("changedBy", row.getChangedBy());
		line.put("action", row.getAction());
		line.put("sellerCode", row.getSellerCode());
		line.put("sellerName", row.getSellerName());
		try {
			line.put("changes", row.getChanges() == null ? new ArrayList<>() : MAPPER.readValue(row.getChanges(), CHANGES));
		} catch (JsonProcessingException e) {
			line.put("changes", new ArrayList<>());
		}
		return line;
	}
}
