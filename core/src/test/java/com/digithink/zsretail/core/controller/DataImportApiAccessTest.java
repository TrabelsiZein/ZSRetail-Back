package com.digithink.zsretail.core.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.dto.ImportPreviewDTO;
import com.digithink.zsretail.core.dto.ImportResultDTO;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.CatalogueEditGuard;
import com.digithink.zsretail.core.service.DataImportService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.7.0: /admin/import over HTTP (standalone MockMvc over the real DataImportAPI, the import service mocked: nothing is
 * read or written). Before, any logged user, a cashier included, previewed and ran an import. The preview needs
 * read:admin-data-import, the import write:admin-data-import; a head office's page key, read:admin-headoffice-data-import,
 * opens both there. The ERP's 403 comes first and the closed types' 409 after the right, both unchanged.
 */
class DataImportApiAccessTest {

	private static final String READ = "read:admin-data-import";
	private static final String WRITE = "write:admin-data-import";
	private static final String HEAD_OFFICE = "read:admin-headoffice-data-import";
	private static final String ERP_REFUSAL = "Data import is not available with an ERP.";

	private final ApplicationModeService mode = mock(ApplicationModeService.class);
	private final DataImportService service = mock(DataImportService.class);
	private final CurrentUserProvider current = mock(CurrentUserProvider.class);
	private final CatalogueEditGuard guard = mock(CatalogueEditGuard.class);
	private CatalogueEditGuard guardInEffect;
	private MockMvc mvc;

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setUp() throws Exception {
		ObjectProvider<CatalogueEditGuard> guards = mock(ObjectProvider.class);
		when(guards.getIfAvailable()).thenAnswer(call -> guardInEffect);
		DataImportAPI api = new DataImportAPI(mode, service, new ObjectMapper(), guards, current);
		mvc = MockMvcBuilders.standaloneSetup(api).build();
		when(mode.isCatalogueFromErp()).thenReturn(false);
		when(mode.isHeadOffice()).thenReturn(false);
		when(service.previewFile(any())).thenReturn(new ImportPreviewDTO(Collections.singletonList("code"),
				Collections.emptyList(), 0));
		when(service.executeImport(any(), anyString(), anyList())).thenReturn(new ImportResultDTO());
	}

	private void roleHolds(String... keys) {
		Set<String> held = new HashSet<>(Arrays.asList(keys));
		when(current.currentUserHasPermission(anyString())).thenAnswer(call -> held.contains(call.getArgument(0)));
	}

	private static MockMultipartFile file() {
		return new MockMultipartFile("file", "items.xlsx", "application/octet-stream", new byte[] { 1, 2, 3 });
	}

	private static RequestBuilder preview() {
		return multipart("/admin/import/preview").file(file());
	}

	private static RequestBuilder execute() {
		return multipart("/admin/import/execute").file(file()).param("entityType", "ITEMS").param("mapping", "[]");
	}

	private MockHttpServletResponse call(RequestBuilder request) throws Exception {
		return mvc.perform(request).andReturn().getResponse();
	}

	private void assertRefused(MockHttpServletResponse answer, String key) throws Exception {
		assertEquals(403, answer.getStatus(), answer.getContentAsString());
		assertTrue(answer.getContentAsString().contains(key), answer.getContentAsString());
	}

	private void assertNothingRead() throws Exception {
		verify(service, never()).previewFile(any());
		verify(service, never()).executeImport(any(), any(), any());
	}

	@Test
	@DisplayName("A cashier: the preview and the import refused (403, naming the right), the service never called")
	void theCashier() throws Exception {
		roleHolds("read:cashier-interface", "read:home");
		assertRefused(call(preview()), READ);
		assertRefused(call(execute()), WRITE);
		assertNothingRead();
	}

	@Test
	@DisplayName("The page's read right alone: the preview answers, the import refused (403) and never run")
	void readRightOnly() throws Exception {
		roleHolds(READ);
		assertEquals(200, call(preview()).getStatus());
		verify(service).previewFile(any());
		assertRefused(call(execute()), WRITE);
		verify(service, never()).executeImport(any(), any(), any());
	}

	@Test
	@DisplayName("The write right alone: the import runs, the preview refused (403)")
	void writeRightOnly() throws Exception {
		roleHolds(WRITE);
		assertRefused(call(preview()), READ);
		assertEquals(200, call(execute()).getStatus());
		verify(service).executeImport(any(), eq("ITEMS"), anyList());
	}

	@Test
	@DisplayName("An administrator (read and write): the preview and the import both answer 200, as before")
	void theAdministrator() throws Exception {
		roleHolds(READ, WRITE);
		assertEquals(200, call(preview()).getStatus());
		assertEquals(200, call(execute()).getStatus());
		verify(service).previewFile(any());
		verify(service).executeImport(any(), eq("ITEMS"), anyList());
	}

	@Test
	@DisplayName("A head office: its page key opens the preview and the import; without it both refused (403)")
	void headOffice() throws Exception {
		when(mode.isHeadOffice()).thenReturn(true);
		roleHolds("read:admin-headoffice-home");
		assertRefused(call(preview()), READ);
		assertRefused(call(execute()), WRITE);
		assertNothingRead();

		roleHolds(HEAD_OFFICE);
		assertEquals(200, call(preview()).getStatus());
		assertEquals(200, call(execute()).getStatus());
		verify(service).executeImport(any(), eq("ITEMS"), anyList());
	}

	@Test
	@DisplayName("The store keys at a store only: the head office's page key opens nothing on a store")
	void headOfficeKeyOnAStore() throws Exception {
		roleHolds(HEAD_OFFICE);
		assertRefused(call(preview()), READ);
		assertRefused(call(execute()), WRITE);
		assertNothingRead();
	}

	@Test
	@DisplayName("An ERP catalogue: the same 403 and text as before, with the rights or without them, checked first")
	void erpCatalogue() throws Exception {
		when(mode.isCatalogueFromErp()).thenReturn(true);
		for (String[] keys : new String[][] { { READ, WRITE }, {} }) {
			roleHolds(keys);
			MockHttpServletResponse preview = call(preview());
			assertEquals(403, preview.getStatus());
			assertEquals(ERP_REFUSAL, preview.getContentAsString());
			MockHttpServletResponse execute = call(execute());
			assertEquals(403, execute.getStatus());
			assertEquals(ERP_REFUSAL, execute.getContentAsString());
		}
		assertNothingRead();
	}

	@Test
	@DisplayName("A closed type (a store whose catalogue is the head office's): the 409 as before with the right; 403 without it")
	void closedType() throws Exception {
		guardInEffect = guard;
		when(guard.dataImport("ITEMS")).thenReturn("Items come from the head office.");
		roleHolds(READ, WRITE);
		MockHttpServletResponse answer = call(execute());
		assertEquals(409, answer.getStatus());
		assertEquals("Items come from the head office.", answer.getContentAsString());

		roleHolds(READ);
		assertRefused(call(execute()), WRITE);
		verify(service, never()).executeImport(any(), any(), any());
	}
}
