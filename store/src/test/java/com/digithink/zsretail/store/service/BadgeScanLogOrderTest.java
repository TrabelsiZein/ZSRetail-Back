package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.digithink.zsretail.core.model.BadgeScanLog;
import com.digithink.zsretail.core.model.enumeration.GrantedBy;
import com.digithink.zsretail.core.repository.BadgeScanLogRepository;

/**
 * 3.6.0 (screen tests of 2026-12-04): the Badge scan history is read newest first. The page asked 10 rows with no
 * order and sorted them itself: its first page showed rows of 27 to 29/11 while rows of 04/12 existed. The order is the
 * server's now: timestamp descending, then id descending, on every page.
 */
class BadgeScanLogOrderTest {

	@Test
	@DisplayName("The history's pages are asked newest first: timestamp DESC, then id DESC; the page and its size as given")
	void newestFirst() throws Exception {
		List<Pageable> asked = new ArrayList<>();
		BadgeScanLogRepository repository = (BadgeScanLogRepository) Proxy.newProxyInstance(
				BadgeScanLogRepository.class.getClassLoader(), new Class<?>[] { BadgeScanLogRepository.class },
				(proxy, method, args) -> {
					if (!"findWithFilters".equals(method.getName())) {
						throw new UnsupportedOperationException(method.getName());
					}
					asked.add((Pageable) args[args.length - 1]);
					return new PageImpl<BadgeScanLog>(Collections.emptyList());
				});
		BadgeScanLogService service = new BadgeScanLogService();
		Field field = BadgeScanLogService.class.getDeclaredField("badgeScanLogRepository");
		field.setAccessible(true);
		field.set(service, repository);

		service.getScanHistoryPaginated(null, null, null, null, null, null, null, 0, 10);
		service.getScanHistoryPaginated("B-1", null, null, null, null, null, GrantedBy.BADGE, 3, 25);

		assertEquals(2, asked.size());
		assertEquals(0, asked.get(0).getPageNumber());
		assertEquals(10, asked.get(0).getPageSize());
		assertEquals(3, asked.get(1).getPageNumber());
		assertEquals(25, asked.get(1).getPageSize());
		for (Pageable pageable : asked) {
			Iterator<Sort.Order> orders = pageable.getSort().iterator();
			Sort.Order first = orders.next();
			assertEquals("timestamp", first.getProperty());
			assertEquals(Sort.Direction.DESC, first.getDirection());
			Sort.Order second = orders.next();
			assertEquals("id", second.getProperty());
			assertEquals(Sort.Direction.DESC, second.getDirection());
			assertEquals(false, orders.hasNext());
		}
		assertNotNull(BadgeScanLogService.NEWEST_FIRST);
	}
}
