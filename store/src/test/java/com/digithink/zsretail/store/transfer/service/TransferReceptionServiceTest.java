package com.digithink.zsretail.store.transfer.service;

import static com.digithink.zsretail.store.transfer.service.TransferTestBed.q;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpStatus;

import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.erp.api.ErpStoreLocationMissingException;
import com.digithink.zsretail.erp.api.ErpSyncWarningException;
import com.digithink.zsretail.store.transfer.TransferReceptionException;
import com.digithink.zsretail.store.transfer.dto.TransferInTransitDTO;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionCountDTO;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionDTO;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionLineDTO;
import com.digithink.zsretail.store.transfer.model.TransferReceptionLine;
import com.digithink.zsretail.store.transfer.model.TransferReceptionStatus;

/**
 * 3.6.0, Réception transfert, step B3: the transfers in transit, a reception opened, counted by scan (+1 only), a line
 * reset, a reception cancelled; over the real repositories (H2) and a fake Business Central behind the real
 * communications log (TransferTestBed, FakeBc).
 */
class TransferReceptionServiceTest {

	private TransferTestBed bed;
	private TransferReceptionService service;

	@BeforeEach
	void transfer() {
		bed = new TransferTestBed();
		service = bed.service;
		bed.item("A1", "PCS", "111");
		bed.item("B2", "PCS", "222");
		bed.item("C3", "PCS", "333");
		bed.item("D4", "PCS", "444");
		bed.item("E5", "PCS", "555");
		bed.item("G7", "pcs ", null);
		bed.variantItem("V1-RED", "V1", "RED", "777");
		bed.bc.add("TR-001", TransferTestBed.LOCATION)
				.line(10000, "A1", "PCS", "3")
				.line(20000, "B2", "PCS", "1")
				.line(30000, "A1", "PCS", "2") // the same item on a second line
				.line(40000, "C3", "CRT", "2") // another unit than the item's
				.line(50000, "ABSENT", "PCS", "4") // no local item
				.line(60000, "E5", "PCS", "2.5") // not whole
				.line(70000, "F6", "PCS", "0") // nothing in transit: not copied
				.line(80000, "G7", "PCS", "1") // the item's unit written otherwise
				.line(90000, "V1", "RED", "PCS", "2"); // a variant (NAV item number + variant)
		bed.bc.add("TR-OTHER", "TUNIS").line(10000, "A1", "PCS", "5");
	}

	@AfterEach
	void close() {
		bed.close();
	}

	// --- the transfers, open ----------------------------------------------------------------------------------------

	@Test
	void transfersInTransitAreThisStoresReadQuicklyAndLogged() {
		List<TransferInTransitDTO> transfers = service.transfersInTransit();

		assertEquals(1, transfers.size(), "TR-OTHER goes to another store");
		TransferInTransitDTO transfer = transfers.get(0);
		assertEquals("TR-001", transfer.getNumber());
		assertEquals("CENTRAL", transfer.getTransferFromCode());
		assertEquals("Dépôt central", transfer.getTransferFromName());
		assertNull(transfer.getOpenReceptionId());
		assertEquals(1, bed.logged(ErpSyncOperation.READ_TRANSFERS), "every BC call is in the communications log");
		assertTrue(bed.bc.quick.get(0), "a read someone waits for: the quick timeouts");

		Long id = service.open("TR-001", "ali").getId();
		transfer = service.transfersInTransit().get(0);
		assertEquals(id, transfer.getOpenReceptionId());
		assertEquals("IN_PROGRESS", transfer.getOpenReceptionStatus());
	}

	@Test
	void openCopiesTheLinesInTransitAtZero() {
		TransferReceptionDTO reception = service.open(" TR-001 ", "ali");

		assertEquals("TR-001", reception.getTransferNo());
		assertEquals("IN_PROGRESS", reception.getStatus());
		assertEquals(TransferTestBed.LOCATION, reception.getTransferToCode());
		assertEquals("ali", reception.getCreatedBy());
		assertNull(reception.getPostingDate(), "the posting date is the validation's");
		List<Integer> lineNos = reception.getLines().stream().map(TransferReceptionLineDTO::getLineNo)
				.collect(Collectors.toList());
		assertEquals(java.util.Arrays.asList(10000, 20000, 30000, 40000, 50000, 60000, 80000, 90000), lineNos,
				"line 70000 has nothing in transit");
		for (TransferReceptionLineDTO line : reception.getLines()) {
			assertEquals(0, line.getQtyCounted().signum(), "every line starts at 0");
		}
		assertEquals(0, q("17.5").compareTo(reception.getTotalInTransit()));
		assertEquals(TransferReceptionLineDTO.SCANNABLE, line(reception, 10000).getState());
		assertEquals(TransferReceptionLineDTO.UNIT_NOT_SCANNABLE, line(reception, 40000).getState());
		assertEquals(TransferReceptionLineDTO.ABSENT_ITEM, line(reception, 50000).getState());
		assertNull(line(reception, 50000).getItemId());
		assertEquals(TransferReceptionLineDTO.UNIT_NOT_SCANNABLE, line(reception, 60000).getState());
		assertEquals(TransferReceptionLineDTO.SCANNABLE, line(reception, 80000).getState(), "pcs and PCS: one unit");
		assertEquals("V1-RED", line(reception, 90000).getItemCode(), "a variant by NAV item number and variant");
		assertEquals("line-TR-001-10000", bed.lines.findById(line(reception, 10000).getId()).get().getBcLineId());
		assertEquals("guid-TR-001", bed.receptions.findById(reception.getId()).get().getBcTransferId());
		assertEquals(1, bed.logged(ErpSyncOperation.READ_TRANSFERS));
		assertTrue(bed.bc.quick.get(0));
	}

	@Test
	void aSecondOpenOfTheTransferIs409() {
		Long id = service.open("TR-001", "ali").getId();

		TransferReceptionException refusal = refused(() -> service.open("TR-001", "sami"));

		assertEquals(HttpStatus.CONFLICT, refusal.getStatus());
		assertEquals(TransferReceptionException.RECEPTION_ALREADY_OPEN, refusal.getCode());
		assertEquals(id, refusal.getParams().get("id"));
		assertEquals(1, bed.receptions.count());
	}

	@Test
	void aSecondOpenWhileToVerifyIs409Too() {
		Long id = service.open("TR-001", "ali").getId();
		toVerify(id);

		assertEquals(TransferReceptionException.RECEPTION_ALREADY_OPEN, refused(() -> service.open("TR-001", "sami")).getCode());
	}

	@Test
	void openRefusals() {
		assertEquals(TransferReceptionException.TRANSFER_NUMBER_REQUIRED, refused(() -> service.open(" ", "ali")).getCode());
		TransferReceptionException unknown = refused(() -> service.open("TR-404", "ali"));
		assertEquals(HttpStatus.NOT_FOUND, unknown.getStatus());
		assertEquals(TransferReceptionException.TRANSFER_NOT_FOUND, unknown.getCode());
		assertEquals(TransferReceptionException.TRANSFER_NOT_FOUND,
				refused(() -> service.open("TR-OTHER", "ali")).getCode(), "another store's transfer");

		bed.bc.readFailure = new IllegalStateException("I/O error on GET: Connect timed out");
		TransferReceptionException unreachable = refused(() -> service.open("TR-001", "ali"));
		assertEquals(HttpStatus.SERVICE_UNAVAILABLE, unreachable.getStatus());
		assertEquals(TransferReceptionException.ERP_UNREACHABLE, unreachable.getCode());
		assertEquals(0, bed.receptions.count(), "nothing opened");
		assertTrue(bed.logged(ErpSyncOperation.READ_TRANSFERS) >= 3, "the failed read is logged too");
	}

	@Test
	void theStoreLocationNotSetIsItsOwnRefusalNotUnreachable() {
		bed.bc.readFailure = new ErpStoreLocationMissingException(
				"zen: no transfer read or received: DEFAULT_LOCATION is not configured");

		TransferReceptionException list = refused(() -> service.transfersInTransit());
		assertEquals(HttpStatus.CONFLICT, list.getStatus());
		assertEquals(TransferReceptionException.ERP_LOCATION_NOT_SET, list.getCode());
		assertEquals("zen: no transfer read or received: DEFAULT_LOCATION is not configured",
				list.getParams().get("detail"));

		TransferReceptionException open = refused(() -> service.open("TR-001", "ali"));
		assertEquals(TransferReceptionException.ERP_LOCATION_NOT_SET, open.getCode());
		assertEquals(0, bed.receptions.count(), "nothing opened");

		bed.bc.readFailure = new ErpSyncWarningException("another warning");
		assertEquals(TransferReceptionException.ERP_UNREACHABLE, refused(() -> service.transfersInTransit()).getCode(),
				"another warning: as before");
	}

	// --- scan -------------------------------------------------------------------------------------------------------

	@Test
	void aScanCountsOne() {
		Long id = service.open("TR-001", "ali").getId();

		TransferReceptionCountDTO answer = service.scan(id, " 111 ", "sami");

		TransferReceptionLineDTO line = answer.getLine();
		assertEquals(10000, line.getLineNo());
		assertEquals(0, BigDecimal.ONE.compareTo(line.getQtyCounted()));
		assertEquals("A1", line.getItemCode());
		assertEquals(TransferReceptionLineDTO.SCANNABLE, line.getState());
		assertEquals(id, answer.getId());
		assertEquals("IN_PROGRESS", answer.getStatus());
		assertEquals(0, BigDecimal.ONE.compareTo(answer.getTotalCounted()));
		assertEquals(service.get(id).getLineCount(), answer.getLineCount());
		assertEquals(0, service.get(id).getTotalInTransit().compareTo(answer.getTotalInTransit()));
		TransferReceptionLine row = bed.lines.findById(line.getId()).get();
		assertEquals("sami", row.getUpdatedBy());
		assertEquals(1, bed.logged(ErpSyncOperation.READ_TRANSFERS), "a scan calls no ERP");
	}

	@Test
	void anItemCodeScansWithoutABarcode() {
		Long id = service.open("TR-001", "ali").getId();

		assertEquals(80000, service.scan(id, "G7", "ali").getLine().getLineNo());
		assertEquals(0, BigDecimal.ONE.compareTo(line(service.get(id), 80000).getQtyCounted()));
		assertEquals(90000, service.scan(id, "777", "ali").getLine().getLineNo());
		assertEquals(0, BigDecimal.ONE.compareTo(line(service.get(id), 90000).getQtyCounted()));
	}

	@Test
	void refusedScansCarryTheirCode() {
		Long id = service.open("TR-001", "ali").getId();

		assertScanRefused(id, "999", TransferReceptionException.BARCODE_UNKNOWN);
		assertScanRefused(id, "", TransferReceptionException.BARCODE_UNKNOWN);
		assertScanRefused(id, null, TransferReceptionException.BARCODE_UNKNOWN);
		assertScanRefused(id, "444", TransferReceptionException.ITEM_NOT_ON_TRANSFER);
		assertScanRefused(id, "333", TransferReceptionException.UNIT_NOT_SCANNABLE);
		assertScanRefused(id, "555", TransferReceptionException.UNIT_NOT_SCANNABLE);
		service.scan(id, "222", "ali");
		assertScanRefused(id, "222", TransferReceptionException.LINE_FULL);

		TransferReceptionDTO reception = service.get(id);
		assertEquals(0, BigDecimal.ONE.compareTo(reception.getTotalCounted()), "only the one accepted scan counted");
		assertEquals(HttpStatus.BAD_REQUEST, refused(() -> service.scan(id, "999", "ali")).getStatus());
		assertEquals("999", refused(() -> service.scan(id, "999", "ali")).getParams().get("code"));
	}

	@Test
	void anAbsentItemStaysAtZero() {
		Long id = service.open("TR-001", "ali").getId();

		// BC's item number is no local item, barcode or code: it cannot be scanned (no BC barcode lookup in v1)
		assertScanRefused(id, "ABSENT", TransferReceptionException.BARCODE_UNKNOWN);
		TransferReceptionLineDTO line = line(service.get(id), 50000);
		assertEquals(TransferReceptionLineDTO.ABSENT_ITEM, line.getState());
		assertEquals(0, line.getQtyCounted().signum());
	}

	@Test
	void aLineInAnotherUnitStaysAtZero() {
		Long id = service.open("TR-001", "ali").getId();

		TransferReceptionException refusal = refused(() -> service.scan(id, "333", "ali"));
		assertEquals(TransferReceptionException.UNIT_NOT_SCANNABLE, refusal.getCode());
		assertEquals("CRT", refusal.getParams().get("unit"));
		assertEquals("PCS", refusal.getParams().get("itemUnit"));
		assertEquals(0, line(service.get(id), 40000).getQtyCounted().signum());
	}

	@Test
	void twoLinesOfOneItemFillInLineOrder() {
		Long id = service.open("TR-001", "ali").getId();
		Long first = line(service.get(id), 10000).getId();
		Long second = line(service.get(id), 30000).getId();

		List<Long> counted = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			counted.add(service.scan(id, "111", "ali").getLine().getId());
		}

		assertEquals(java.util.Arrays.asList(first, first, first, second, second), counted);
		assertScanRefused(id, "111", TransferReceptionException.LINE_FULL);
		TransferReceptionDTO reception = service.get(id);
		assertEquals(0, q("3").compareTo(line(reception, 10000).getQtyCounted()));
		assertTrue(line(reception, 10000).isFull());
		assertEquals(0, q("2").compareTo(line(reception, 30000).getQtyCounted()));

		// the first line reset: the next scan fills it again before anything else
		service.reset(id, first, "ali");
		assertEquals(first, service.scan(id, "111", "ali").getLine().getId());
	}

	@Test
	void concurrentScansNeverCountPastTheQuantityInTransit() throws Exception {
		Long id = service.open("TR-001", "ali").getId();
		int users = 4;
		int scansEach = 4; // 16 scans for 5 pieces (lines 10000 and 30000)
		List<TransferTestBed> others = new ArrayList<>();
		for (int i = 0; i < users; i++) {
			others.add(bed.second());
		}
		ExecutorService pool = Executors.newFixedThreadPool(users);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<int[]>> results = new ArrayList<>();
			for (TransferTestBed other : others) {
				results.add(pool.submit((Callable<int[]>) () -> {
					start.await();
					int ok = 0;
					int full = 0;
					for (int i = 0; i < scansEach; i++) {
						try {
							other.service.scan(id, "111", "user-" + Thread.currentThread().getId());
							ok++;
						} catch (TransferReceptionException refusal) {
							assertEquals(TransferReceptionException.LINE_FULL, refusal.getCode());
							full++;
						}
					}
					return new int[] { ok, full };
				}));
			}
			start.countDown();
			int ok = 0;
			int full = 0;
			for (Future<int[]> result : results) {
				int[] counts = result.get(60, TimeUnit.SECONDS);
				ok += counts[0];
				full += counts[1];
			}
			assertEquals(5, ok, "exactly the pieces in transit counted");
			assertEquals(users * scansEach - 5, full);
		} finally {
			pool.shutdownNow();
			others.forEach(TransferTestBed::close);
		}
		bed.session.clear(); // this session read the lines before the others counted (a request reads them anew)
		TransferReceptionDTO reception = service.get(id);
		assertEquals(0, q("3").compareTo(line(reception, 10000).getQtyCounted()));
		assertEquals(0, q("2").compareTo(line(reception, 30000).getQtyCounted()));
	}

	@Test
	void aScanReadsNoQuantity() throws Exception {
		// the scan's body has the code only; the service takes no quantity: one scan, one piece
		assertEquals(java.util.Collections.singletonList("code"),
				java.util.Arrays.stream(com.digithink.zsretail.store.transfer.controller.TransferReceptionAPI.ScanRequest.class
						.getDeclaredFields()).filter(f -> !f.isSynthetic()).map(java.lang.reflect.Field::getName)
						.collect(Collectors.toList()));
		for (java.lang.reflect.Method method : TransferReceptionService.class.getDeclaredMethods()) {
			if (java.lang.reflect.Modifier.isPublic(method.getModifiers())) {
				for (Class<?> type : method.getParameterTypes()) {
					assertFalse(BigDecimal.class.equals(type) || Number.class.isAssignableFrom(type) && !Long.class.equals(type),
							method.getName() + " takes a quantity");
				}
			}
		}
	}

	@Test
	void aScanAndAResetReadTheirLineOnlyNotTheWholeReception() {
		FakeBc.Transfer big = bed.bc.add("TR-BIG", TransferTestBed.LOCATION);
		big.line(10000, "B2", "PCS", "5");
		for (int i = 2; i <= 200; i++) {
			big.line(i * 10000, "X" + i, "PCS", "5"); // 199 other lines (items absent here)
		}
		Long id = service.open("TR-BIG", "ali").getId();
		org.hibernate.stat.Statistics stats = bed.session.getSessionFactory().getStatistics();
		String lineEntity = TransferReceptionLine.class.getName();
		String itemEntity = com.digithink.zsretail.core.model.Item.class.getName();
		bed.session.clear(); // every read from the database, none from the session
		stats.clear();
		service.get(id);
		assertTrue(stats.getEntityStatistics(lineEntity).getLoadCount() >= 200, "the counting works: GET /{id} reads them all");

		bed.session.clear(); // every read from the database, none from the session
		stats.clear();
		TransferReceptionCountDTO scanned = service.scan(id, "222", "ali");
		long linesRead = stats.getEntityStatistics(lineEntity).getLoadCount();
		long itemsRead = stats.getEntityStatistics(itemEntity).getLoadCount();
		assertEquals(10000, scanned.getLine().getLineNo());
		assertEquals(200, scanned.getLineCount());
		assertEquals(0, q("1000").compareTo(scanned.getTotalInTransit()));
		assertEquals(0, BigDecimal.ONE.compareTo(scanned.getTotalCounted()));
		assertTrue(linesRead <= 2, "the item's line and the same read again, not the 200: " + linesRead);
		assertTrue(itemsRead <= 1, "the scanned item only: " + itemsRead);

		bed.session.clear(); // every read from the database, none from the session
		stats.clear();
		TransferReceptionCountDTO reset = service.reset(id, scanned.getLine().getId(), "ali");
		assertTrue(stats.getEntityStatistics(lineEntity).getLoadCount() <= 2,
				"the line only: " + stats.getEntityStatistics(lineEntity).getLoadCount());
		assertTrue(stats.getEntityStatistics(itemEntity).getLoadCount() <= 1, "its item only");
		assertEquals(0, reset.getTotalCounted().signum());
		assertEquals(0, reset.getLine().getQtyCounted().signum());
	}

	// --- reset, cancel, the reception not open ----------------------------------------------------------------------

	@Test
	void aResetPutsTheLineBackToZero() {
		Long id = service.open("TR-001", "ali").getId();
		service.scan(id, "111", "ali");
		service.scan(id, "111", "ali");
		Long lineId = line(service.get(id), 10000).getId();

		TransferReceptionCountDTO answer = service.reset(id, lineId, "sami");

		assertEquals(lineId, answer.getLine().getId());
		assertEquals(0, answer.getLine().getQtyCounted().signum());
		assertEquals("A1", answer.getLine().getItemCode());
		assertEquals(0, answer.getTotalCounted().signum(), "the totals of now");
		assertEquals(0, line(service.get(id), 10000).getQtyCounted().signum());
		assertEquals("sami", bed.lines.findById(lineId).get().getUpdatedBy());
		TransferReceptionException notOurs = refused(() -> service.reset(id, 999_999L, "ali"));
		assertEquals(HttpStatus.NOT_FOUND, notOurs.getStatus());
		assertEquals(TransferReceptionException.LINE_NOT_FOUND, notOurs.getCode());
	}

	@Test
	void aLineOfAnotherReceptionIsNotFound() {
		Long id = service.open("TR-001", "ali").getId();
		Long lineId = line(service.get(id), 10000).getId();
		service.cancel(id, "ali");
		Long other = service.open("TR-001", "ali").getId();

		assertEquals(TransferReceptionException.LINE_NOT_FOUND, refused(() -> service.reset(other, lineId, "ali")).getCode());
	}

	@Test
	void cancelFreesTheTransferAndKeepsTheReception() {
		Long id = service.open("TR-001", "ali").getId();
		service.scan(id, "111", "ali");
		int callsBefore = bed.bc.calls().size();

		TransferReceptionDTO cancelled = service.cancel(id, "sami");

		assertEquals("CANCELLED", cancelled.getStatus());
		assertEquals(callsBefore, bed.bc.calls().size(), "nothing sent to BC");
		assertNull(service.transfersInTransit().get(0).getOpenReceptionId());
		Long again = service.open("TR-001", "ali").getId();
		assertNotEquals(id, again);
		assertEquals(TransferReceptionStatus.CANCELLED, bed.receptions.findById(id).get().getStatus(), "kept");
		assertEquals(0, BigDecimal.ONE.compareTo(service.get(id).getTotalCounted()), "with its counts");
		assertEquals(2, bed.receptions.count());

		TransferReceptionException twice = refused(() -> service.cancel(id, "ali"));
		assertEquals(TransferReceptionException.RECEPTION_NOT_OPEN, twice.getCode());
		assertEquals("CANCELLED", twice.getParams().get("status"));
		assertEquals(TransferReceptionException.RECEPTION_NOT_OPEN, refused(() -> service.scan(id, "111", "ali")).getCode());
		Long lineId = line(service.get(id), 10000).getId();
		assertEquals(TransferReceptionException.RECEPTION_NOT_OPEN, refused(() -> service.reset(id, lineId, "ali")).getCode());
		assertEquals(0, BigDecimal.ONE.compareTo(service.get(id).getTotalCounted()), "unchanged");
	}

	@Test
	void aReceptionToVerifyTakesNoScanNoResetNoCancel() {
		Long id = service.open("TR-001", "ali").getId();
		service.scan(id, "111", "ali");
		Long lineId = line(service.get(id), 10000).getId();
		toVerify(id);

		for (Executable call : new Executable[] { () -> service.scan(id, "111", "ali"),
				() -> service.reset(id, lineId, "ali"), () -> service.cancel(id, "ali") }) {
			TransferReceptionException refusal = assertThrows(TransferReceptionException.class, call);
			assertEquals(HttpStatus.CONFLICT, refusal.getStatus());
			assertEquals(TransferReceptionException.TO_VERIFY, refusal.getCode());
		}
		assertEquals(0, BigDecimal.ONE.compareTo(service.get(id).getTotalCounted()));
	}

	@Test
	void anUnknownReceptionIsNotFound() {
		TransferReceptionException refusal = refused(() -> service.get(42L));
		assertEquals(HttpStatus.NOT_FOUND, refusal.getStatus());
		assertEquals(TransferReceptionException.RECEPTION_NOT_FOUND, refusal.getCode());
		assertEquals(TransferReceptionException.RECEPTION_NOT_FOUND, refused(() -> service.scan(42L, "111", "ali")).getCode());
	}

	@Test
	void theBodyOfARefusal() {
		TransferReceptionException refusal = refused(() -> service.open("TR-404", "ali"));
		assertEquals(TransferReceptionException.TRANSFER_NOT_FOUND, refusal.body().get("code"));
		assertNotNull(refusal.body().get("error"));
		assertEquals("TR-404", ((java.util.Map<?, ?>) refusal.body().get("params")).get("transferNo"));
	}

	// --- helpers ----------------------------------------------------------------------------------------------------

	private void toVerify(Long id) {
		assertEquals(1, (int) bed.tx(() -> bed.receptions.changeStatus(id, TransferReceptionStatus.IN_PROGRESS,
				TransferReceptionStatus.TO_VERIFY, "test", LocalDateTime.now())));
	}

	private void assertScanRefused(Long id, String code, String expected) {
		TransferReceptionException refusal = refused(() -> service.scan(id, code, "ali"));
		assertEquals(expected, refusal.getCode(), "scan of " + code);
		assertEquals(HttpStatus.BAD_REQUEST, refusal.getStatus());
	}

	static TransferReceptionException refused(Executable call) {
		return assertThrows(TransferReceptionException.class, call);
	}

	static TransferReceptionLineDTO line(TransferReceptionDTO reception, int lineNo) {
		return reception.getLines().stream().filter(line -> line.getLineNo() == lineNo).findFirst()
				.orElseThrow(() -> new AssertionError("no line " + lineNo));
	}
}
