package com.digithink.zsretail.store.transfer.service;

import static com.digithink.zsretail.store.transfer.service.TransferReceptionServiceTest.refused;
import static com.digithink.zsretail.store.transfer.service.TransferTestBed.q;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;

import com.digithink.zsretail.store.transfer.TransferReceptionException;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionDTO;

/**
 * 3.6.0, Réception transfert, step B5: the history (GET /transfer-receptions), newest opened first, filtered by status
 * and by the day opened, a page at a time, read here only.
 */
class TransferReceptionHistoryTest {

	private static final LocalDate DAY1 = LocalDate.of(2026, 12, 1);
	private static final LocalDate DAY2 = LocalDate.of(2026, 12, 2);
	private static final LocalDate DAY3 = LocalDate.of(2026, 12, 3);

	private TransferTestBed bed;
	private TransferReceptionService service;
	private Long cancelled;
	private Long validated;
	private Long inProgress;

	@BeforeEach
	void history() {
		bed = new TransferTestBed();
		service = bed.service;
		bed.item("A1", "PCS", "111");
		bed.item("B2", "PCS", "222");
		bed.bc.add("TR-001", TransferTestBed.LOCATION).line(10000, "A1", "PCS", "3").line(20000, "B2", "PCS", "2");
		bed.bc.add("TR-002", TransferTestBed.LOCATION).line(10000, "B2", "PCS", "4");

		on(DAY1);
		cancelled = service.open("TR-001", "ali").getId();
		service.scan(cancelled, "111", "ali");
		service.cancel(cancelled, "ali");
		on(DAY2);
		validated = service.open("TR-001", "sami").getId();
		service.scan(validated, "111", "sami");
		service.scan(validated, "222", "sami");
		bed.validation.validate(validated, "sami");
		on(DAY3);
		inProgress = service.open("TR-002", "ali").getId();
		bed.session.clear();
	}

	@AfterEach
	void close() {
		bed.close();
	}

	@Test
	void everyReceptionNewestFirstWithItsTotals() {
		int calls = bed.bc.calls().size();
		int logged = bed.log.size();

		Page<TransferReceptionDTO> page = service.history(null, null, null, 0, 20);

		assertEquals(Arrays.asList(inProgress, validated, cancelled), ids(page));
		assertEquals(3, page.getTotalElements());
		TransferReceptionDTO ok = page.getContent().get(1);
		assertEquals("VALIDATED", ok.getStatus());
		assertEquals("RCPT-1", ok.getBcReceiptNo());
		assertEquals(DAY2, ok.getPostingDate());
		assertEquals("sami", ok.getValidatedBy());
		assertEquals(2, ok.getLineCount());
		assertEquals(0, q("5").compareTo(ok.getTotalInTransit()));
		assertEquals(0, q("2").compareTo(ok.getTotalCounted()));
		assertTrue(ok.getLines().isEmpty(), "no lines in the history");
		assertEquals(0, q("1").compareTo(page.getContent().get(2).getTotalCounted()), "a cancelled one keeps its count");
		assertEquals(0, page.getContent().get(0).getTotalCounted().signum());
		assertEquals(calls, bed.bc.calls().size(), "no BC call");
		assertEquals(logged, bed.log.size(), "nothing in the communications log");
	}

	@Test
	void filteredByStatus() {
		assertEquals(Arrays.asList(cancelled), ids(service.history("CANCELLED", null, null, 0, 20)));
		assertEquals(Arrays.asList(validated), ids(service.history(" validated ", null, null, 0, 20)), "any case");
		assertEquals(Arrays.asList(inProgress), ids(service.history("IN_PROGRESS", null, null, 0, 20)));
		assertTrue(service.history("TO_VERIFY", null, null, 0, 20).isEmpty());
		assertEquals(3, service.history("", null, null, 0, 20).getTotalElements(), "blank: every status");
	}

	@Test
	void filteredByTheDayOpenedBothIncluded() {
		assertEquals(Arrays.asList(validated, cancelled), ids(service.history(null, DAY1, DAY2, 0, 20)));
		assertEquals(Arrays.asList(validated), ids(service.history(null, DAY2, DAY2, 0, 20)));
		assertEquals(Arrays.asList(inProgress, validated), ids(service.history(null, DAY2, null, 0, 20)));
		assertEquals(Arrays.asList(cancelled), ids(service.history(null, null, DAY1, 0, 20)));
		assertEquals(Arrays.asList(validated), ids(service.history("VALIDATED", DAY1, DAY3, 0, 20)));
	}

	@Test
	void aPageAtATime() {
		Page<TransferReceptionDTO> first = service.history(null, null, null, 0, 2);
		assertEquals(Arrays.asList(inProgress, validated), ids(first));
		assertEquals(3, first.getTotalElements());
		assertEquals(2, first.getTotalPages());
		assertEquals(Arrays.asList(cancelled), ids(service.history(null, null, null, 1, 2)));
		assertEquals(100, service.history(null, null, null, 0, 5000).getSize(), "at most 100 a page");
		assertEquals(Arrays.asList(inProgress), ids(service.history(null, null, null, -3, 1)), "a page below 0: the first");
	}

	@Test
	void badFiltersAre400() {
		TransferReceptionException status = refused(() -> service.history("OPEN", null, null, 0, 20));
		assertEquals(HttpStatus.BAD_REQUEST, status.getStatus());
		assertEquals(TransferReceptionException.INVALID_FILTER, status.getCode());
		assertEquals("OPEN", status.getParams().get("status"));
		TransferReceptionException dates = refused(() -> service.history(null, DAY3, DAY1, 0, 20));
		assertEquals(TransferReceptionException.INVALID_FILTER, dates.getCode());
	}

	private void on(LocalDate day) {
		service.clock = Clock.fixed(day.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault());
	}

	private static List<Long> ids(Page<TransferReceptionDTO> page) {
		return page.getContent().stream().map(TransferReceptionDTO::getId).collect(Collectors.toList());
	}
}
