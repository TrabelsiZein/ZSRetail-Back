package com.digithink.zsretail.headoffice.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.enumeration.ConventionCardStatus;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.convention.service.ConventionHeadOfficeHooks;
import com.digithink.zsretail.core.link.dto.ConventionCardCopyDTO;
import com.digithink.zsretail.core.link.dto.ConventionCopyDTO;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.headoffice.model.Store;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * 3.6.0, conventions step 6, part D1 (docs/roadmap/conventions.md, "Step 6"): the conventions of a head office on the
 * copies down mechanism, domain CONVENTIONS. A convention and its cards go to every store (no store choice on a
 * convention: the store choice stays on the promotion), as their own records: CONV:&lt;code&gt;
 * ({@link ConventionCopyDTO}) and CARD:&lt;number&gt; ({@link ConventionCardCopyDTO}: no phone, no exported_at).
 * <ul>
 * <li>The provider of the domain on every head office, the module on or off (decision 2 of the second half: a store
 * whose module is on never meets a 404 at each pull; off, the tables answer nothing new).</li>
 * <li>The hooks of the conventions' services (only where the module is on: they exist then): every change in the
 * change's transaction; the cards in one bulk record ({@link CopiesDownFeed#recordChanges}: one update of the
 * domain's sequence, never one per card).</li>
 * <li>The startup backfill: the conventions first, then their cards, each in creation order.</li>
 * </ul>
 * Only the head office reads this domain; a store pulls it from part D2.
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class HoConventionService implements DownDomainProvider, ConventionHeadOfficeHooks {

	/** The copies: dates as ISO strings (2026-12-01). */
	static final ObjectMapper COPY_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
			.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

	private final ConventionRepository conventions;
	private final ConventionCardRepository cards;

	/** Looked up at the call: the feed itself collects the providers, this one included. */
	private final Supplier<CopiesDownFeed> feed;

	@Autowired
	public HoConventionService(ConventionRepository conventions, ConventionCardRepository cards,
			ObjectProvider<CopiesDownFeed> feed) {
		this(conventions, cards, (Supplier<CopiesDownFeed>) feed::getObject);
	}

	/** With given collaborators: used by the tests. */
	public HoConventionService(ConventionRepository conventions, ConventionCardRepository cards,
			Supplier<CopiesDownFeed> feed) {
		this.conventions = conventions;
		this.cards = cards;
		this.feed = feed;
	}

	// ─── Copies down ─────────────────────────────────────────────

	@Override
	public DataDomain getDomain() {
		return DataDomain.CONVENTIONS;
	}

	/**
	 * The conventions and cards asked for, by record code; any other code (a convention deleted, a code of another
	 * kind) is answered as removed by the feed. Every store gets the same copies.
	 */
	@Override
	public Map<String, JsonNode> load(Store store, List<String> codes) {
		List<String> conventionCodes = new ArrayList<>();
		List<String> cardNumbers = new ArrayList<>();
		for (String code : codes) {
			if (code.startsWith(ConventionCopyDTO.CODE_PREFIX)) {
				conventionCodes.add(code.substring(ConventionCopyDTO.CODE_PREFIX.length()));
			} else if (code.startsWith(ConventionCardCopyDTO.CODE_PREFIX)) {
				cardNumbers.add(code.substring(ConventionCardCopyDTO.CODE_PREFIX.length()));
			}
		}
		Map<String, JsonNode> copies = new LinkedHashMap<>();
		if (!conventionCodes.isEmpty()) {
			for (Convention convention : conventions.findByCodeIn(conventionCodes)) {
				copies.put(ConventionCopyDTO.recordCode(convention.getCode()),
						COPY_MAPPER.valueToTree(ConventionCopyDTO.of(convention)));
			}
		}
		if (!cardNumbers.isEmpty()) {
			for (Object[] row : cards.copiesOf(cardNumbers)) {
				ConventionCardCopyDTO copy = new ConventionCardCopyDTO((String) row[0], (String) row[1],
						(ConventionCardStatus) row[2], (String) row[3], (String) row[4]);
				copies.put(ConventionCardCopyDTO.recordCode(copy.getCardNumber()), COPY_MAPPER.valueToTree(copy));
			}
		}
		return copies;
	}

	/** Every convention, then every card, each for every store, in creation order. */
	@Override
	public Map<String, StoreTargets> currentTargets() {
		Map<String, StoreTargets> result = new LinkedHashMap<>();
		for (String code : conventions.allCodes()) {
			result.put(ConventionCopyDTO.recordCode(code), StoreTargets.all());
		}
		for (String number : cards.allNumbers()) {
			result.put(ConventionCardCopyDTO.recordCode(number), StoreTargets.all());
		}
		return result;
	}

	// ─── Hooks of the conventions' services ──────────────────────

	@Override
	public void conventionChanged(String code) {
		feed.get().recordChange(DataDomain.CONVENTIONS, ConventionCopyDTO.recordCode(code), StoreTargets.all());
	}

	@Override
	public void cardsChanged(Collection<String> cardNumbers) {
		if (cardNumbers == null || cardNumbers.isEmpty()) {
			return;
		}
		feed.get().recordChanges(DataDomain.CONVENTIONS,
				cardNumbers.stream().map(ConventionCardCopyDTO::recordCode).collect(Collectors.toList()),
				StoreTargets.all());
	}
}
