package com.digithink.zsretail.core.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.service.__BaseService;

/**
 * What the controllers share: their service and the error answers. It opens no address (3.12.0): a controller that wants
 * the generic ones (GET, GET /{id}, POST, PUT, DELETE) extends {@link _CrudController}.
 *
 * @param <T> Entity type extending _BaseEntity
 * @param <ID> ID type (usually Long)
 * @param <S> Service type extending __BaseService
 */
public abstract class _BaseController<T extends _BaseEntity, ID, S extends __BaseService<T, ID>> {

	@Autowired
	protected S service;

	/** 403 of a generic address of {@link _CrudController} that no page of this entity uses: nothing is touched. */
	protected ResponseEntity<?> closed(String address) {
		return ResponseEntity.status(HttpStatus.FORBIDDEN)
				.body(createErrorResponse(address + " is closed: no screen and no application uses it"));
	}

	/**
	 * Extract detailed error message from exception
	 */
	protected String getDetailedMessage(Throwable e) {
		Throwable cause = e.getCause();
		while (cause != null && cause.getCause() != null) {
			cause = cause.getCause();
		}
		return cause != null ? cause.getLocalizedMessage() : e.getLocalizedMessage();
	}

	/**
	 * Create error response object
	 */
	protected Object createErrorResponse(String message) {
		return message;
	}
}
