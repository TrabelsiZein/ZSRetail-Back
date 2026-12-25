package com.digithink.zsretail.store.holink.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.PromotionCopyDTO;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemCategory;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSection;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.PromotionScope;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.repository.ItemCategoryRepository;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.ItemSectionRepository;
import com.digithink.zsretail.core.repository.ItemSubFamilyRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.service.PromotionService;
import com.digithink.zsretail.core.service.PromotionTargetRule;
import com.digithink.zsretail.store.holink.dto.DownApplyResult;
import com.digithink.zsretail.store.holink.enumeration.DownRecordStatus;
import com.digithink.zsretail.store.holink.model.DownRecord;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import lombok.extern.log4j.Log4j2;

/**
 * Head office plan, task 3.3: the store side of the promotions on the copies down mechanism. Exists only when
 * promotions are owned by the head office. A received promotion is saved by its code with origin HEAD_OFFICE, its
 * codes resolved to this store's records, with the normalisation of {@link PromotionService#save} and without the
 * "used promotion" lock. A promotion equal to the one the store has is not written again. The calculation engine is
 * not changed: it reads the promotion table as before. Task 3.5: each received promotion is tracked in hol_down_record
 * (APPLIED, WAITING for a missing target, ERROR) and the ones not applied are retried at every cycle.
 * <p>
 * See docs/modules/head-office.md, "Promotions owned by the head office".
 */
@Component
@ConditionalOnInstallation(Installation.PROMOTIONS_FROM_HEAD_OFFICE)
@Log4j2
public class PromotionDownHandler implements DownHandler {

	static final String CODE_CLASH = "code already used by a local promotion of this store";

	/** Task 3.5: start of the reason of a WAITING promotion, followed by what is missing. */
	static final String NOT_IN_STORE = "not in this store: ";

	static final String NO_CODE = "?";

	static final int TIMEOUT_SECONDS = 15;

	/** The items of a group read at once. */
	static final int CODES_PER_QUERY = 200;

	static final ObjectMapper COPY_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule())
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

	private final PromotionService promotionService;
	private final PromotionRepository promotions;
	private final ItemRepository items;
	private final ItemFamilyRepository families;
	private final ItemSubFamilyRepository subFamilies;
	/** 3.1.0 (ZEN): the catégories and sections the head office copies to this store. */
	private final ItemCategoryRepository categories;
	private final ItemSectionRepository sections;
	private final TransactionOperations transactions;
	private final DownRecordLog records;

	/** Codes applied by the pulls of the current cycle: the retry that follows skips them. ho-link thread only. */
	private final Set<String> appliedThisCycle = new HashSet<>();

	@Autowired
	public PromotionDownHandler(PromotionService promotionService, PromotionRepository promotions,
			ItemRepository items, ItemFamilyRepository families, ItemSubFamilyRepository subFamilies,
			ItemCategoryRepository categories, ItemSectionRepository sections, DownRecordLog records,
			PlatformTransactionManager transactionManager) {
		this(promotionService, promotions, items, families, subFamilies, categories, sections, records,
				timed(transactionManager));
	}

	/** With given transactions: used by the tests. */
	public PromotionDownHandler(PromotionService promotionService, PromotionRepository promotions,
			ItemRepository items, ItemFamilyRepository families, ItemSubFamilyRepository subFamilies,
			ItemCategoryRepository categories, ItemSectionRepository sections, DownRecordLog records,
			TransactionOperations transactions) {
		this.records = records;
		this.promotionService = promotionService;
		this.promotions = promotions;
		this.items = items;
		this.families = families;
		this.subFamilies = subFamilies;
		this.categories = categories;
		this.sections = sections;
		this.transactions = transactions;
	}

	/**
	 * 3.6.0, conventions step 6, part D4: the store's conventions, to link a reserved promotion by its convention's code
	 * (core: on every store); none in the tests built without it: a reserved copy then waits, never applied as public.
	 */
	private ConventionRepository conventions;

	@Autowired(required = false)
	public void setConventions(ConventionRepository conventions) {
		this.conventions = conventions;
	}

	private static TransactionTemplate timed(PlatformTransactionManager transactionManager) {
		TransactionTemplate template = new TransactionTemplate(transactionManager);
		template.setTimeout(TIMEOUT_SECONDS);
		return template;
	}

	@Override
	public DataDomain getDomain() {
		return DataDomain.PROMOTIONS;
	}

	/** Promotions owned by the head office: the local ones are set inactive, kept, origin unchanged. */
	@Override
	public int deactivateLocal() {
		Integer count = transactions.execute(status -> {
			List<Promotion> local = promotions.findActiveNotFrom(RecordOrigin.HEAD_OFFICE);
			for (Promotion promotion : local) {
				deactivate(promotion);
			}
			return local.size();
		});
		return count == null ? 0 : count;
	}

	/**
	 * Applies each record and tracks it (task 3.5): APPLIED, WAITING (a target is missing) or ERROR, with the copy for
	 * the retries. Applying the same page twice writes nothing.
	 */
	@Override
	public DownApplyResult apply(List<JsonNode> records, List<String> removed) {
		DownApplyResult result = DownApplyResult.none();
		for (JsonNode record : records) {
			String code = codeOf(record);
			String payload = record.toString();
			PromotionCopyDTO copy;
			try {
				copy = COPY_MAPPER.treeToValue(record, PromotionCopyDTO.class);
			} catch (Exception e) {
				failed(code, "unreadable record (" + SalesCopyFinder.cause(e) + ")", payload, result);
				continue;
			}
			if (copy.getCode() == null || copy.getCode().trim().isEmpty()) {
				result.addError(NO_CODE, "record without a code");
				continue;
			}
			appliedThisCycle.add(copy.getCode());
			applyAndTrack(copy, payload, result);
		}
		for (String code : removed) {
			try {
				transactions.executeWithoutResult(status -> remove(code, result));
			} catch (RuntimeException e) {
				result.addError(code, "not removed (" + SalesCopyFinder.cause(e) + ")");
			}
		}
		return result;
	}

	/**
	 * Task 3.5: every cycle, the records WAITING or in ERROR are applied again from the copy last received, without a
	 * new change from the head office; a promotion whose item has arrived applies by itself. The records the pulls of
	 * this cycle just applied are skipped.
	 */
	@Override
	public DownApplyResult retry() {
		DownApplyResult result = DownApplyResult.none();
		try {
			List<DownRecord> rows = transactions.execute(status -> records.toRetry(DataDomain.PROMOTIONS));
			for (DownRecord row : rows == null ? new ArrayList<DownRecord>() : rows) {
				if (appliedThisCycle.contains(row.getRecordCode())) {
					continue;
				}
				PromotionCopyDTO copy;
				try {
					copy = COPY_MAPPER.readValue(row.getPayload(), PromotionCopyDTO.class);
				} catch (Exception e) {
					result.addError(row.getRecordCode(), row.getReason()); // stays as it is until a new copy comes
					continue;
				}
				applyAndTrack(copy, null, result);
			}
		} finally {
			appliedThisCycle.clear();
		}
		return result;
	}

	/** One record in its own transaction with its tracking row; payload null keeps the stored copy (a retry). */
	private void applyAndTrack(PromotionCopyDTO copy, String payload, DownApplyResult result) {
		String code = copy.getCode();
		Outcome outcome;
		try {
			outcome = transactions.execute(status -> {
				Outcome applied = applyCopy(copy);
				records.track(DataDomain.PROMOTIONS, code, copy.getName(), applied.status, applied.reason, applied.info,
						payload);
				return applied;
			});
		} catch (RuntimeException e) {
			failed(code, "not saved (" + SalesCopyFinder.cause(e) + ")", payload, result);
			return;
		}
		switch (outcome.status) {
			case APPLIED:
				if (outcome.written) {
					result.addApplied();
				} else {
					result.addUnchanged();
				}
				break;
			case WAITING:
				result.addWaiting(code, outcome.reason);
				break;
			default:
				result.addError(code, outcome.reason);
		}
	}

	/** An ERROR the record could not even be tried for: tracked in a transaction of its own when possible. */
	private void failed(String code, String reason, String payload, DownApplyResult result) {
		result.addError(code, reason);
		if (NO_CODE.equals(code)) {
			return;
		}
		try {
			transactions.executeWithoutResult(
					status -> records.track(DataDomain.PROMOTIONS, code, null, DownRecordStatus.ERROR, reason, null, payload));
		} catch (RuntimeException e) {
			// the row is written at the next cycle; the error is already counted
		}
	}

	private Outcome applyCopy(PromotionCopyDTO copy) {
		Optional<Promotion> existing = promotions.findByCode(copy.getCode());
		if (existing.isPresent() && !PromotionService.isFromHeadOffice(existing.get())) {
			return new Outcome(DownRecordStatus.ERROR, CODE_CLASH, null, false);
		}
		Resolved resolved = resolve(copy);
		if (!resolved.missing.isEmpty()) {
			// Not applied; a promotion the store already has stops applying until its targets are here
			boolean written = false;
			if (existing.isPresent() && !Boolean.FALSE.equals(existing.get().getActive())) {
				deactivate(existing.get());
				written = true;
			}
			return new Outcome(DownRecordStatus.WAITING, NOT_IN_STORE + String.join(", ", resolved.missing), null,
					written);
		}
		String info = resolved.missingGroupItems.isEmpty() ? null
				: "group items not in this store: " + String.join(", ", resolved.missingGroupItems);
		Promotion candidate = build(copy, resolved, existing.map(Promotion::getId).orElse(null));
		promotionService.normalise(candidate);
		if (existing.isPresent() && copyOf(existing.get()).equals(PromotionCopyDTO.of(candidate))) {
			return new Outcome(DownRecordStatus.APPLIED, null, info, false);
		}
		logNumbersNotHere(copy);
		promotionService.saveReceived(candidate);
		return new Outcome(DownRecordStatus.APPLIED, null, info, true);
	}

	/**
	 * The copy of the store's own row, for the comparison. 3.6.0, D4: a reserved one with its convention's code (read
	 * here; a convention not found gives a code no copy has, so the row is written again, never taken as public).
	 */
	private PromotionCopyDTO copyOf(Promotion stored) {
		if (stored.getConventionId() != null && stored.getConventionCode() == null) {
			String code = conventions == null ? null : conventions.findById(stored.getConventionId()).map(Convention::getCode)
					.orElse(null);
			stored.setConventionCode(code == null ? "#" + stored.getConventionId() : code);
		}
		return PromotionCopyDTO.of(stored);
	}

	/**
	 * Removed at the head office, or this store taken off: a head office promotion never used in a sale here is
	 * deleted, a used one is set inactive and kept. A local promotion with that code, or no promotion, is left alone.
	 * The tracking row is deleted.
	 */
	private void remove(String code, DownApplyResult result) {
		boolean tracked = records.remove(DataDomain.PROMOTIONS, code);
		Optional<Promotion> existing = promotions.findByCode(code);
		if (!existing.isPresent() || !PromotionService.isFromHeadOffice(existing.get())) {
			if (tracked) {
				result.addRemoved();
			}
			return;
		}
		Promotion promotion = existing.get();
		if (promotionService.getLocalUsageCount(promotion.getId()) == 0) {
			promotions.delete(promotion);
			result.addRemoved();
		} else if (Boolean.FALSE.equals(promotion.getActive())) {
			if (tracked) {
				result.addRemoved();
			} else {
				result.addUnchanged();
			}
		} else {
			deactivate(promotion);
			result.addRemoved();
		}
	}

	/** What applying one copy gave. */
	private static final class Outcome {
		final DownRecordStatus status;
		final String reason;
		final String info;

		/** Something was written to the promotion table. */
		final boolean written;

		Outcome(DownRecordStatus status, String reason, String info, boolean written) {
			this.status = status;
			this.reason = reason;
			this.info = info;
			this.written = written;
		}
	}

	/** active = false only, audited as the head office; nothing else of the promotion changes. */
	private void deactivate(Promotion promotion) {
		promotion.setActive(false);
		promotion.setUpdatedBy(PromotionService.HEAD_OFFICE_USER);
		promotion.setUpdatedAt(LocalDateTime.now());
		promotions.save(promotion);
	}

	/** The codes of the copy resolved to this store's records; what is missing, as "item X", "family Y"... */
	Resolved resolve(PromotionCopyDTO copy) {
		Resolved resolved = new Resolved();
		// 3.6.0, conventions step 6, part D4: reserved to a convention, by its code: the head office's convention at this
		// store (origin HEAD_OFFICE; a local one of that code is not it). Missing: WAITING, never saved as public
		String conventionCode = copy.getConventionCode();
		if (conventionCode != null) {
			Convention convention = conventions == null ? null : conventions.findByCode(conventionCode)
					.filter(c -> c.getOrigin() == RecordOrigin.HEAD_OFFICE).orElse(null);
			if (convention == null) {
				resolved.missing.add("convention " + conventionCode);
			} else {
				resolved.conventionId = convention.getId();
			}
		}
		if (copy.getItemCode() != null) {
			resolved.item = items.findByItemCode(copy.getItemCode()).orElse(null);
			if (resolved.item == null) {
				resolved.missing.add("item " + copy.getItemCode());
			}
		}
		if (copy.getItemFamilyCode() != null) {
			resolved.family = families.findByCode(copy.getItemFamilyCode()).orElse(null);
			if (resolved.family == null) {
				resolved.missing.add("family " + copy.getItemFamilyCode());
			}
		}
		if (copy.getItemSubFamilyCode() != null) {
			resolved.subFamily = subFamilies.findByCode(copy.getItemSubFamilyCode()).orElse(null);
			if (resolved.subFamily == null) {
				resolved.missing.add("sub-family " + copy.getItemSubFamilyCode());
			}
		}
		// 3.1.0 (ZEN): catégorie and section, by code from the tables the head office copies, as the family
		if (copy.getItemCategoryCode() != null) {
			resolved.category = categories.findByCode(copy.getItemCategoryCode()).orElse(null);
			if (resolved.category == null) {
				resolved.missing.add("catégorie " + copy.getItemCategoryCode());
			}
		}
		if (copy.getItemSectionCode() != null) {
			resolved.section = sections.findByCode(copy.getItemSectionCode()).orElse(null);
			if (resolved.section == null) {
				resolved.missing.add("section " + copy.getItemSectionCode());
			}
		}
		if (copy.getGetItemCode() != null) {
			resolved.getItem = items.findByItemCode(copy.getGetItemCode()).orElse(null);
			if (resolved.getItem == null) {
				resolved.missing.add("benefit item " + copy.getGetItemCode());
			}
		}
		if (copy.getGroupItemCodes() != null) {
			Map<String, Item> found = itemsOf(copy.getGroupItemCodes());
			for (String code : copy.getGroupItemCodes()) {
				Item item = found.get(code);
				if (item != null) {
					resolved.groupItems.add(item);
				} else {
					resolved.missingGroupItems.add(code);
				}
			}
			// 3.1.0 (ZEN): a group that also holds ERP item numbers applies without any of its rows
			if (!copy.getGroupItemCodes().isEmpty() && resolved.groupItems.isEmpty() && navItemNos(copy).isEmpty()
					&& copy.getNavItemNo() == null) {
				resolved.missing.add("group items " + String.join(", ", resolved.missingGroupItems));
			}
		}
		return resolved;
	}

	/**
	 * 3.10.0 (ZEN): this store's items of these codes, by code whatever the letter case, as the database compares them. A
	 * group may hold 2,000 items: one query for each took most of the transaction's time (TIMEOUT_SECONDS). Not more codes a
	 * query: SQL Server converts each one (nvarchar to varchar), which costs more in a long list.
	 */
	private Map<String, Item> itemsOf(List<String> codes) {
		Map<String, Item> found = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		for (int from = 0; from < codes.size(); from += CODES_PER_QUERY) {
			for (Item item : items.findByItemCodeIn(codes.subList(from, Math.min(from + CODES_PER_QUERY, codes.size())))) {
				found.put(item.getItemCode(), item);
			}
		}
		return found;
	}

	/** The promotion as the store saves it: every field of the copy, the resolved records, origin HEAD_OFFICE. */
	private static Promotion build(PromotionCopyDTO copy, Resolved resolved, Long id) {
		Promotion promotion = new Promotion();
		promotion.setId(id);
		promotion.setOrigin(RecordOrigin.HEAD_OFFICE);
		promotion.setCode(copy.getCode());
		promotion.setName(copy.getName());
		promotion.setDescription(copy.getDescription());
		promotion.setPromotionType(copy.getPromotionType());
		promotion.setScope(copy.getScope());
		promotion.setItem(resolved.item);
		promotion.setItemFamily(resolved.family);
		promotion.setItemSubFamily(resolved.subFamily);
		promotion.setItemCategory(resolved.category);
		promotion.setItemSection(resolved.section);
		promotion.setGroupItems(new HashSet<>(resolved.groupItems));
		promotion.setGetItem(resolved.getItem);
		// 3.1.0 (ZEN): the ERP item number targets as they are (every variant carrying them at ticket time)
		promotion.setNavItemNo(copy.getNavItemNo());
		promotion.setGetNavItemNo(copy.getGetNavItemNo());
		promotion.setGroupNavItemNos(new HashSet<>(navItemNos(copy)));
		promotion.setMinimumQuantity(copy.getMinimumQuantity());
		promotion.setMinimumAmount(copy.getMinimumAmount());
		promotion.setBenefitType(copy.getBenefitType());
		promotion.setDiscountPercentage(copy.getDiscountPercentage());
		promotion.setDiscountAmount(copy.getDiscountAmount());
		promotion.setFreeQuantity(copy.getFreeQuantity());
		promotion.setStartDate(copy.getStartDate());
		promotion.setEndDate(copy.getEndDate());
		promotion.setRequiresCode(copy.getRequiresCode() == null ? Boolean.FALSE : copy.getRequiresCode());
		promotion.setDayOfWeek(copy.getDayOfWeek());
		promotion.setTimeStart(copy.getTimeStart());
		promotion.setTimeEnd(copy.getTimeEnd());
		promotion.setPriority(copy.getPriority() == null ? 0 : copy.getPriority());
		promotion.setActive(copy.getActive() == null ? Boolean.TRUE : copy.getActive());
		// 3.6.0, D4: reserved to the store's copy of its convention (resolved by code); the code kept for the comparison
		promotion.setConventionId(resolved.conventionId);
		promotion.setConventionCode(resolved.conventionId == null ? null : copy.getConventionCode());
		// 3.10.0: for the loyalty members, with the keys of the chosen levels as they come: a level this store does not hold
		// (yet) matches nobody; absent: for everybody, also a promotion that was for members before
		if (Boolean.TRUE.equals(copy.getMemberOnly())) {
			promotion.setMemberOnly(Boolean.TRUE);
			promotion.setMemberLevelKeys(copy.getMemberLevelKeys());
		}
		// 3.10.0 (ZEN): several targets, or divisions, by their codes as they come (one not in this store yet matches nothing
		// until it is), and the soldé condition; absent: none, as in every copy of before
		promotion.setTargets(PromotionTargetRule.targets(copy.getScope(),
				copy.getTargetCodes() == null ? Collections.emptyList() : copy.getTargetCodes()));
		promotion.setClearanceCondition(copy.getClearanceCondition());
		// 3.11.0 (ZEN): the extra percentage and its days as they come (the head office checked them); absent: none, also on a
		// promotion that had one
		promotion.setExtraDiscountPercentage(copy.getExtraDiscountPercentage());
		promotion.setExtraStartDate(copy.getExtraStartDate());
		promotion.setExtraEndDate(copy.getExtraEndDate());
		// 3.12.0, topic 3: a progressive promotion's steps and what follows the last piece as they come (the head office checked
		// them); absent: none, every other promotion
		promotion.setProgressiveSteps(copy.getProgressiveSteps());
		promotion.setProgressiveAfterLast(copy.getProgressiveAfterLast());
		promotion.setDiscountPerPiece(copy.getDiscountPerPiece()); // 3.12.0, topic 4c; absent: once for the line
		// 3.12.0, the linked offers: the parts by their codes as they come (a code not in this store yet matches nothing until it
		// is) and the gift's label; absent: none, every other promotion
		promotion.setParts(copy.getParts() == null ? new HashSet<>() : new HashSet<>(copy.getParts()));
		promotion.setGiftLabel(copy.getGiftLabel());
		return promotion;
	}

	/** 3.1.0: the group's ERP item numbers of a copy; empty for a copy of before (none) or a null list. */
	private static List<String> navItemNos(PromotionCopyDTO copy) {
		return copy.getGroupNavItemNos() == null ? new ArrayList<>() : copy.getGroupNavItemNos();
	}

	/**
	 * 3.1.0 (ZEN): an ERP item number target that no item of this store carries yet is not a missing target (the
	 * promotion applies to the variants synced later): one info line, nothing waits.
	 */
	private void logNumbersNotHere(PromotionCopyDTO copy) {
		Set<String> numbers = new LinkedHashSet<>(navItemNos(copy));
		if (copy.getNavItemNo() != null) {
			numbers.add(copy.getNavItemNo());
		}
		if (copy.getGetNavItemNo() != null) {
			numbers.add(copy.getGetNavItemNo());
		}
		for (String number : numbers) {
			if (number != null && !items.existsByNavItemNo(number)) {
				log.info("Promotion {}: no item of this store has ERP item number {} yet; its variants will match once synced",
						copy.getCode(), number);
			}
		}
		// 3.10.0: the same for the targets of a promotion on several (the divisions have no record to look for)
		for (String code : copy.getTargetCodes() == null ? Collections.<String>emptyList() : copy.getTargetCodes()) {
			if (!targetHere(copy.getScope(), code)) {
				log.info("Promotion {}: no {} {} in this store yet; its articles will match once synced", copy.getCode(),
						copy.getScope(), code);
			}
		}
	}

	private boolean targetHere(PromotionScope level, String code) {
		switch (level) {
			case ITEM_FAMILY:
				return families.findByCode(code).isPresent();
			case ITEM_SUBFAMILY:
				return subFamilies.findByCode(code).isPresent();
			case CATEGORY:
				return categories.findByCode(code).isPresent();
			case SECTION:
				return sections.findByCode(code).isPresent();
			default:
				return true;
		}
	}

	private static String codeOf(JsonNode record) {
		JsonNode code = record == null ? null : record.get("code");
		return code == null || code.isNull() ? "?" : code.asText();
	}

	/** The local records of a copy. */
	static final class Resolved {
		Item item;
		ItemFamily family;
		ItemSubFamily subFamily;
		ItemCategory category;
		ItemSection section;
		Item getItem;
		final Set<Item> groupItems = new HashSet<>();
		final List<String> missingGroupItems = new ArrayList<>();
		final List<String> missing = new ArrayList<>();
		/** 3.6.0, D4: the store's id of the convention the promotion is reserved to; null: everybody. */
		Long conventionId;
	}
}
