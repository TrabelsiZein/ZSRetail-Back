package com.digithink.zsretail.core.controller;

import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.dto.ImportFieldMappingDTO;
import com.digithink.zsretail.core.dto.ImportPreviewDTO;
import com.digithink.zsretail.core.dto.ImportResultDTO;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.CatalogueEditGuard;
import com.digithink.zsretail.core.service.DataImportService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;

@RestController
@RequestMapping("admin/import")
@RequiredArgsConstructor
@Log4j2
public class DataImportAPI {

    /** 3.7.0: the preview of a file (a store's Data import page right). */
    static final String READ_PERMISSION = "read:admin-data-import";

    /** 3.7.0: running an import ("Import données (exécuter)" on a store's Roles page). */
    static final String WRITE_PERMISSION = "write:admin-data-import";

    /**
     * 3.7.0: a head office's one key for its Data import page: its Roles page lists only head office keys, so this key
     * opens the preview and the import there, as read:admin-headoffice-roles does for the roles' writes (AppRoleAPI).
     */
    static final String HEAD_OFFICE_PERMISSION = "read:admin-headoffice-data-import";

    private final ApplicationModeService applicationModeService;
    private final DataImportService dataImportService;
    private final ObjectMapper objectMapper;

    /** Step 6: the rules of a store whose catalogue is the head office's; no bean on every other installation. */
    private final ObjectProvider<CatalogueEditGuard> catalogueGuard;

    private final CurrentUserProvider currentUserProvider;

    /**
     * 3.7.0: the 403 of a logged user whose role lacks the key (on a head office, its page key stands for both); null when
     * the role holds it. Checked after the ERP refusal and before the closed types (409), both unchanged.
     */
    private ResponseEntity<?> refusedWithout(String key) {
        if (currentUserProvider.currentUserHasPermission(key) || (applicationModeService.isHeadOffice()
                && currentUserProvider.currentUserHasPermission(HEAD_OFFICE_PERMISSION))) {
            return null;
        }
        log.warn("DataImportAPI: refused without the right {}", key);
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "The data import needs the right " + key + "."));
    }

    /**
     * Upload an Excel file and return the detected column names plus a few preview rows.
     * Does NOT persist anything.
     */
    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> preview(@RequestPart("file") MultipartFile file) {
        if (applicationModeService.isCatalogueFromErp()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("Data import is not available with an ERP.");
        }
        ResponseEntity<?> refused = refusedWithout(READ_PERMISSION);
        if (refused != null) {
            return refused;
        }
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body("No file provided.");
        }
        try {
            log.info("DataImportAPI::preview - file: {}", file.getOriginalFilename());
            ImportPreviewDTO preview = dataImportService.previewFile(file);
            return ResponseEntity.ok(preview);
        } catch (Exception e) {
            log.error("DataImportAPI::preview error: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        }
    }

    /**
     * Execute the import: upload the Excel file together with the field-mapping JSON and entity type.
     * Upserts records using existing repositories. Returns success/error counts.
     */
    @PostMapping(value = "/execute", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> execute(
            @RequestPart("file") MultipartFile file,
            @RequestParam("entityType") String entityType,
            @RequestParam("mapping") String mappingJson) {

        if (applicationModeService.isCatalogueFromErp()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("Data import is not available with an ERP.");
        }
        ResponseEntity<?> refused = refusedWithout(WRITE_PERMISSION);
        if (refused != null) {
            return refused;
        }
        CatalogueEditGuard guard = catalogueGuard.getIfAvailable();
        String refusal = guard == null ? null : guard.dataImport(entityType); // step 6
        if (refusal != null) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(refusal);
        }
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body("No file provided.");
        }
        try {
            List<ImportFieldMappingDTO> mapping = objectMapper.readValue(
                    mappingJson, new TypeReference<List<ImportFieldMappingDTO>>() {});
            log.info("DataImportAPI::execute - entityType: {}, file: {}", entityType, file.getOriginalFilename());
            ImportResultDTO result = dataImportService.executeImport(file, entityType, mapping);
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (Exception e) {
            log.error("DataImportAPI::execute error: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(e.getMessage());
        }
    }
}
