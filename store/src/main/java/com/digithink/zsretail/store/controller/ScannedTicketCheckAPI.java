package com.digithink.zsretail.store.controller;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.store.service.ScannedTicketService;

/** The till's part of /payment-method/{methodId}/tickets, a store only; the rest is core's AcceptedTicketAPI (3.12.0). */
@RestController
@RequestMapping("payment-method")
public class ScannedTicketCheckAPI {

	@Autowired
	private PaymentMethodService methods;

	@Autowired
	private ScannedTicketService scannedTickets;

	/**
	 * 3.2.0, step 4: the till's check of a scanned ticket for the method, today: the reading and, when a sale holds the
	 * barcode, ALREADY_USED with its sale number, date, session and cashier. Reserves nothing (the sale decides). Any
	 * logged user, as a sale.
	 */
	@GetMapping("/{methodId}/tickets/check")
	public ResponseEntity<?> check(@PathVariable Long methodId, @RequestParam String barcode) {
		Optional<PaymentMethod> method = methods.findById(methodId);
		if (!method.isPresent()) {
			return ResponseEntity.notFound().build();
		}
		return ResponseEntity.ok(scannedTickets.check(method.get(), barcode));
	}
}
