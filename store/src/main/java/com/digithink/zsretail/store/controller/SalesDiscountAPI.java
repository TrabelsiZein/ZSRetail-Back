package com.digithink.zsretail.store.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.model.SalesDiscount;
import com.digithink.zsretail.store.service.SalesDiscountService;

import lombok.extern.log4j.Log4j2;

@RestController
@RequestMapping("sales-discount")
@Log4j2
public class SalesDiscountAPI extends _BaseController<SalesDiscount, Long, SalesDiscountService> {

	@Autowired
	private SalesDiscountService salesDiscountService;

	/** 3.4.0, event log step 9: a discount created, changed (its values before → after) or deleted. */
	@Autowired(required = false)
	private com.digithink.zsretail.core.eventlog.service.AdminEvents adminEvents;

	/**
	 * Get paginated sales discounts with optional search
	 * GET /sales-discount/paginated?page=0&size=20&search=term
	 */
	@GetMapping("/paginated")
	public ResponseEntity<?> getAllPaginated(
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size,
			@RequestParam(required = false) String search) {
		try {
			log.info("SalesDiscountAPI::getAllPaginated::page={}, size={}, search={}", page, size, search);
			Page<SalesDiscount> salesDiscounts = salesDiscountService.findAllPaginated(page, size, search);
			return ResponseEntity.ok(salesDiscounts);
		} catch (Exception e) {
			String detailedMessage = getDetailedMessage(e);
			log.error("SalesDiscountAPI::getAllPaginated:error: " + detailedMessage, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(detailedMessage));
		}
	}
}

