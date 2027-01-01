package com.digithink.zsretail.store.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.utils.ExportLimit;
import com.digithink.zsretail.store.dto.TicketsExportDTO;
import com.digithink.zsretail.store.service.TicketsHistoryExport;

/**
 * 3.14.0, GET /sales-header/history/lines/export, the file "Tickets avec lignes" of a store: the page's right, the cost only
 * with the margins right, 50,000 rows at most and a coded refusal above.
 */
class TicketLinesExportAPITest {

	private final Set<String> rights = new HashSet<>();
	private final List<String> asked = new ArrayList<>();
	private final List<TicketsExportDTO.TicketLine> rows = Collections.singletonList(new TicketsExportDTO.TicketLine());
	private final SalesHeaderAPI api = new SalesHeaderAPI();
	private long total = 1;

	@BeforeEach
	void setUp() throws Exception {
		inject("currentUserProvider", new CurrentUserProvider() {
			@Override
			public boolean currentUserHasPermission(String permission) {
				return rights.contains(permission);
			}
		});
		inject("ticketsHistoryExport", new TicketsHistoryExport() {
			@Override
			public List<TicketsExportDTO.TicketLine> lines(Specification<SalesHeader> filters, boolean withCost, int max) {
				asked.add(withCost + " " + max);
				ExportLimit.check(total, max);
				return rows;
			}
		});
	}

	private void inject(String name, Object value) throws Exception {
		Field field = SalesHeaderAPI.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(api, value);
	}

	private ResponseEntity<?> get() {
		return api.exportTicketLines(Collections.singletonMap("status", "COMPLETED"));
	}

	@Test
	@DisplayName("Without the page's right: 403, nothing read")
	void right() {
		rights.add("read:admin-margins");
		ResponseEntity<?> answer = get();
		assertEquals(403, answer.getStatusCodeValue());
		assertEquals("RIGHT_MISSING", ((Map<?, ?>) answer.getBody()).get("code"));
		assertEquals(Collections.emptyList(), asked);
	}

	@Test
	@DisplayName("The cost is asked for, and said, only with the margins right; 50,000 rows")
	void cost() {
		rights.add("read:tickets-history");
		Map<?, ?> without = (Map<?, ?>) get().getBody();
		rights.add("read:admin-margins");
		Map<?, ?> with = (Map<?, ?>) get().getBody();
		assertEquals(Arrays.asList(false, true), Arrays.asList(without.get("withCost"), with.get("withCost")));
		assertSame(rows, with.get("rows"));
		assertEquals(Arrays.asList("false 50000", "true 50000"), asked);
	}

	@Test
	@DisplayName("Above the limit: 409 with its code and both numbers, no row")
	void limit() {
		rights.add("read:tickets-history");
		total = 50_001;
		ResponseEntity<?> answer = get();
		assertEquals(409, answer.getStatusCodeValue());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals("EXPORT_TOO_MANY_ROWS", body.get("code"));
		assertEquals("{total=50001, max=50000}", body.get("params").toString());
	}
}
