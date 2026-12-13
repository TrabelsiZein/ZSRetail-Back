package com.digithink.zsretail.headoffice.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.service.ForeignReturnRefusal;
import com.digithink.zsretail.headoffice.service.HoForeignReturnsService;

/**
 * 3.7.0, exchange step 2, part 2b (docs/roadmap/exchange.md "Part 2b"): the two live calls of the exchanges between
 * stores. Under /ho/**, as the other live calls: the store's key authenticates it (the asking store is the principal,
 * never a parameter), so only the stores of this head office are answered, an inactive one refused by its key.
 * <ul>
 * <li>GET /ho/tickets/{number}: 200 ForeignTicketDTO; 403, 404, 409 {error, code, params}.</li>
 * <li>POST /ho/returns/live (a ReturnCopyDTO): 200 {documentNumber, accepted}; 400, 403, 404, 409 {error, code, params}.</li>
 * </ul>
 * The codes: HoForeignReturnsService.
 */
@RestController
@RequestMapping("ho")
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HeadOfficeForeignReturnsAPI {

	private final HoForeignReturnsService service;

	public HeadOfficeForeignReturnsAPI(HoForeignReturnsService service) {
		this.service = service;
	}

	/** A number may hold a dot (a DEFAULT_LOCATION typed with one): the whole path segment is the number. */
	@GetMapping("/tickets/{number:.+}")
	public ResponseEntity<?> ticket(@AuthenticationPrincipal Store store, @PathVariable String number) {
		try {
			return ResponseEntity.ok(service.ticket(store, number));
		} catch (ForeignReturnRefusal refusal) {
			return ResponseEntity.status(refusal.getStatus()).body(refusal.body());
		}
	}

	@PostMapping("/returns/live")
	public ResponseEntity<?> liveReturn(@AuthenticationPrincipal Store store,
			@RequestBody(required = false) ReturnCopyDTO copy) {
		try {
			return ResponseEntity.ok(service.liveReturn(store, copy));
		} catch (ForeignReturnRefusal refusal) {
			return ResponseEntity.status(refusal.getStatus()).body(refusal.body());
		}
	}
}
