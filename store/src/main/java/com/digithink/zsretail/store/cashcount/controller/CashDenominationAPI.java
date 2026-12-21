package com.digithink.zsretail.store.cashcount.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.cashcount.CashCountRefusal;
import com.digithink.zsretail.store.cashcount.service.CashDenominations;

/**
 * 3.11.0 (docs/modules/cash-count.md): the store's notes and coins, under "Saisie des espèces" of the General setup page. A
 * store only.
 * <ul>
 * <li>GET /cash-denominations (any logged user): the whole list, [{type: NOTE | COIN, value, active}], in its order;</li>
 * <li>PUT /cash-denominations (the page's right, read:admin-general-setup: who may change CASH_COUNT_INPUT may change the
 * list): the same form, the new list in its new order; nothing is deleted (CashDenominations.change).</li>
 * </ul>
 * A refusal is 400 {error, code, params}; 403 CASH_DENOMINATIONS_FORBIDDEN without the right. The till reads the active
 * lines in GET /config (cashDenominations): the login page counts too, with nobody signed in.
 */
@RestController
@RequestMapping("cash-denominations")
public class CashDenominationAPI {

	static final String RIGHT = "read:admin-general-setup";

	private final CashDenominations denominations;
	private final CurrentUserProvider users;

	public CashDenominationAPI(CashDenominations denominations, CurrentUserProvider users) {
		this.denominations = denominations;
		this.users = users;
	}

	@GetMapping
	public List<CashDenominations.Line> list() {
		return denominations.list();
	}

	@PutMapping
	public ResponseEntity<?> change(@RequestBody List<CashDenominations.Line> lines) {
		if (!users.currentUserHasPermission(RIGHT)) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new CashCountRefusal("CASH_DENOMINATIONS_FORBIDDEN",
					"The list of notes and coins needs the permission " + RIGHT + ".", "permission", RIGHT).body());
		}
		try {
			return ResponseEntity.ok(denominations.change(lines, users.getCurrentUserName()));
		} catch (CashCountRefusal refused) {
			return ResponseEntity.badRequest().body(refused.body());
		}
	}
}
