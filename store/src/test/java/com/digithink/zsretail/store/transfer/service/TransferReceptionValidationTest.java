package com.digithink.zsretail.store.transfer.service;

import static com.digithink.zsretail.store.transfer.service.TransferReceptionServiceTest.line;
import static com.digithink.zsretail.store.transfer.service.TransferReceptionServiceTest.refused;
import static com.digithink.zsretail.store.transfer.service.TransferTestBed.q;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;
import com.digithink.zsretail.erp.api.ErpStoreLocationMissingException;
import com.digithink.zsretail.erp.api.dto.ErpTransferOrderDTO;
import com.digithink.zsretail.store.transfer.TransferReceptionException;
import com.digithink.zsretail.store.transfer.controller.TransferReceptionAPI;
import com.digithink.zsretail.store.transfer.dto.TransferInTransitDTO;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionDTO;
import com.digithink.zsretail.store.transfer.model.TransferReception;
import com.digithink.zsretail.store.transfer.model.TransferReceptionLine;
import com.digithink.zsretail.store.transfer.model.TransferReceptionStatus;

/**
 * 3.6.0, Réception transfert, step B4: the validation (fresh read, TRANSFER_CHANGED, the quantities to receive set, the
 * reception TO_VERIFY before the receipt, the receipt) and the verification by the quantityReceived snapshot (plan
 * section h), over the H2 test bed and the fake Business Central.
 */
class TransferReceptionValidationTest {

	private TransferTestBed bed;
	private TransferReceptionService service;
	private TransferReceptionValidation validation;
	private FakeBc bc;

	@BeforeEach
	void transfer() {
		bed = new TransferTestBed();
		service = bed.service;
		validation = bed.validation;
		bc = bed.bc;
		bed.item("A1", "PCS", "111");
		bed.item("B2", "PCS", "222");
		bed.item("C3", "PCS", "333");
		bc.add("TR-001", TransferTestBed.LOCATION)
				.line(10000, "A1", "PCS", "3")
				.line(20000, "B2", "PCS", "2")
				.line(30000, "C3", "PCS", "1")
				.line(40000, "ABSENT", "PCS", "4");
		bc.add("TR-002", TransferTestBed.LOCATION).line(10000, "C3", "PCS", "2");
	}

	@AfterEach
	void close() {
		bed.close();
	}

	/** TR-001 opened, A1 counted 2 and B2 2 (C3 and the absent item not counted). */
	private Long counted() {
		Long id = service.open("TR-001", "ali").getId();
		scan(id, "111", 2);
		scan(id, "222", 2);
		bc.calls.clear();
		bc.quick.clear();
		return id;
	}

	// --- the list: "Reçu en partie" -------------------------------------------------------------------------------

	@Test
	void theListCountsEachTransfersValidatedReceptionsHereInOneQuery() {
		assertEquals(Arrays.asList(0L, 0L), validatedOnTheList(), "nothing received yet");

		validation.validate(counted(), "sami"); // TR-001 received in part: still in transit in BC
		assertEquals(Arrays.asList(1L, 0L), validatedOnTheList());
		TransferInTransitDTO tr001 = row("TR-001");
		assertNull(tr001.getOpenReceptionId(), "no reception open: the page says Reçu en partie");

		Long second = service.open("TR-001", "ali").getId(); // the rest, in a second reception
		assertEquals(second, row("TR-001").getOpenReceptionId());
		assertEquals(1L, row("TR-001").getValidatedReceptions(), "kept while another reception is open");
		service.cancel(second, "ali");
		assertEquals(1L, row("TR-001").getValidatedReceptions(), "a cancelled reception is not counted");

		// another store's reception of the same number is not this store's
		bed.tx(() -> {
			TransferReception elsewhere = new TransferReception();
			elsewhere.setBcTransferId("b0a1c2d3-0000-4000-8000-000000000099");
			elsewhere.setTransferNo("TR-001");
			elsewhere.setTransferFromCode("CENTRAL");
			elsewhere.setTransferToCode("TUNIS");
			elsewhere.setStatus(TransferReceptionStatus.VALIDATED);
			return bed.receptions.save(elsewhere);
		});
		assertEquals(Arrays.asList(1L, 0L), validatedOnTheList());

		// the whole list: two statements on this store's table (the open receptions, the validated counts), none per row
		org.hibernate.stat.Statistics stats = bed.session.getSessionFactory().getStatistics();
		for (int i = 3; i < 30; i++) {
			bc.add(String.format("TR-%03d", i), TransferTestBed.LOCATION).line(10000, "A1", "PCS", "1");
		}
		bed.session.clear();
		stats.clear();
		assertEquals(29, service.transfersInTransit().size());
		assertEquals(2, stats.getPrepareStatementCount(), "the open receptions and the counts, for 29 transfers");
	}

	@Test
	void theCountsAreAskedByChunksUnderSqlServersParameterLimit() {
		validation.validate(counted(), "sami");
		List<ErpTransferOrderDTO> many = new ArrayList<>();
		for (int i = 0; i < TransferReceptionService.COUNT_CHUNK + 5; i++) {
			ErpTransferOrderDTO transfer = new ErpTransferOrderDTO();
			transfer.setNumber(i == TransferReceptionService.COUNT_CHUNK + 2 ? "TR-001" : "N-" + i); // TR-001 in the 2nd chunk
			many.add(transfer);
		}
		org.hibernate.stat.Statistics stats = bed.session.getSessionFactory().getStatistics();
		stats.clear();

		java.util.Map<String, Long> counts = service.validatedCounts(TransferTestBed.LOCATION, many);

		assertEquals(java.util.Collections.singletonMap("TR-001", 1L), counts);
		assertEquals(2, stats.getPrepareStatementCount(), "1,005 numbers: two queries of at most 1,000");
	}

	private List<Long> validatedOnTheList() {
		return Arrays.asList(row("TR-001").getValidatedReceptions(), row("TR-002").getValidatedReceptions());
	}

	private TransferInTransitDTO row(String number) {
		return service.transfersInTransit().stream().filter(t -> number.equals(t.getNumber())).findFirst()
				.orElseThrow(() -> new AssertionError(number + " not on the list"));
	}

	// --- validated -------------------------------------------------------------------------------------------------

	@Test
	void theCountIsReceivedInTheErp() {
		Long id = counted();
		long readsBefore = bed.logged(ErpSyncOperation.READ_TRANSFERS);

		TransferReceptionDTO reception = validation.validate(id, "sami");

		assertEquals("VALIDATED", reception.getStatus());
		assertEquals("RCPT-1", reception.getBcReceiptNo());
		assertEquals(TransferTestBed.TODAY, reception.getPostingDate());
		assertEquals("sami", reception.getValidatedBy());
		assertNotNull(reception.getValidatedAt());
		assertEquals(Boolean.FALSE, reception.getVerifiedByReading());
		assertEquals(Boolean.FALSE, reception.getCompletelyReceived(), "A1, C3 and the absent item stay in transit");
		assertNull(reception.getLastError());
		assertNull(reception.getLastErrorCode());
		// fresh read, a PATCH for each line whose quantity to receive differs (0 on every line not counted; B2's is
		// already 2), the POST last with the store's date of today
		assertEquals(Arrays.asList("GET TR-001", "PATCH line-TR-001-10000 2", "PATCH line-TR-001-30000 0",
				"PATCH line-TR-001-40000 0", "POST TR-001 " + TransferTestBed.TODAY), bc.calls());
		assertEquals(Arrays.asList(true, true, true, true, false), bc.quick,
				"GET and PATCH: the quick timeouts; the POST: the connector's own");
		assertEquals(0, q("2").compareTo(bc.line("TR-001", 10000).received));
		assertEquals(0, q("2").compareTo(bc.line("TR-001", 20000).received));
		assertEquals(0, bc.line("TR-001", 30000).received.signum());
		assertEquals(0, bc.line("TR-001", 40000).received.signum());
		assertEquals(readsBefore + 1, bed.logged(ErpSyncOperation.READ_TRANSFERS));
		assertEquals(4, bed.logged(ErpSyncOperation.RECEIVE_TRANSFER), "each PATCH and the POST in the communications log");
		for (TransferReceptionLine line : bed.lines.findByReception_IdOrderByLineNoAscIdAsc(id)) {
			assertEquals(0, line.getBcQtyReceivedBefore().signum(), "the snapshot taken before the receipt");
		}
	}

	@Test
	void thePostingDateIsTheStoresDateOfToday() throws Exception {
		Long id = counted();
		LocalDate other = LocalDate.of(2027, 1, 15);
		service.clock = Clock.fixed(other.atTime(23, 30).atZone(ZoneId.systemDefault()).toInstant(),
				ZoneId.systemDefault());

		assertEquals(other, validation.validate(id, "ali").getPostingDate());
		assertTrue(bc.calls().contains("POST TR-001 " + other));
		// the endpoint reads nothing from the client
		assertEquals(Arrays.asList(Long.class), Arrays.asList(
				TransferReceptionAPI.class.getMethod("validate", Long.class).getParameterTypes()));
	}

	@Test
	void everythingInTransitCountedIsCompletelyReceived() {
		Long id = service.open("TR-002", "ali").getId();
		scan(id, "333", 2);

		TransferReceptionDTO reception = validation.validate(id, "ali");

		assertEquals("VALIDATED", reception.getStatus());
		assertEquals(Boolean.TRUE, reception.getCompletelyReceived());
		assertTrue(service.transfersInTransit().stream().noneMatch(t -> t.getNumber().equals("TR-002")), "gone from BC");
	}

	// --- refused before anything is sent ---------------------------------------------------------------------------

	@Test
	void nothingCountedIsRefused() {
		Long id = service.open("TR-001", "ali").getId();
		bc.calls.clear();

		TransferReceptionException refusal = refused(() -> validation.validate(id, "ali"));

		assertEquals(HttpStatus.CONFLICT, refusal.getStatus());
		assertEquals(TransferReceptionException.NOTHING_COUNTED, refusal.getCode());
		assertTrue(bc.calls().isEmpty(), "no BC call");
		assertEquals(TransferReceptionStatus.IN_PROGRESS, status(id));
	}

	@Test
	void aSecondValidationIs409() {
		Long id = counted();
		validation.validate(id, "ali");
		int calls = bc.calls().size();

		TransferReceptionException again = refused(() -> validation.validate(id, "ali"));

		assertEquals(HttpStatus.CONFLICT, again.getStatus());
		assertEquals(TransferReceptionException.RECEPTION_NOT_OPEN, again.getCode());
		assertEquals("VALIDATED", again.getParams().get("status"));
		assertEquals(calls, bc.calls().size(), "nothing sent twice");
	}

	@Test
	void whileValidatingTheReceptionIsTakenFromTheStart() {
		Long id = counted();
		List<String> refusals = new ArrayList<>();
		try (TransferTestBed other = bed.second()) {
			// another user, while the validation reads BC (after the reception was taken)
			bc.beforeNextRead = () -> {
				for (Runnable call : new Runnable[] { () -> other.validation.validate(id, "sami"),
						() -> other.validation.verify(id, "sami"), () -> other.service.scan(id, "111", "sami"),
						() -> other.service.reset(id, line(other.service.get(id), 10000).getId(), "sami"),
						() -> other.service.cancel(id, "sami") }) {
					try {
						call.run();
						refusals.add("accepted");
					} catch (TransferReceptionException refusal) {
						assertEquals(HttpStatus.CONFLICT, refusal.getStatus());
						refusals.add(refusal.getCode());
					}
				}
			};

			assertEquals("VALIDATED", validation.validate(id, "ali").getStatus());
		}
		assertEquals(Arrays.asList(TransferReceptionException.TO_VERIFY, TransferReceptionException.VALIDATION_RUNNING,
				TransferReceptionException.TO_VERIFY, TransferReceptionException.TO_VERIFY,
				TransferReceptionException.TO_VERIFY), refusals);
		assertEquals(1, bc.calls().stream().filter(call -> call.startsWith("POST")).count());
		assertEquals(0, q("2").compareTo(bc.line("TR-001", 10000).received), "the count of the validation, unchanged");
	}

	@Test
	void anErpThatCannotBeReadChangesNothing() {
		Long id = counted();
		bc.readFailure = new IllegalStateException("I/O error on GET: Connect timed out");

		TransferReceptionException refusal = refused(() -> validation.validate(id, "ali"));

		assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refusal.getStatus());
		assertEquals(TransferReceptionException.ERP_UNREACHABLE, refusal.getCode());
		assertBackInProgress(id, TransferReceptionException.ERP_UNREACHABLE, "Connect timed out");
		assertEquals(Arrays.asList("GET TR-001"), bc.calls());
	}

	@Test
	void theStoreLocationNotSetStopsTheValidationAndTheVerificationWithItsOwnCode() {
		Long id = counted();
		bc.readFailure = new ErpStoreLocationMissingException(
				"parafendri: no transfer read or received: DEFAULT_LOCATION is not configured");

		TransferReceptionException refusal = refused(() -> validation.validate(id, "ali"));

		assertEquals(HttpStatus.CONFLICT, refusal.getStatus());
		assertEquals(TransferReceptionException.ERP_LOCATION_NOT_SET, refusal.getCode());
		assertBackInProgress(id, TransferReceptionException.ERP_LOCATION_NOT_SET, "location is not set");
		assertTrue(bc.calls().stream().noneMatch(call -> call.startsWith("POST")), "nothing sent");

		bc.readFailure = null;
		bc.receipt = FakeBc.Receipt.NO_ANSWER_POSTED;
		validation.validate(id, "ali");
		bc.readFailure = new ErpStoreLocationMissingException("DEFAULT_LOCATION is not configured");
		assertEquals(TransferReceptionException.ERP_LOCATION_NOT_SET, refused(() -> validation.verify(id, "ali")).getCode());
		assertEquals(TransferReceptionStatus.TO_VERIFY, status(id), "unchanged");
	}

	@Test
	void aTransferGoneFromTheErpIsRefused() {
		Long id = counted();
		for (FakeBc.Line line : bc.transfers.get("TR-001").lines) {
			line.received = line.shipped; // received in BC by someone else
		}

		TransferReceptionException refusal = refused(() -> validation.validate(id, "ali"));

		assertEquals(TransferReceptionException.TRANSFER_NOT_FOUND, refusal.getCode());
		assertEquals(HttpStatus.CONFLICT, refusal.getStatus());
		assertBackInProgress(id, TransferReceptionException.TRANSFER_NOT_FOUND, "no longer in transit");
	}

	// --- e4: the transfer changed in BC ----------------------------------------------------------------------------

	@Test
	void aTransferChangedInBcIsBroughtInAndRefused() {
		Long id = service.open("TR-001", "ali").getId();
		scan(id, "111", 3);
		scan(id, "222", 1);
		bc.transfers.get("TR-001").line(50000, "B2", "PCS", "1"); // a new line
		bc.line("TR-001", 20000).ship("1"); // more in transit: 3
		FakeBc.Line a1 = bc.line("TR-001", 10000);
		a1.received = q("2"); // received in BC meanwhile: 1 left in transit, below the count of 3
		a1.toReceive = a1.inTransit();
		bc.calls.clear();

		TransferReceptionException refusal = refused(() -> validation.validate(id, "ali"));

		assertEquals(HttpStatus.CONFLICT, refusal.getStatus());
		assertEquals(TransferReceptionException.TRANSFER_CHANGED, refusal.getCode());
		assertEquals(Arrays.asList(50000), refusal.getParams().get("newLines"));
		assertEquals(Arrays.asList(10000, 20000), refusal.getParams().get("changedLines"));
		assertEquals(Arrays.asList(10000), refusal.getParams().get("linesToReset"));
		assertEquals(Arrays.asList("GET TR-001"), bc.calls(), "no PATCH, no POST");
		assertBackInProgress(id, TransferReceptionException.TRANSFER_CHANGED, "changed in the ERP");
		TransferReceptionDTO reception = service.get(id);
		assertEquals(0, line(reception, 50000).getQtyCounted().signum(), "the new line at 0");
		assertEquals(0, q("1").compareTo(line(reception, 50000).getQtyInTransit()));
		assertEquals(0, q("3").compareTo(line(reception, 20000).getQtyInTransit()));
		assertEquals(0, q("1").compareTo(line(reception, 20000).getQtyCounted()), "counts kept");
		assertEquals(0, q("1").compareTo(line(reception, 10000).getQtyInTransit()));
		assertEquals(0, q("3").compareTo(line(reception, 10000).getQtyCounted()), "kept: to reset by the user");

		// not reset: refused again, naming the line only
		TransferReceptionException still = refused(() -> validation.validate(id, "ali"));
		assertEquals(TransferReceptionException.TRANSFER_CHANGED, still.getCode());
		assertEquals(Arrays.asList(10000), still.getParams().get("linesToReset"));
		assertEquals(Arrays.asList(), still.getParams().get("changedLines"));

		// reset and counted again: received
		service.reset(id, line(service.get(id), 10000).getId(), "ali");
		scan(id, "111", 1);
		bc.calls.clear();
		assertEquals("VALIDATED", validation.validate(id, "ali").getStatus());
		assertTrue(bc.calls().contains("PATCH line-TR-001-20000 1"));
		assertTrue(bc.calls().contains("PATCH line-TR-001-50000 0"));
		assertFalse(bc.calls().contains("PATCH line-TR-001-10000 1"), "BC's quantity to receive is already 1");
		assertEquals(0, q("3").compareTo(bc.line("TR-001", 10000).received));
	}

	// --- PATCH failures: stopped before the POST -------------------------------------------------------------------

	@Test
	void aRefusedPatchStopsBeforeTheReceipt() {
		Long id = counted();
		bc.patchRefusedLine = "line-TR-001-30000";

		TransferReceptionException refusal = refused(() -> validation.validate(id, "ali"));

		assertEquals(HttpStatus.BAD_GATEWAY, refusal.getStatus());
		assertEquals(TransferReceptionException.ERP_REFUSED, refusal.getCode());
		assertEquals(30000, refusal.getParams().get("lineNo"));
		assertEquals(Arrays.asList("GET TR-001", "PATCH line-TR-001-10000 2", "PATCH line-TR-001-30000 0"), bc.calls());
		assertBackInProgress(id, TransferReceptionException.ERP_REFUSED, "ne doit pas dépasser");
		assertFalse(stored(id).getLastError().startsWith("Transfer "), "the ERP's message as it came");
		for (TransferReceptionLine line : bed.lines.findByReception_IdOrderByLineNoAscIdAsc(id)) {
			assertNull(line.getBcQtyReceivedBefore(), "no receipt sent: the snapshot forgotten");
		}
		assertEquals(2, bed.logged(ErpSyncOperation.RECEIVE_TRANSFER), "the two PATCHes in the communications log");
	}

	@Test
	void aPatchWithoutAnswerStopsBeforeTheReceipt() {
		Long id = counted();
		bc.patchThrownLine = "line-TR-001-10000";

		TransferReceptionException refusal = refused(() -> validation.validate(id, "ali"));

		assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refusal.getStatus());
		assertEquals(TransferReceptionException.ERP_UNREACHABLE, refusal.getCode());
		assertFalse(bc.calls().stream().anyMatch(call -> call.startsWith("POST")));
		assertBackInProgress(id, TransferReceptionException.ERP_UNREACHABLE, "Read timed out");
		assertEquals(1, bed.logged(ErpSyncOperation.RECEIVE_TRANSFER), "the failed PATCH is logged");
	}

	// --- the POST's answers (e5) -----------------------------------------------------------------------------------

	@Test
	void aRefusedReceiptGoesBackInProgressWithBcsText() {
		Long id = counted();
		bc.receipt = FakeBc.Receipt.REFUSED;

		TransferReceptionException refusal = refused(() -> validation.validate(id, "ali"));

		assertEquals(HttpStatus.BAD_GATEWAY, refusal.getStatus());
		assertEquals(TransferReceptionException.ERP_REFUSED, refusal.getCode());
		assertEquals(FakeBc.REFUSAL_TEXT, refusal.getParams().get("message"));
		assertBackInProgress(id, TransferReceptionException.ERP_REFUSED, FakeBc.REFUSAL_TEXT);
		assertEquals(FakeBc.REFUSAL_TEXT, stored(id).getLastError(), "the ERP's message as it came");
		assertEquals(0, bc.line("TR-001", 10000).received.signum());

		bc.receipt = FakeBc.Receipt.POSTED;
		TransferReceptionDTO again = validation.validate(id, "ali");
		assertEquals("VALIDATED", again.getStatus());
		assertNull(again.getLastError());
		assertNull(again.getLastErrorCode());
	}

	@Test
	void anUnreachableReceiptGoesBackInProgress() {
		Long id = counted();
		bc.receipt = FakeBc.Receipt.NOT_REACHABLE;

		TransferReceptionException refusal = refused(() -> validation.validate(id, "ali"));

		assertEquals(TransferReceptionException.ERP_UNREACHABLE, refusal.getCode());
		assertBackInProgress(id, TransferReceptionException.ERP_UNREACHABLE, "Connection refused");
	}

	@Test
	void aReceiptWithoutAnswerStaysToVerify() {
		Long id = counted();
		bc.receipt = FakeBc.Receipt.NO_ANSWER_NOT_POSTED;

		TransferReceptionDTO reception = validation.validate(id, "ali");

		assertEquals("TO_VERIFY", reception.getStatus());
		assertTrue(reception.getLastError().contains("Verify"), reception.getLastError());
		assertEquals(TransferReceptionException.TO_VERIFY, reception.getLastErrorCode());
		assertEquals(TransferTestBed.TODAY, reception.getPostingDate());
		assertNull(reception.getBcReceiptNo());
		Long lineId = line(reception, 10000).getId();
		for (TransferReceptionException refusal : Arrays.asList(refused(() -> service.scan(id, "111", "ali")),
				refused(() -> service.reset(id, lineId, "ali")), refused(() -> service.cancel(id, "ali")),
				refused(() -> validation.validate(id, "ali")))) {
			assertEquals(TransferReceptionException.TO_VERIFY, refusal.getCode());
		}
		assertEquals(TransferReceptionException.RECEPTION_ALREADY_OPEN,
				refused(() -> service.open("TR-001", "ali")).getCode());
	}

	// --- verify (h3) -----------------------------------------------------------------------------------------------

	@Test
	void verifyReceivedAsCountedIsValidated() {
		Long id = counted();
		bc.receipt = FakeBc.Receipt.NO_ANSWER_POSTED;
		assertEquals("TO_VERIFY", validation.validate(id, "ali").getStatus());

		TransferReceptionDTO reception = validation.verify(id, "sami");

		assertEquals("VALIDATED", reception.getStatus());
		assertEquals(Boolean.TRUE, reception.getVerifiedByReading());
		assertNull(reception.getBcReceiptNo(), "no receipt number known");
		assertEquals(Boolean.FALSE, reception.getCompletelyReceived());
		assertEquals("ali", reception.getValidatedBy());
		assertNull(reception.getLastError());
		assertNull(reception.getLastErrorCode());
		assertEquals(1, bc.calls().stream().filter(call -> call.startsWith("POST")).count(), "never posted twice");
	}

	@Test
	void verifyAfterAThrownReceiptReadsBc() {
		Long id = counted();
		bc.receipt = FakeBc.Receipt.THROWN_POSTED;

		TransferReceptionDTO reception = validation.validate(id, "ali");
		assertEquals("TO_VERIFY", reception.getStatus());
		assertTrue(reception.getLastError().contains("Read timed out"));
		assertEquals(TransferReceptionException.TO_VERIFY, reception.getLastErrorCode());

		assertEquals("VALIDATED", validation.verify(id, "ali").getStatus());
	}

	@Test
	void verifyATransferGoneIsValidatedCompletely() {
		Long id = service.open("TR-002", "ali").getId();
		scan(id, "333", 2);
		bc.receipt = FakeBc.Receipt.NO_ANSWER_POSTED;
		assertEquals("TO_VERIFY", validation.validate(id, "ali").getStatus());

		TransferReceptionDTO reception = validation.verify(id, "ali");

		assertEquals("VALIDATED", reception.getStatus());
		assertEquals(Boolean.TRUE, reception.getCompletelyReceived());
		assertEquals(Boolean.TRUE, reception.getVerifiedByReading());
		assertNull(reception.getBcReceiptNo());
	}

	@Test
	void verifyNothingReceivedGoesBackInProgress() {
		Long id = counted();
		bc.receipt = FakeBc.Receipt.NO_ANSWER_NOT_POSTED;
		validation.validate(id, "ali");

		TransferReceptionDTO reception = validation.verify(id, "ali");

		assertEquals("IN_PROGRESS", reception.getStatus());
		assertTrue(reception.getLastError().contains("did not receive"), reception.getLastError());
		assertEquals(TransferReceptionException.NOT_RECEIVED, reception.getLastErrorCode());
		assertNull(reception.getPostingDate());
		assertEquals(0, q("4").compareTo(reception.getTotalCounted()), "counts kept");
		for (TransferReceptionLine line : bed.lines.findByReception_IdOrderByLineNoAscIdAsc(id)) {
			assertNull(line.getBcQtyReceivedBefore());
		}

		bc.receipt = FakeBc.Receipt.POSTED;
		assertEquals("VALIDATED", validation.validate(id, "ali").getStatus());
		assertEquals(0, q("2").compareTo(bc.line("TR-001", 10000).received));
	}

	@Test
	void verifyAnythingElseStaysToVerify() {
		Long id = counted();
		bc.receipt = FakeBc.Receipt.NO_ANSWER_PARTLY_POSTED; // BC received A1's line only
		validation.validate(id, "ali");

		TransferReceptionDTO reception = validation.verify(id, "ali");

		assertEquals("TO_VERIFY", reception.getStatus());
		assertTrue(reception.getLastError().contains("line 20000: counted 2, received 0"), reception.getLastError());
		assertEquals(TransferReceptionException.RECEIVED_DIFFERENTLY, reception.getLastErrorCode());
		assertFalse(reception.getLastError().contains("line 10000"), reception.getLastError());
		assertEquals("TO_VERIFY", validation.verify(id, "ali").getStatus(), "the same answer until BC changes");
	}

	@Test
	void verifyAfterAStopBeforeTheSnapshotGoesBackInProgress() {
		Long id = counted();
		// the application stopped right after taking the reception: TO_VERIFY, no snapshot, nothing sent
		bed.tx(() -> bed.receptions.changeStatus(id, TransferReceptionStatus.IN_PROGRESS,
				TransferReceptionStatus.TO_VERIFY, "ali", LocalDateTime.now()));

		TransferReceptionDTO reception = validation.verify(id, "ali");

		assertEquals("IN_PROGRESS", reception.getStatus());
		assertEquals(TransferReceptionException.NOT_RECEIVED, reception.getLastErrorCode());
		assertTrue(bc.calls().isEmpty(), "no BC call needed");
	}

	@Test
	void verifyRefusals() {
		Long id = counted();
		TransferReceptionException notToVerify = refused(() -> validation.verify(id, "ali"));
		assertEquals(TransferReceptionException.NOT_TO_VERIFY, notToVerify.getCode());
		assertEquals("IN_PROGRESS", notToVerify.getParams().get("status"));

		bc.receipt = FakeBc.Receipt.NO_ANSWER_POSTED;
		validation.validate(id, "ali");
		bc.readFailure = new IllegalStateException("I/O error on GET: Connect timed out");
		TransferReceptionException unreachable = refused(() -> validation.verify(id, "ali"));
		assertEquals(TransferReceptionException.ERP_UNREACHABLE, unreachable.getCode());
		assertEquals(TransferReceptionStatus.TO_VERIFY, status(id), "unchanged");

		bc.readFailure = null;
		assertEquals("VALIDATED", validation.verify(id, "ali").getStatus());
		assertEquals(TransferReceptionException.NOT_TO_VERIFY, refused(() -> validation.verify(id, "ali")).getCode());
	}

	// --- helpers ----------------------------------------------------------------------------------------------------

	private void scan(Long id, String code, int times) {
		for (int i = 0; i < times; i++) {
			service.scan(id, code, "ali");
		}
	}

	private TransferReceptionStatus status(Long id) {
		bed.session.clear();
		return bed.receptions.findById(id).get().getStatus();
	}

	private TransferReception stored(Long id) {
		bed.session.clear();
		return bed.receptions.findById(id).get();
	}

	private void assertBackInProgress(Long id, String code, String inLastError) {
		TransferReception reception = stored(id);
		assertEquals(TransferReceptionStatus.IN_PROGRESS, reception.getStatus());
		assertEquals(code, reception.getLastErrorCode(), "the code beside the text");
		assertNotNull(reception.getLastError());
		assertTrue(reception.getLastError().contains(inLastError), reception.getLastError());
		assertNull(reception.getPostingDate());
		assertNull(reception.getValidatedBy());
		assertTrue(bed.lines.findByReception_IdOrderByLineNoAscIdAsc(id).stream()
				.map(TransferReceptionLine::getBcQtyReceivedBefore).collect(Collectors.toList()).stream()
				.allMatch(java.util.Objects::isNull), "the snapshots forgotten");
	}
}
