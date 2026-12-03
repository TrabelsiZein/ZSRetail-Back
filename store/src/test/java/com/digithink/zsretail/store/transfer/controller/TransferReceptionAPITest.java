package com.digithink.zsretail.store.transfer.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.digithink.zsretail.store.transfer.TransferReceptionException;
import com.digithink.zsretail.store.transfer.dto.TransferReceptionDTO;
import com.digithink.zsretail.store.transfer.service.TransferReceptionService;
import com.digithink.zsretail.store.transfer.service.TransferReceptionValidation;

/** 3.6.0, Réception transfert: the API's switch, rights and refusals (the service mocked). */
class TransferReceptionAPITest {

	private final TransferReceptionService service = mock(TransferReceptionService.class);
	private final TransferReceptionValidation validation = mock(TransferReceptionValidation.class);
	private final CurrentUserProvider user = mock(CurrentUserProvider.class);
	private final ApplicationModeService mode = mock(ApplicationModeService.class);
	private TransferReceptionAPI api;

	@BeforeEach
	void api() {
		api = new TransferReceptionAPI(service, validation, user, mode);
		when(mode.isTransferReceptionEnabled()).thenReturn(true);
		when(user.getCurrentUserName()).thenReturn("ali");
	}

	private List<Supplier<ResponseEntity<?>>> reads() {
		return Arrays.asList(() -> api.history(null, null, null, 0, 20), () -> api.transfers(), () -> api.get(1L));
	}

	private List<Supplier<ResponseEntity<?>>> writes() {
		TransferReceptionAPI.OpenRequest open = new TransferReceptionAPI.OpenRequest();
		open.setTransferNo("TR-001");
		TransferReceptionAPI.ScanRequest scan = new TransferReceptionAPI.ScanRequest();
		scan.setCode("111");
		return Arrays.asList(() -> api.open(open), () -> api.scan(1L, scan), () -> api.reset(1L, 2L),
				() -> api.cancel(1L), () -> api.validate(1L), () -> api.verify(1L));
	}

	@Test
	void offIs404Everywhere() {
		when(mode.isTransferReceptionEnabled()).thenReturn(false);
		when(user.currentUserHasPermission(anyString())).thenReturn(true);
		for (Supplier<ResponseEntity<?>> call : concat(reads(), writes())) {
			ResponseEntity<?> answer = call.get();
			assertEquals(HttpStatus.NOT_FOUND, answer.getStatusCode());
			assertEquals(TransferReceptionAPI.OFF, ((Map<?, ?>) answer.getBody()).get("error"));
		}
		verifyNoInteractions(service, validation);
	}

	@Test
	void theReadsNeedTheReadRightTheChangesTheWriteRight() {
		when(user.currentUserHasPermission(ZZDataInitializer.TRANSFER_RECEPTIONS_READ_PERMISSION)).thenReturn(true);
		for (Supplier<ResponseEntity<?>> call : writes()) {
			ResponseEntity<?> answer = call.get();
			assertEquals(HttpStatus.FORBIDDEN, answer.getStatusCode());
			assertEquals(TransferReceptionException.FORBIDDEN, ((Map<?, ?>) answer.getBody()).get("code"));
		}
		verify(service, never()).scan(anyLong(), any(), any());
		verifyNoInteractions(validation);
		for (Supplier<ResponseEntity<?>> call : reads()) {
			assertEquals(HttpStatus.OK, call.get().getStatusCode());
		}

		when(user.currentUserHasPermission(ZZDataInitializer.TRANSFER_RECEPTIONS_READ_PERMISSION)).thenReturn(false);
		for (Supplier<ResponseEntity<?>> call : reads()) {
			assertEquals(HttpStatus.FORBIDDEN, call.get().getStatusCode());
		}
	}

	@Test
	void aRefusalKeepsItsStatusAndCode() {
		when(user.currentUserHasPermission(anyString())).thenReturn(true);
		when(service.scan(1L, "111", "ali")).thenThrow(TransferReceptionException
				.scan(TransferReceptionException.LINE_FULL, "full", "itemCode", "A1"));

		TransferReceptionAPI.ScanRequest scan = new TransferReceptionAPI.ScanRequest();
		scan.setCode("111");
		ResponseEntity<?> answer = api.scan(1L, scan);

		assertEquals(HttpStatus.BAD_REQUEST, answer.getStatusCode());
		Map<?, ?> body = (Map<?, ?>) answer.getBody();
		assertEquals(TransferReceptionException.LINE_FULL, body.get("code"));
		assertEquals("full", body.get("error"));
		assertEquals("A1", ((Map<?, ?>) body.get("params")).get("itemCode"));
	}

	@Test
	void openIs201WithTheUserName() {
		when(user.currentUserHasPermission(anyString())).thenReturn(true);
		when(service.open("TR-001", "ali")).thenReturn(new TransferReceptionDTO());

		assertEquals(HttpStatus.CREATED, writes().get(0).get().getStatusCode());
		verify(service).open("TR-001", "ali");
	}

	@SafeVarargs
	private static List<Supplier<ResponseEntity<?>>> concat(List<Supplier<ResponseEntity<?>>>... lists) {
		List<Supplier<ResponseEntity<?>>> all = new java.util.ArrayList<>();
		for (List<Supplier<ResponseEntity<?>>> list : lists) {
			all.addAll(list);
		}
		return all;
	}
}
