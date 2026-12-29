package com.digithink.zsretail.headoffice.paymentmethod;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Method;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Ticket;
import com.digithink.zsretail.headoffice.paymentmethod.model.HoPaymentMethodChange;
import com.digithink.zsretail.headoffice.paymentmethod.model.HoPaymentMethodChange.Action;
import com.digithink.zsretail.headoffice.paymentmethod.repository.HoPaymentMethodChangeRepository;
import com.digithink.zsretail.headoffice.service.ChangeFilter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0 (ZEN): the history of the head office's payment methods. The list before a change is compared with the list after it, in
 * the same transaction: whatever the call was, what changed is written, and nothing when nothing did.
 */
@Service
@ConditionalOnInstallation(Installation.PAYMENT_METHOD)
public class HoPaymentMethodHistory {


	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final TypeReference<Map<String, Object>> FIELDS = new TypeReference<Map<String, Object>>() {
	};
	private static final TypeReference<List<Map<String, String>>> CHANGES = new TypeReference<List<Map<String, String>>>() {
	};

	private final HoPaymentMethodChangeRepository rows;

	public HoPaymentMethodHistory(HoPaymentMethodChangeRepository rows) {
		this.rows = rows;
	}

	// ─── Written ─────────────────────────────────────────────────────

	void validated(String user) {
		save(user, Action.VALIDATED, null, null, null);
	}

	void setting(String user, String code, String before, String after) {
		if (!Objects.equals(before, after)) {
			List<Map<String, String>> changes = new ArrayList<>();
			add(changes, "value", before, after);
			save(user, Action.SETTING_CHANGED, null, code, changes);
		}
	}

	/** The methods and their accepted tickets; {@code renamed}: old code to new code. The settings: {@link #setting}. */
	void compared(String user, PaymentMethodListDTO before, PaymentMethodListDTO after, Map<String, String> renamed) {
		Map<String, Method> old = byKey(before.getMethods(), method -> renamed.getOrDefault(method.getCode(), method.getCode()));
		for (Method method : after.getMethods()) {
			Method was = old.remove(method.getCode());
			row(user, method, null, was == null ? null : fields(was), fields(method), Action.METHOD_CREATED, Action.METHOD_CHANGED);
			Map<String, Ticket> oldTickets = byKey(was == null ? new ArrayList<>() : was.getTickets(), HoPaymentMethodHistory::key);
			for (Ticket ticket : method.getTickets()) {
				Ticket wasTicket = oldTickets.remove(key(ticket));
				row(user, method, ticket.getTicketCode(), wasTicket == null ? null : fields(wasTicket), fields(ticket),
						Action.TICKET_CREATED, Action.TICKET_CHANGED);
			}
			oldTickets.values().forEach(ticket -> row(user, method, ticket.getTicketCode(), fields(ticket), null,
					Action.TICKET_DELETED, Action.TICKET_DELETED));
		}
		old.values().forEach(method -> row(user, method, null, fields(method), null, Action.METHOD_DELETED, Action.METHOD_DELETED));
	}

	private static <T> Map<String, T> byKey(List<T> values, Function<T, String> key) {
		return values.stream().collect(Collectors.toMap(key, value -> value, (a, b) -> a, LinkedHashMap::new));
	}

	private static String key(Ticket ticket) {
		return ticket.getTicketCode() + "|" + ticket.getLayout().getBarcodeLength();
	}

	private void row(String user, Method method, String subject, Map<String, String> before, Map<String, String> after,
			Action whenNew, Action otherwise) {
		List<Map<String, String>> changes = new ArrayList<>();
		for (String field : (after == null ? before : after).keySet()) {
			add(changes, field, before == null ? null : before.get(field), after == null ? null : after.get(field));
		}
		if (!changes.isEmpty()) {
			save(user, before == null ? whenNew : otherwise, method, subject, changes);
		}
	}

	private static void add(List<Map<String, String>> changes, String field, String before, String after) {
		if (Objects.equals(before, after)) {
			return;
		}
		Map<String, String> change = new LinkedHashMap<>();
		change.put("field", field);
		if (before != null) {
			change.put("old", before);
		}
		if (after != null) {
			change.put("new", after);
		}
		changes.add(change);
	}

	/** The fields by their name in the API, as texts; the layout's own fields beside the others; not the tickets. */
	private static Map<String, String> fields(Object from) {
		Map<String, String> fields = new TreeMap<>();
		MAPPER.convertValue(from, FIELDS).forEach((name, value) -> {
			if (value instanceof Map) {
				((Map<?, ?>) value).forEach((key, part) -> fields.put(name + "." + key, text(part)));
			} else if (!(value instanceof List)) {
				fields.put(name, text(value));
			}
		});
		return fields;
	}

	private static String text(Object value) {
		return value == null || "".equals(value) ? null : String.valueOf(value);
	}

	private void save(String user, Action action, Method method, String subject, List<Map<String, String>> changes) {
		HoPaymentMethodChange row = new HoPaymentMethodChange();
		row.setChangedAt(LocalDateTime.now());
		row.setChangedBy(user);
		row.setAction(action);
		if (method != null) {
			row.setMethodCode(method.getCode());
			row.setMethodName(method.getName());
		}
		row.setSubject(subject);
		try {
			row.setChanges(changes == null ? null : MAPPER.writeValueAsString(changes));
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
		rows.save(row);
	}

	// ─── Read ────────────────────────────────────────────────────────

	/** {total, page, size, rows: [{id, changedAt, changedBy, action, methodCode, methodName, subject, changes}]}, the last first. */
	Map<String, Object> page(int page, int size) {
		return page(new ChangeFilter(), page, size);
	}

	/**
	 * The same, of the changes the filters keep (ChangeFilter: the period, the action, who did it, a part of the method's code or name, or of the subject (a ticket's code, a setting)); `total` counts them. `people`: who appears in the whole history, for the filter's list.
	 */
	Map<String, Object> page(ChangeFilter filter, int page, int size) {
		Page<HoPaymentMethodChange> found = rows.findAll(filter.<HoPaymentMethodChange, Action>spec(Action.class, Collections.emptyMap(), "methodCode", "methodName", "subject"),
				ChangeFilter.page(page, size));
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("total", found.getTotalElements());
		answer.put("page", found.getNumber());
		answer.put("size", found.getSize());
		answer.put("rows", found.getContent().stream().map(HoPaymentMethodHistory::shown).collect(Collectors.toList()));
		answer.put("people", ChangeFilter.people(rows.people()));
		return answer;
	}

	private static Map<String, Object> shown(HoPaymentMethodChange row) {
		Map<String, Object> line = new LinkedHashMap<>();
		line.put("id", row.getId());
		line.put("changedAt", row.getChangedAt());
		line.put("changedBy", row.getChangedBy());
		line.put("action", row.getAction());
		line.put("methodCode", row.getMethodCode());
		line.put("methodName", row.getMethodName());
		line.put("subject", row.getSubject());
		try {
			line.put("changes", row.getChanges() == null ? new ArrayList<>() : MAPPER.readValue(row.getChanges(), CHANGES));
		} catch (JsonProcessingException e) {
			line.put("changes", new ArrayList<>());
		}
		return line;
	}
}
