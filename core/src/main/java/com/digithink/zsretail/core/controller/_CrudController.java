package com.digithink.zsretail.core.controller;

import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.service.__BaseService;

import lombok.extern.log4j.Log4j2;

/**
 * The generic addresses of an entity whose page uses them: GET, GET /{id}, POST, PUT /{id}, DELETE /{id}.
 *
 * <p>
 * 3.12.0 (step 2 of the rights of the API): a controller takes them on purpose. A document (a sale, a return, a payment,
 * a purchase...) extends {@link _BaseController}, which opens no address, and is written through its own addresses only.
 * GET /findByField, /{id}/exists and /count are gone: nothing called them. See docs/generics.md.
 *
 * @param <T> Entity type extending _BaseEntity
 * @param <ID> ID type (usually Long)
 * @param <S> Service type extending __BaseService
 */
@RestController
@Log4j2
public abstract class _CrudController<T extends _BaseEntity, ID, S extends __BaseService<T, ID>> extends _BaseController<T, ID, S> {

	/**
	 * Get all entities
	 */
	@GetMapping
	public ResponseEntity<?> getAll() {
		try {
			log.info(this.getClass().getSimpleName() + "::getAll");
			return ResponseEntity.ok(service.findAll());
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error(this.getClass().getSimpleName() + "::getAll:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * Get entity by ID
	 */
	@GetMapping("/{id}")
	public ResponseEntity<?> getById(@PathVariable ID id) {
		try {
			log.info(this.getClass().getSimpleName() + "::getById::" + id);
			Optional<T> entity = service.findById(id);
			return entity.map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error(this.getClass().getSimpleName() + "::getById:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * Create new entity
	 */
	@PostMapping
	public ResponseEntity<?> create(@RequestBody T entity) {
		try {
			log.info(this.getClass().getSimpleName() + "::create");
			T createdEntity = service.save(entity);
			return ResponseEntity.status(HttpStatus.CREATED).body(createdEntity);
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error(this.getClass().getSimpleName() + "::create:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * Update existing entity
	 */
	@PutMapping("/{id}")
	public ResponseEntity<?> update(@PathVariable ID id, @RequestBody T entity) {
		try {
			log.info(this.getClass().getSimpleName() + "::update::" + id);
			Optional<T> existingEntity = service.findById(id);
			if (!existingEntity.isPresent()) {
				return ResponseEntity.notFound().build();
			}
			entity.setId(existingEntity.get().getId());
			T updatedEntity = service.save(entity);
			return ResponseEntity.ok(updatedEntity);
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error(this.getClass().getSimpleName() + "::update:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}

	/**
	 * Delete entity by ID
	 */
	@DeleteMapping("/{id}")
	public ResponseEntity<?> deleteById(@PathVariable ID id) {
		try {
			log.info(this.getClass().getSimpleName() + "::deleteById::" + id);
			service.deleteById(id);
			return ResponseEntity.noContent().build();
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error(this.getClass().getSimpleName() + "::deleteById:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}
}
