package com.digithink.zsretail.core.service;

import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.companyinfo.CompanyField;
import com.digithink.zsretail.core.dto.CompanyInformationDTO;
import com.digithink.zsretail.core.model.CompanyInformation;
import com.digithink.zsretail.core.repository.CompanyInformationRepository;

import lombok.RequiredArgsConstructor;

/**
 * Manages the single CompanyInformation record (id=1).
 * Only GET and UPDATE operations are exposed — no create/delete.
 */
@Service
@RequiredArgsConstructor
public class CompanyInformationService {

    private static final Long SINGLETON_ID = 1L;

    private final CompanyInformationRepository repository;

    /**
     * Returns the singleton company information record.
     * Guaranteed to exist (seeded by ZZDataInitializer).
     */
    public CompanyInformationDTO get() {
        CompanyInformation entity = repository.findById(SINGLETON_ID)
                .orElseGet(this::createDefaultRecord);
        return toDTO(entity);
    }

    /**
     * Updates the singleton record. Always operates on id=1 regardless of any
     * id that might be present in the payload. 3.13.0: only the fields named in {@code dto.fields}, all of them without it.
     */
    @Transactional
    public CompanyInformationDTO update(CompanyInformationDTO dto, String updatedBy) {
        CompanyInformation entity = repository.findById(SINGLETON_ID)
                .orElseGet(this::createDefaultRecord);

        for (CompanyField field : CompanyField.values()) {
            if (dto.getFields() == null || dto.getFields().contains(field.getCode())) {
                field.set(entity, field.of(dto));
            }
        }
        entity.setUpdatedAt(LocalDateTime.now());
        entity.setUpdatedBy(updatedBy);

        return toDTO(repository.save(entity));
    }

    /**
     * 3.13.0: writes what the head office sent, in the caller's transaction; the fields that are always the store's are never
     * in it (CompanyField.sentField). Returns the value before of each field that really changed.
     */
    @Transactional
    public Map<CompanyField, String> receive(Map<CompanyField, String> values) {
        CompanyInformation entity = repository.findById(SINGLETON_ID).orElseGet(this::createDefaultRecord);
        Map<CompanyField, String> before = new EnumMap<>(CompanyField.class);
        values.forEach((field, value) -> {
            String present = CompanyField.clean(field.of(entity));
            if (field.isSent() && !present.equals(value)) {
                before.put(field, present);
                field.set(entity, value);
            }
        });
        if (!before.isEmpty()) {
            entity.setUpdatedAt(LocalDateTime.now());
            entity.setUpdatedBy(PromotionService.HEAD_OFFICE_USER);
            repository.save(entity);
        }
        return before;
    }

    /**
     * Ensures the singleton record exists. Called by ZZDataInitializer on startup.
     */
    @Transactional
    public void ensureExists() {
        if (!repository.existsById(SINGLETON_ID)) {
            createDefaultRecord();
        }
    }

    private CompanyInformation createDefaultRecord() {
        CompanyInformation entity = new CompanyInformation();
        entity.setId(SINGLETON_ID);
        entity.setCompanyName("");
        entity.setCreatedBy("System");
        entity.setUpdatedBy("System");
        entity.setActive(true);
        return repository.save(entity);
    }

    private CompanyInformationDTO toDTO(CompanyInformation e) {
        CompanyInformationDTO dto = new CompanyInformationDTO();
        for (CompanyField field : CompanyField.values()) {
            field.set(dto, field.of(e));
        }
        return dto;
    }
}
