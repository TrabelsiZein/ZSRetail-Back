package com.digithink.zsretail.core.controller;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.dto.CreateLoyaltyMemberRequestDTO;
import com.digithink.zsretail.core.dto.LoyaltyAdjustmentRequestDTO;
import com.digithink.zsretail.core.dto.LoyaltyConfigDTO;
import com.digithink.zsretail.core.dto.LoyaltyMemberDTO;
import com.digithink.zsretail.core.dto.LoyaltyMemberSearchDTO;
import com.digithink.zsretail.core.dto.LoyaltyProgramDTO;
import com.digithink.zsretail.core.dto.LoyaltyTransactionDTO;
import com.digithink.zsretail.core.exception.LoyaltyLevelRefusal;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.LoyaltyCardException;
import com.digithink.zsretail.core.service.LoyaltyCardRefusal;
import com.digithink.zsretail.core.service.LoyaltyMemberNetwork;
import com.digithink.zsretail.core.service.LoyaltyService;

import lombok.extern.log4j.Log4j2;

@RestController
@RequestMapping("loyalty")
@Log4j2
public class LoyaltyAPI {

	@Autowired
	private LoyaltyService loyaltyService;

	@Autowired
	private CurrentUserProvider currentUserProvider;

	/**
	 * Head office plan, step 4: present only on a store whose loyalty is owned by its head office. Then enrolling checks
	 * the phone across the network first, member changes and (step 5) manual point adjustments go through the head
	 * office, and the program is refused here (409). Null otherwise: every endpoint works as before.
	 */
	@Autowired(required = false)
	private LoyaltyMemberNetwork network;

	// ───────────────────────────────────────────────────────────────
	// Config
	// ───────────────────────────────────────────────────────────────

	@GetMapping("/config")
	public ResponseEntity<LoyaltyConfigDTO> getConfig() {
		return ResponseEntity.ok(loyaltyService.getLoyaltyConfig());
	}

	// ───────────────────────────────────────────────────────────────
	// Members — POS + Admin
	// ───────────────────────────────────────────────────────────────

	/**
	 * The POS member search. 3.7.0 (loyalty members step 1): {members, truncated, exactCard, limit}
	 * (LoyaltyMemberSearchDTO; before, the list alone): a whole card number answers its member alone, a search at most
	 * LoyaltyService.SEARCH_LIMIT members. Fewer than 2 characters: no member, as before.
	 */
	@GetMapping("/member/search")
	public ResponseEntity<?> searchMembers(@RequestParam String q) {
		try {
			if (q == null || q.trim().length() < 2) {
				return ResponseEntity.ok(LoyaltyMemberSearchDTO.none(LoyaltyService.SEARCH_LIMIT));
			}
			return ResponseEntity.ok(loyaltyService.searchMembers(q.trim()));
		} catch (Exception e) {
			log.error("Error searching loyalty members", e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	@GetMapping("/member/by-card/{cardNumber}")
	public ResponseEntity<?> getMemberByCardNumber(@PathVariable String cardNumber) {
		return loyaltyService.getMemberByCardNumber(cardNumber)
				.<ResponseEntity<?>>map(ResponseEntity::ok)
				.orElse(ResponseEntity.notFound().build());
	}

	@PostMapping("/member")
	public ResponseEntity<?> createMember(@RequestBody CreateLoyaltyMemberRequestDTO request) {
		try {
			if (request.getFirstName() == null || request.getFirstName().isBlank()) {
				return ResponseEntity.badRequest().body(Map.of("error", "First name is required"));
			}
			if (request.getLastName() == null || request.getLastName().isBlank()) {
				return ResponseEntity.badRequest().body(Map.of("error", "Last name is required"));
			}
			LoyaltyMemberDTO created = network != null ? network.enrol(request) : loyaltyService.createMember(request);
			return ResponseEntity.ok(created);
		} catch (LoyaltyCardException e) {
			return cardRefusal(e); // 3.7.0: a typed card refused (step 2a)
		} catch (LoyaltyMemberNetwork.PhoneTakenException e) {
			// Loyalty owned by the head office only: the card in fields beside today's message
			// 3.6.0: and its code with the values (the till says it in its own language: serverErrors.<code>)
			Map<String, Object> params = new java.util.LinkedHashMap<>();
			params.put("cardNumber", e.getCardNumber());
			params.put("firstName", e.getFirstName() == null ? "" : e.getFirstName());
			params.put("lastName", e.getLastName() == null ? "" : e.getLastName());
			Map<String, Object> body = new java.util.LinkedHashMap<>();
			body.put("error", e.getMessage());
			body.put("code", e.getCode());
			body.put("params", params);
			body.put("existingCardNumber", e.getCardNumber());
			body.put("existingCardActive", e.isCardActive());
			return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
		} catch (LoyaltyMemberNetwork.NetworkException e) {
			return networkRefusal(e); // enrol switch: 503 when the head office did not answer the phone check
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("Error creating loyalty member", e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	// ───────────────────────────────────────────────────────────────
	// Members — Admin only
	// ───────────────────────────────────────────────────────────────

	@GetMapping("/members")
	public ResponseEntity<?> getMembers(
			@RequestParam(defaultValue = "") String search,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size,
			@RequestParam(required = false) String consent,
			@RequestParam(required = false) String level,
			@RequestParam(defaultValue = "false") boolean noLevel,
			@RequestParam(required = false) String status) {
		try {
			// 3.3.0, communication step 5: consent=yes / no filters the members on their consent to receive messages
			Boolean withConsent = "yes".equalsIgnoreCase(consent) ? Boolean.TRUE
					: "no".equalsIgnoreCase(consent) ? Boolean.FALSE : null;
			// 3.8.0, loyalty member levels F2: level=<name> or noLevel=true, only while the active programme's levels
			// are on (off: no filter, and the answer holds nothing of the levels, as in 3.7.0)
			List<String> levels = loyaltyService.activeLevelNames();
			PageRequest pageRequest = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
			// 3.8.0, F3: status=active / inactive filters the cards in the query (before: the page filtered what it read)
			Boolean active = "active".equalsIgnoreCase(status) ? Boolean.TRUE
					: "inactive".equalsIgnoreCase(status) ? Boolean.FALSE : null;
			Page<LoyaltyMemberDTO> result = levels == null
					? loyaltyService.getMembersPage(search, withConsent, null, false, active, pageRequest)
					: loyaltyService.getMembersPage(search, withConsent, level, noLevel, active, pageRequest);

			Map<String, Object> response = new HashMap<>();
			response.put("consentCount", loyaltyService.countMembersWithConsent()); // 3.3.0: every member with consent
			if (levels != null) {
				response.put("levels", levels); // 3.8.0: the filter's choices, by starting points
				response.put("levelCounts", loyaltyService.levelCounts(levels)); // 3.8.0: every member, per level
			}
			response.put("content", result.getContent());
			response.put("totalElements", result.getTotalElements());
			response.put("totalPages", result.getTotalPages());
			response.put("currentPage", page);
			response.put("pageSize", size);

			return ResponseEntity.ok(response);
		} catch (Exception e) {
			log.error("Error fetching loyalty members", e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	@GetMapping("/member/{id}")
	public ResponseEntity<?> getMemberById(@PathVariable Long id) {
		return loyaltyService.getMemberById(id)
				.<ResponseEntity<?>>map(ResponseEntity::ok)
				.orElse(ResponseEntity.notFound().build());
	}

	@PutMapping("/member/{id}")
	public ResponseEntity<?> updateMember(@PathVariable Long id, @RequestBody CreateLoyaltyMemberRequestDTO request) {
		try {
			LoyaltyMemberDTO updated = network != null ? network.edit(id, request)
					: loyaltyService.updateMember(id, request);
			return ResponseEntity.ok(updated);
		} catch (LoyaltyCardException e) {
			return cardRefusal(e); // 3.7.0: another card than the member's own
		} catch (LoyaltyMemberNetwork.NetworkException e) {
			return networkRefusal(e);
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("Error updating loyalty member", e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	@PutMapping("/member/{id}/toggle-active")
	public ResponseEntity<?> toggleMemberActive(@PathVariable Long id) {
		try {
			LoyaltyMemberDTO updated = network != null ? network.toggleActive(id) : loyaltyService.toggleMemberActive(id);
			return ResponseEntity.ok(updated);
		} catch (LoyaltyMemberNetwork.NetworkException e) {
			return networkRefusal(e);
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("Error toggling loyalty member active", e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	@PutMapping("/member/{id}/link-customer")
	public ResponseEntity<?> linkCustomer(@PathVariable Long id,
			@RequestBody Map<String, Long> body) {
		try {
			Long customerId = body.get("customerId");
			LoyaltyMemberDTO updated = network != null ? network.linkCustomer(id, customerId)
					: loyaltyService.linkCustomer(id, customerId);
			return ResponseEntity.ok(updated);
		} catch (LoyaltyMemberNetwork.NetworkException e) {
			return networkRefusal(e);
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("Error linking customer to loyalty member", e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	@GetMapping("/member/{id}/transactions")
	public ResponseEntity<?> getTransactions(
			@PathVariable Long id,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "50") int size) {
		try {
			Page<LoyaltyTransactionDTO> txPage = loyaltyService.getTransactionHistory(
					id, PageRequest.of(page, size));

			Map<String, Object> response = new HashMap<>();
			response.put("content", txPage.getContent());
			response.put("totalElements", txPage.getTotalElements());
			response.put("totalPages", txPage.getTotalPages());
			response.put("currentPage", page);

			return ResponseEntity.ok(response);
		} catch (Exception e) {
			log.error("Error fetching loyalty transactions for member {}", id, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	@PostMapping("/member/{id}/adjust")
	public ResponseEntity<?> adjustPoints(
			@PathVariable Long id,
			@RequestBody LoyaltyAdjustmentRequestDTO request) {
		try {
			if (request.getDelta() == null || request.getDelta() == 0) {
				return ResponseEntity.badRequest().body(Map.of("error", "Delta cannot be zero"));
			}
			if (request.getReason() == null || request.getReason().isBlank()) {
				return ResponseEntity.badRequest().body(Map.of("error", "Reason is required"));
			}
			String adjustedBy = currentUserProvider.getCurrentUser() != null
					? currentUserProvider.getCurrentUser().getUsername()
					: "admin";
			// Step 5: loyalty owned by the head office: through it (403 without canAdjustPoints, 503 unreachable)
			LoyaltyMemberDTO updated = network != null
					? network.adjust(id, request.getDelta(), request.getReason(), adjustedBy)
					: loyaltyService.adjustPoints(id, request.getDelta(), request.getReason(), adjustedBy);
			return ResponseEntity.ok(updated);
		} catch (LoyaltyMemberNetwork.NetworkException e) {
			return networkRefusal(e);
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("Error adjusting loyalty points for member {}", id, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	// ───────────────────────────────────────────────────────────────
	// All Transactions — Admin page
	// ───────────────────────────────────────────────────────────────

	@GetMapping("/transactions")
	public ResponseEntity<?> getAllTransactions(
			@RequestParam(required = false) String type,
			@RequestParam(required = false) String dateFrom,
			@RequestParam(required = false) String dateTo,
			@RequestParam(required = false) Long memberId,
			@RequestParam(required = false) String search,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		try {
			Page<LoyaltyTransactionDTO> txPage = loyaltyService.getAllTransactionsFiltered(
					type, dateFrom, dateTo, memberId, search,
					PageRequest.of(page, size));

			Map<String, Object> response = new HashMap<>();
			response.put("content", txPage.getContent());
			response.put("totalElements", txPage.getTotalElements());
			response.put("totalPages", txPage.getTotalPages());
			response.put("currentPage", page);
			return ResponseEntity.ok(response);
		} catch (Exception e) {
			log.error("Error fetching loyalty transactions", e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	// ───────────────────────────────────────────────────────────────
	// Programs — Admin only
	// ───────────────────────────────────────────────────────────────

	@GetMapping("/programs")
	public ResponseEntity<?> getPrograms() {
		try {
			return ResponseEntity.ok(loyaltyService.getAllPrograms());
		} catch (Exception e) {
			log.error("Error fetching loyalty programs", e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	@PostMapping("/programs")
	public ResponseEntity<?> createProgram(@RequestBody LoyaltyProgram newProgram) {
		if (network != null) {
			return headOfficeOnly(LoyaltyMemberNetwork.PROGRAM_AT_HEAD_OFFICE);
		}
		try {
			if (newProgram.getName() == null || newProgram.getName().isBlank()) {
				return ResponseEntity.badRequest().body(Map.of("error", "Program name is required"));
			}
			if (newProgram.getProgramCode() == null || newProgram.getProgramCode().isBlank()) {
				// Auto-generate code if not provided
				newProgram.setProgramCode("PROG-" + LocalDate.now().getYear() + "-" + System.currentTimeMillis() % 10000);
			}
			LoyaltyProgramDTO created = loyaltyService.activateNewProgram(newProgram);
			return ResponseEntity.status(HttpStatus.CREATED).body(created);
		} catch (LoyaltyLevelRefusal e) {
			return ResponseEntity.badRequest().body(e.body()); // 3.8.0: the levels refused, {error, code, params}
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("Error creating loyalty program", e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	@PutMapping("/programs/{id}")
	public ResponseEntity<?> updateProgram(@PathVariable Long id, @RequestBody LoyaltyProgram patch) {
		if (network != null) {
			return headOfficeOnly(LoyaltyMemberNetwork.PROGRAM_AT_HEAD_OFFICE);
		}
		try {
			LoyaltyProgramDTO updated = loyaltyService.updateProgram(id, patch);
			return ResponseEntity.ok(updated);
		} catch (LoyaltyLevelRefusal e) {
			return ResponseEntity.badRequest().body(e.body()); // 3.8.0: the levels refused, {error, code, params}
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("Error updating loyalty program {}", id, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	@DeleteMapping("/programs/{id}")
	public ResponseEntity<?> deleteProgram(@PathVariable Long id) {
		if (network != null) {
			return headOfficeOnly(LoyaltyMemberNetwork.PROGRAM_AT_HEAD_OFFICE);
		}
		try {
			loyaltyService.deleteProgram(id);
			return ResponseEntity.noContent().build();
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("Error deleting loyalty program {}", id, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}

	/**
	 * 3.8.0, loyalty member levels: a body Jackson could not read. A level's starting points or the levels' validity
	 * that is not a whole number is refused while the JSON is read (LoyaltyLevelNumbers): 400 {error, code, params}, as
	 * the other level refusals. Any other unreadable body: the same exception thrown again, so Spring answers it as before
	 * (its default 400; a handler that throws the exception it was given is passed over without a warning).
	 */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<?> unreadable(HttpMessageNotReadableException e) {
		for (Throwable cause = e; cause != null && cause.getCause() != cause; cause = cause.getCause()) {
			if (cause instanceof LoyaltyLevelRefusal) {
				return ResponseEntity.badRequest().body(((LoyaltyLevelRefusal) cause).body());
			}
		}
		throw e;
	}

	/**
	 * 3.7.0, loyalty members step 2a: a card number refused: its status, {error, code, params, field: cardNumber} (the
	 * front shows serverErrors.&lt;code&gt; beside the card field).
	 */
	private static ResponseEntity<?> cardRefusal(LoyaltyCardException e) {
		LoyaltyCardRefusal refusal = e.getRefusal();
		Map<String, Object> body = new java.util.LinkedHashMap<>();
		body.put("error", refusal.getMessage());
		body.put("code", refusal.getCode());
		body.put("params", refusal.getParams());
		body.put("field", "cardNumber");
		return ResponseEntity.status(refusal.getStatus()).body(body);
	}

	/** Step 4: a member change refused by (or without) the head office, with its status. */
	private static ResponseEntity<?> networkRefusal(LoyaltyMemberNetwork.NetworkException e) {
		// 3.6.0: a refusal with a code also sends it (the front's serverErrors.<code>); the English text kept beside it
		return ResponseEntity.status(e.getStatus()).body(e.getCode() == null ? Map.of("error", e.getMessage())
				: Map.of("error", e.getMessage(), "code", e.getCode()));
	}

	/** Step 4: a write the head office owns (program, manual point adjustment): 409. */
	private static ResponseEntity<?> headOfficeOnly(String message) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", message));
	}

	@PostMapping("/programs/{id}/deactivate")
	public ResponseEntity<?> deactivateProgram(@PathVariable Long id) {
		if (network != null) {
			return headOfficeOnly(LoyaltyMemberNetwork.PROGRAM_AT_HEAD_OFFICE);
		}
		try {
			LoyaltyProgramDTO updated = loyaltyService.deactivateProgram(id);
			return ResponseEntity.ok(updated);
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("Error deactivating loyalty program {}", id, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", e.getMessage()));
		}
	}
}
