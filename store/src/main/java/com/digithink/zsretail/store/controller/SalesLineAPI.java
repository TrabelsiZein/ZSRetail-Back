package com.digithink.zsretail.store.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.store.service.SalesLineService;

/**
 * The generic CRUD of the ticket lines. 3.7.0, sellers: a line's seller is never written here (decision 6: no correction
 * of a line's seller after the sale): a line created here has none, an update keeps the one stored.
 */
@RestController
@RequestMapping("sales-line")
public class SalesLineAPI extends _BaseController<SalesLine, Long, SalesLineService> {

	@Override
	@PostMapping
	public ResponseEntity<?> create(@RequestBody SalesLine entity) {
		if (entity != null) {
			entity.setSellerId(null);
		}
		return super.create(entity);
	}

	@Override
	@PutMapping("/{id}")
	public ResponseEntity<?> update(@PathVariable Long id, @RequestBody SalesLine entity) {
		if (entity != null) {
			entity.setSellerId(service.findById(id).map(SalesLine::getSellerId).orElse(null));
		}
		return super.update(id, entity);
	}
}
