package com.digithink.zsretail.store.seller.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionNumbers;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.store.seller.SellerRefusal;
import com.digithink.zsretail.store.seller.model.Seller;
import com.digithink.zsretail.store.seller.repository.SellerRepository;

/**
 * 3.7.0, sellers B3 (docs/modules/sellers.md): the Sellers page. A seller has a code (A-Z, 0-9, "-", upper-cased,
 * unique), a name, a card made by the server (SellerCards: VND-000001...) and active. Decision 7: a seller a ticket line
 * names is deactivated, never deleted, and keeps its code (the report and the head office copies read it); its name may
 * change. A lost card is replaced by a new number (the old one no longer reads). Each gesture in the event log.
 * Only with seller.enabled=true on a store (Installation.SELLER: off, no bean, the API answers 404).
 */
@Service
@ConditionalOnInstallation(Installation.SELLER)
public class SellerService {

	/** A seller as the page and the till read it. */
	public static final class Form {
		public String code;
		public String name;
	}

	@Autowired
	private SellerRepository sellers;

	@Autowired
	private SalesLineRepository lines;

	@Autowired
	private SellerCards cards;

	@Autowired
	private SellerEvents events;

	/** The page's list: active first, then by name; each with used (a ticket line names it). */
	public List<Map<String, Object>> list() {
		List<Seller> all = sellers.findAllForList();
		Set<Long> used = used(all);
		List<Map<String, Object>> out = new ArrayList<>();
		for (Seller s : all) {
			out.add(view(s, used.contains(s.getId())));
		}
		return out;
	}

	public Map<String, Object> get(long id) {
		Seller s = seller(id);
		return view(s, lines.existsBySellerId(s.getId()));
	}

	/** The till's list: the active sellers, {id, code, name, cardNumber}, by name. */
	public List<Map<String, Object>> till() {
		List<Map<String, Object>> out = new ArrayList<>();
		for (Seller s : sellers.findActive()) {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", s.getId());
			m.put("code", s.getCode());
			m.put("name", s.getName());
			m.put("cardNumber", s.getCardNumber());
			out.add(m);
		}
		return out;
	}

	@Transactional
	public synchronized Map<String, Object> create(Form form, String user) {
		Form f = form == null ? new Form() : form;
		String code = code(f.code);
		String name = name(f.name);
		codeFree(code, null);
		Seller s = new Seller();
		s.setCode(code);
		s.setName(name);
		s.setCardNumber(cards.next());
		s.setActive(true);
		s.setCreatedBy(user);
		s.setUpdatedBy(user);
		s = sellers.save(s);
		events.created(s);
		return view(s, false);
	}

	@Transactional
	public Map<String, Object> update(long id, Form form, String user) {
		Form f = form == null ? new Form() : form;
		Seller s = seller(id);
		Map<String, String> before = SellerEvents.describe(s);
		String code = code(f.code);
		String name = name(f.name);
		boolean used = lines.existsBySellerId(s.getId());
		if (!code.equals(s.getCode())) {
			if (used) {
				throw SellerRefusal.conflict(SellerRefusal.CODE_FIXED, "The seller " + s.getCode() + " is named by ticket"
						+ " lines: its code stays (the report and the head office copies read it); its name may change.",
						"code", s.getCode());
			}
			codeFree(code, s.getId());
		}
		s.setCode(code);
		s.setName(name);
		s.setUpdatedBy(user);
		s = sellers.save(s);
		events.updated(before, s);
		return view(s, used);
	}

	@Transactional
	public Map<String, Object> setActive(long id, boolean active, String user) {
		Seller s = seller(id);
		boolean was = !Boolean.FALSE.equals(s.getActive());
		if (was != active) {
			s.setActive(active);
			s.setUpdatedBy(user);
			s = sellers.save(s);
			events.activeChanged(s, active);
		}
		return view(s, lines.existsBySellerId(s.getId()));
	}

	/** A new card (a lost one): the next number of the range; the old number no longer reads. */
	@Transactional
	public synchronized Map<String, Object> newCard(long id, String user) {
		Seller s = seller(id);
		String before = s.getCardNumber();
		s.setCardNumber(cards.next());
		s.setUpdatedBy(user);
		s = sellers.save(s);
		events.cardReplaced(s, before);
		return view(s, lines.existsBySellerId(s.getId()));
	}

	/** Only a seller no ticket line names (decision 7: a used one is deactivated). */
	@Transactional
	public void delete(long id) {
		Seller s = seller(id);
		if (lines.existsBySellerId(s.getId())) {
			throw SellerRefusal.conflict(SellerRefusal.USED, "The seller " + s.getCode() + " is named by ticket lines:"
					+ " deactivate it, it is never deleted.", "code", s.getCode());
		}
		sellers.delete(s);
		events.deleted(s);
	}

	private Seller seller(long id) {
		return sellers.findById(id).orElseThrow(() -> SellerRefusal.notFound(id));
	}

	private Set<Long> used(List<Seller> all) {
		List<Long> ids = new ArrayList<>();
		all.forEach(s -> ids.add(s.getId()));
		Set<Long> used = new HashSet<>();
		for (int i = 0; i < ids.size(); i += 1000) { // SQL Server: at most 2,100 parameters
			used.addAll(lines.usedSellerIds(ids.subList(i, Math.min(ids.size(), i + 1000))));
		}
		return ids.isEmpty() ? Collections.emptySet() : used;
	}

	private void codeFree(String code, Long self) {
		sellers.findByCode(code).filter(other -> !other.getId().equals(self)).ifPresent(other -> {
			throw SellerRefusal.conflict(SellerRefusal.CODE_TAKEN, "The code " + code + " is already the seller "
					+ other.getName() + "'s.", "code", code, "name", other.getName());
		});
	}

	/** Trimmed, upper-cased; A-Z, 0-9 and "-"; at most 20 characters. */
	static String code(String value) {
		String code = ConventionNumbers.normalise(value);
		if (code == null) {
			throw SellerRefusal.badRequest(SellerRefusal.CODE_REQUIRED, "A seller needs its code.");
		}
		if (code.length() > Seller.CODE_LENGTH) {
			throw SellerRefusal.badRequest(SellerRefusal.CODE_TOO_LONG, "A seller's code has at most " + Seller.CODE_LENGTH
					+ " characters.", "max", Seller.CODE_LENGTH);
		}
		if (!ConventionNumbers.wellFormed(code)) {
			throw SellerRefusal.badRequest(SellerRefusal.CODE_INVALID, "A seller's code may only hold the letters A to Z,"
					+ " the digits 0 to 9 and '-'.", "code", code);
		}
		return code;
	}

	/** Trimmed; required; at most 100 characters. */
	static String name(String value) {
		String name = value == null ? "" : value.trim();
		if (name.isEmpty()) {
			throw SellerRefusal.badRequest(SellerRefusal.NAME_REQUIRED, "A seller needs its name.");
		}
		if (name.length() > Seller.NAME_LENGTH) {
			throw SellerRefusal.badRequest(SellerRefusal.NAME_TOO_LONG, "A seller's name has at most " + Seller.NAME_LENGTH
					+ " characters.", "max", Seller.NAME_LENGTH);
		}
		return name;
	}

	/** {id, code, name, cardNumber, active, used}. */
	static Map<String, Object> view(Seller s, boolean used) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", s.getId());
		m.put("code", s.getCode());
		m.put("name", s.getName());
		m.put("cardNumber", s.getCardNumber());
		m.put("active", !Boolean.FALSE.equals(s.getActive()));
		m.put("used", used);
		return m;
	}
}
