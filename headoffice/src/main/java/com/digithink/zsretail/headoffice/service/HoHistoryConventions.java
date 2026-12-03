package com.digithink.zsretail.headoffice.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionNumbers;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;

/**
 * 3.6.0, conventions step 5, part B5 (docs/modules/conventions.md, "The convention in the histories (parts B5 and
 * F4)"): the convention in the head office's history. The tickets history's "Convention" filter (its choices, the
 * head office's conventions by code: the copies carry the code, never an id) and the detail's line of a ticket or a
 * return copy (its convention's code and name, the card masked as the store's detail shows it, never the whole
 * number). The choices are empty with the module off (the page hides the filter); a copy's line is read whatever the
 * switch, as the store's detail (C5): the page decides what it shows.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoHistoryConventions {

	private final ConventionRepository conventions;
	private final BooleanSupplier enabled;

	@Autowired
	public HoHistoryConventions(ConventionRepository conventions, ApplicationModeService mode) {
		this(conventions, mode::isConventionEnabled);
	}

	/** With given collaborators: the tests. */
	HoHistoryConventions(ConventionRepository conventions, BooleanSupplier enabled) {
		this.conventions = conventions;
		this.enabled = enabled;
	}

	/** The filter's choices: [{code, name}] of every convention of the head office (any state), by code; none when off. */
	@Transactional(readOnly = true)
	public List<Map<String, Object>> options() {
		List<Map<String, Object>> options = new ArrayList<>();
		if (!enabled.getAsBoolean()) {
			return options;
		}
		for (Convention c : conventions.findAll(Sort.by("code"))) {
			Map<String, Object> option = new LinkedHashMap<>();
			option.put("code", c.getCode());
			option.put("name", c.getName());
			options.add(option);
		}
		return options;
	}

	/**
	 * A copy's convention on its detail: conventionCode, conventionName (null when the code is not one of the head
	 * office's: a store that owns its conventions sends its own codes) and conventionCardMasked. Nothing, and no query,
	 * for a copy without a convention: its detail as before.
	 */
	public void put(Map<String, Object> detail, String code, String cardNumber) {
		if (code == null) {
			return;
		}
		detail.put("conventionCode", code);
		detail.put("conventionName", conventions.findByCode(code).map(Convention::getName).orElse(null));
		detail.put("conventionCardMasked", ConventionNumbers.masked(cardNumber));
	}
}
