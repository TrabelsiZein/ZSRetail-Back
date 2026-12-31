package com.digithink.zsretail.core.eventlog.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.util.JobSchedule;
import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.LoyaltyProgramLevel;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.PromotionTarget;
import com.digithink.zsretail.core.model.enumeration.PromotionBenefitType;
import com.digithink.zsretail.core.model.enumeration.PromotionClearance;
import com.digithink.zsretail.core.model.enumeration.PromotionKind;
import com.digithink.zsretail.core.model.enumeration.PromotionPartLevel;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.service.GeneralSetupChangeListener;
import com.digithink.zsretail.core.service.LoyaltyLevels;
import com.digithink.zsretail.core.service.OpenSessionOfUser;
import com.digithink.zsretail.core.service.PromotionLinkedRule;
import com.digithink.zsretail.core.service.PromotionTargetRule;
import com.digithink.zsretail.core.utils.PromotionSteps;

import lombok.extern.log4j.Log4j2;

/**
 * 3.4.0, event log step 9: the administrator's gestures (users, roles, badges, settings, prices, promotions, stock,
 * cost, inventories, purchases, receptions, imports, payment methods, loyalty), one call where the gesture really
 * happens, through {@link EventLog#write} (after the caller's commit when there is one). Like AccessEvents: it never
 * throws, and when the module is off it builds and reads nothing. The user is the logged one (EventLog). The French
 * sentence names everything as text, so a row stays readable after a rename or a delete.
 * <ul>
 * <li>An event only when a value really changed: the callers give the values before and after
 * ({@link #describe}), a save that changed nothing writes nothing.</li>
 * <li>Never a password, a badge code or a secret setting's value ({@link #secret}).</li>
 * <li>A bulk gesture (an import) is one event with its counts.</li>
 * </ul>
 * docs/modules/event-log.md, "Step 9".
 */
@Component
@Log4j2
public class AdminEvents implements GeneralSetupChangeListener {

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
	private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("dd/MM");

	/** A setting whose value is never written (its change is, masked). */
	private static final Pattern SECRET = Pattern.compile("PASSWORD|PASSWD|SECRET|TOKEN|API_?KEY|PRIVATE|_KEY$|^KEY_");
	static final String MASK = "******";

	private final EventLog eventLog;

	public AdminEvents(EventLog eventLog) {
		this.eventLog = eventLog;
	}

	public boolean isOn() {
		return eventLog.isOn();
	}

	// ─── Users ───────────────────────────────────────────────────────

	/** A user's values as the event compares them (never the password nor the badge's code itself). */
	public static Map<String, String> describe(UserAccount u) {
		Map<String, String> m = new LinkedHashMap<>();
		if (u == null) {
			return m;
		}
		m.put("Nom", u.getFullName());
		m.put("E-mail", u.getEmail());
		m.put("Rôle", roleName(u.getAppRole()));
		m.put("Actif", Boolean.FALSE.equals(u.getActive()) ? "non" : "oui");
		// the badge: whether there is one and an opaque mark of which (a changed code shows, never the code)
		m.put("Badge", u.getBadgeCode() == null || u.getBadgeCode().trim().isEmpty() ? "aucun"
				: "badge " + Integer.toHexString(u.getBadgeCode().trim().hashCode() & 0xfff));
		m.put("Expiration du badge", u.getBadgeExpirationDate() == null ? null : u.getBadgeExpirationDate().format(TIME));
		return m;
	}

	public void userCreated(UserAccount u) {
		run("USER_CREATED", () -> {
			Map<String, String> d = describe(u);
			eventLog.write(NewEvent.of(EventCode.USER_CREATED).subject(u.getId(), u.getUsername())
					.change(null, d.get("Rôle")).details(AccessEvents.sentence("Utilisateur créé : " + who(u) + ", rôle "
							+ d.get("Rôle") + ("aucun".equals(d.get("Badge")) ? "" : ", avec un badge"))));
		});
	}

	/**
	 * A user's edit: the fields changed (USER_UPDATED), the role (USER_ROLE_CHANGED), active (USER_ENABLED /
	 * USER_DISABLED), the password set (PASSWORD_CHANGED, never its value). Nothing when nothing changed.
	 */
	public void userUpdated(Map<String, String> before, UserAccount u, boolean passwordSet) {
		userUpdated(before, u, passwordSet, null);
	}

	/** The same; 3.13.0, {@code held}: the open session the user holds when they are switched off, told by USER_DISABLED; null: none. */
	public void userUpdated(Map<String, String> before, UserAccount u, boolean passwordSet, OpenSessionOfUser.Held held) {
		run("USER_UPDATED", () -> {
			Map<String, String> after = describe(u);
			Map<String, String> plain = new LinkedHashMap<>(before);
			Map<String, String> now = new LinkedHashMap<>(after);
			for (String special : new String[] { "Rôle", "Actif" }) {
				plain.remove(special);
				now.remove(special);
			}
			List<String> changes = changes(plain, now);
			if (!changes.isEmpty()) {
				eventLog.write(NewEvent.of(EventCode.USER_UPDATED).subject(u.getId(), u.getUsername())
						.details("Utilisateur " + who(u) + " modifié : " + String.join(" ; ", changes) + "."));
			}
			if (!Objects.equals(before.get("Rôle"), after.get("Rôle"))) {
				eventLog.write(NewEvent.of(EventCode.USER_ROLE_CHANGED).subject(u.getId(), u.getUsername())
						.change(before.get("Rôle"), after.get("Rôle")).details("Rôle de " + who(u) + " changé : "
								+ text(before.get("Rôle")) + " → " + text(after.get("Rôle")) + "."));
			}
			if (!Objects.equals(before.get("Actif"), after.get("Actif"))) {
				status(u, "oui".equals(after.get("Actif")), held);
			}
			if (passwordSet) {
				eventLog.write(NewEvent.of(EventCode.PASSWORD_CHANGED).subject(u.getId(), u.getUsername())
						.details(AccessEvents.sentence("Mot de passe de " + who(u) + " changé par un administrateur")));
			}
		});
	}

	/**
	 * 3.12.0: the password given at the installation replaced by its user, at their sign-in (NewPasswordAPI); 3.13.0,
	 * {@code byHeadOffice}: the first one the head office gave them.
	 */
	public void ownPasswordChosen(UserAccount u, boolean byHeadOffice, String address) {
		run("PASSWORD_CHANGED", () -> eventLog.write(NewEvent.of(EventCode.PASSWORD_CHANGED).subject(u.getId(), u.getUsername())
				.user(u).from(address).details(AccessEvents.sentence("Mot de passe de " + who(u)
						+ " choisi à la connexion, à la place de celui donné " + (byHeadOffice ? "par le headoffice" : "à l'installation")))));
	}

	/** 3.12.0: admin given the password of the installation again, at a start (AdminReset): nobody is signed in. */
	public void adminReset(UserAccount u, boolean wasOff) {
		run("PASSWORD_CHANGED", () -> {
			eventLog.write(NewEvent.of(EventCode.PASSWORD_CHANGED).subject(u.getId(), u.getUsername())
					.details(AccessEvents.sentence("Mot de passe de " + who(u) + " remis à celui de l'installation au démarrage de"
							+ " l'application (ligne signin.reset-admin du fichier de configuration)")));
			if (wasOff) {
				status(u, true, null);
			}
		});
	}

	private void status(UserAccount u, boolean active, OpenSessionOfUser.Held held) {
		NewEvent event = NewEvent.of(active ? EventCode.USER_ENABLED : EventCode.USER_DISABLED).subject(u.getId(), u.getUsername());
		String text = "Utilisateur " + who(u) + (active ? " réactivé" : " désactivé");
		if (!active && held != null) {
			event.session(held.getSessionId(), held.getSessionNumber());
			text += " alors qu'une session de caisse était ouverte à son nom : " + held.getSessionNumber()
					+ (held.getOpenedAt() == null ? "" : ", ouverte le " + held.getOpenedAt().format(TIME))
					+ (held.getPosMachine() == null ? "" : ", poste de caisse « " + held.getPosMachine() + " »");
		}
		eventLog.write(event.details(AccessEvents.sentence(text)));
	}

	public void userDeleted(UserAccount u) {
		run("USER_DELETED", () -> eventLog.write(NewEvent.of(EventCode.USER_DELETED).subject(u.getId(), u.getUsername())
				.change(roleName(u.getAppRole()), null)
				.details(AccessEvents.sentence("Utilisateur supprimé : " + who(u) + ", rôle " + roleName(u.getAppRole())))));
	}

	// ─── Badges ──────────────────────────────────────────────────────

	/** A badge made for a user (its code never written); {@code replaced}: he had one, now no longer valid. */
	public void badgeGenerated(UserAccount u, boolean replaced) {
		run("BADGE_GENERATED", () -> eventLog.write(NewEvent.of(EventCode.BADGE_GENERATED).subject(u.getId(), u.getUsername())
				.badgeOwner(u)
				.details("Badge généré pour " + who(u) + (replaced ? " (l'ancien badge ne passe plus)" : "") + ".")));
	}

	public void badgeRevoked(UserAccount u, String reason) {
		run("BADGE_REVOKED", () -> eventLog.write(NewEvent.of(EventCode.BADGE_REVOKED).subject(u.getId(), u.getUsername())
				.badgeOwner(u).change(null, reason)
				.details("Badge de " + who(u) + " révoqué" + (blank(reason) ? "." : " : " + AccessEvents.sentence(reason.trim())))));
	}

	public void badgeReactivated(UserAccount u, String formerReason) {
		run("BADGE_REACTIVATED", () -> eventLog.write(NewEvent.of(EventCode.BADGE_REACTIVATED).subject(u.getId(), u.getUsername())
				.badgeOwner(u).change(formerReason, null)
				.details("Badge de " + who(u) + " réactivé" + (blank(formerReason) ? "." : " (il avait été révoqué : "
						+ formerReason.trim() + ")."))));
	}

	// ─── Roles ───────────────────────────────────────────────────────

	public void roleCreated(AppRole role) {
		run("ROLE_CREATED", () -> eventLog.write(NewEvent.of(EventCode.ROLE_CREATED).subject(role.getId(), roleName(role))
				.details("Rôle créé : " + roleName(role) + ", " + count(role.getPermissions()) + ".")));
	}

	/** The rights of a role changed: each right added or taken off (a rename is ROLE_RENAMED). */
	public void roleRightsChanged(AppRole role, Collection<String> before, Collection<String> after) {
		run("ROLE_RIGHTS_CHANGED", () -> {
			Set<String> added = new TreeSet<>(after == null ? new TreeSet<>() : after);
			if (before != null) {
				added.removeAll(before);
			}
			Set<String> removed = new TreeSet<>(before == null ? new TreeSet<>() : before);
			if (after != null) {
				removed.removeAll(after);
			}
			if (added.isEmpty() && removed.isEmpty()) {
				return;
			}
			StringBuilder text = new StringBuilder("Droits du rôle ").append(roleName(role)).append(" changés :");
			if (!added.isEmpty()) {
				text.append(" ajoutés ").append(rights(added));
			}
			if (!removed.isEmpty()) {
				text.append(added.isEmpty() ? "" : " ;").append(" retirés ").append(rights(removed));
			}
			eventLog.write(NewEvent.of(EventCode.ROLE_RIGHTS_CHANGED).subject(role.getId(), roleName(role))
					.change(size(before) + " droits", size(after) + " droits").details(text.append(".").toString()));
		});
	}

	/** A role's name changed (shown name, the label): old → new; nothing when the same. */
	public void roleRenamed(AppRole role, String before, String after) {
		if (Objects.equals(norm(before), norm(after))) {
			return;
		}
		run("ROLE_RENAMED", () -> eventLog.write(NewEvent.of(EventCode.ROLE_RENAMED).subject(role.getId(), roleName(role))
				.change(before, after).details("Rôle renommé : " + text(before) + " → " + text(after) + ".")));
	}

	public void roleDeleted(AppRole role) {
		run("ROLE_DELETED", () -> eventLog.write(NewEvent.of(EventCode.ROLE_DELETED).subject(role.getId(), roleName(role))
				.details("Rôle supprimé : " + roleName(role) + ", " + count(role.getPermissions()) + ".")));
	}

	// ─── General setup ───────────────────────────────────────────────

	/**
	 * GeneralSetupService.updateFromAdmin, a value changed: SETTING_CHANGED, before → after (a secret masked). The
	 * event log's own settings write EVENTLOG_SETTINGS_CHANGED (EventLogSettingsChange), not this.
	 */
	@Override
	public void changed(String code, String oldValue, String newValue) {
		settingChanged(code, oldValue, newValue, " changé : ");
	}

	/** 3.12.0 (ZEN): the same event, the value sent by the head office. */
	@Override
	public void changedByHeadOffice(String code, String oldValue, String newValue) {
		settingChanged(code, oldValue, newValue, " changé par le headoffice : ");
	}

	private void settingChanged(String code, String oldValue, String newValue, String how) {
		if (EventLogSettings.CODES.contains(code)) {
			return;
		}
		run("SETTING_CHANGED", () -> {
			boolean secret = secret(code);
			String before = secret ? MASK : oldValue;
			String after = secret ? MASK : newValue;
			String label = AdminLabels.SETTINGS.get(code);
			eventLog.write(NewEvent.of(EventCode.SETTING_CHANGED).subject(code, label != null ? label : code).change(before, after)
					.details("Paramètre " + (label != null ? "« " + label + " » (" + code + ")" : code) + how
							+ text(yesNo(before)) + " → " + text(yesNo(after)) + (secret ? " (valeur secrète, non écrite)." : ".")));
		});
	}

	// ─── ERP jobs ────────────────────────────────────────────────────

	/** 3.14.0: ErpSyncJobService.change, an ERP job turned on or off; {@code byHeadOffice}: sent by the head office. */
	public void erpJobSwitched(ErpSyncJobType job, boolean before, boolean after, boolean byHeadOffice) {
		if (before != after) {
			erpJobChanged(job, String.valueOf(before), String.valueOf(after), before ? "activée" : "désactivée",
					after ? "activée" : "désactivée", byHeadOffice);
		}
	}

	/** The same, its schedule (a cron expression); written another way ("00" for "0"), it is not a change. */
	public void erpJobPlanned(ErpSyncJobType job, String before, String after, boolean byHeadOffice) {
		if (!JobSchedule.same(before, after)) {
			erpJobChanged(job, before, after, inSentence(JobSchedule.inFrench(before)), inSentence(JobSchedule.inFrench(after)),
					byHeadOffice);
		}
	}

	private void erpJobChanged(ErpSyncJobType job, String before, String after, String saidBefore, String saidAfter,
			boolean byHeadOffice) {
		run("ERP_JOB_CHANGED", () -> {
			String label = AdminLabels.ERP_JOBS.getOrDefault(job.name(), job.name());
			eventLog.write(NewEvent.of(EventCode.ERP_JOB_CHANGED).subject(job.name(), label).change(before, after)
					.details("Tâche ERP « " + label + " » changée" + (byHeadOffice ? " par le headoffice" : "") + " : " + saidBefore
							+ " → " + saidAfter + "."));
		});
	}

	private static String inSentence(String text) {
		return Character.toLowerCase(text.charAt(0)) + text.substring(1);
	}

	/** A switch's value as the screen says it (true / false: oui / non); any other value as it is. */
	static String yesNo(String value) {
		return "true".equals(value) ? "oui" : "false".equals(value) ? "non" : value;
	}

	/** Rights as the Roles page names them, each key beside: "Licence (read:admin-license)". */
	static String rights(Collection<String> keys) {
		List<String> out = new ArrayList<>();
		for (String key : keys) {
			String label = AdminLabels.RIGHTS.get(key);
			if (label == null) {
				for (com.digithink.zsretail.core.model.enumeration.BadgePermission action : com.digithink.zsretail.core.model.enumeration.BadgePermission.values()) {
					if (action.key().equals(key)) {
						label = "Caisse : " + AccessEvents.actionLabel(action);
					}
				}
			}
			out.add(label == null ? key : label + " (" + key + ")");
		}
		return String.join(", ", out);
	}

	/** A setting whose value is never written: a password, a token, a key. */
	public static boolean secret(String code) {
		return code != null && SECRET.matcher(code.toUpperCase()).find();
	}

	// ─── Prices ───────────────────────────────────────────

	/** Step 9: a local item's price changed on its card (not a sales price, not an own price). */
	public void itemPriceChanged(Object itemId, String itemLabel, Double before, Double after) {
		if (sameMoney(before, after)) {
			return;
		}
		run("ITEM_PRICE_CHANGED", () -> eventLog.write(NewEvent.of(EventCode.ITEM_PRICE_CHANGED).subject(itemId, itemLabel)
				.change(money(before), money(after)).amount(after)
				.details("Prix de " + itemLabel + " changé : " + text(money(before)) + " → " + text(money(after)) + ".")));
	}

	/** The store's own price of a head office item (set), or the head office's given back. */
	public void ownPrice(boolean set, Object itemId, String itemLabel, Double before, Double after) {
		if (sameMoney(before, after) && set) {
			return;
		}
		run("OWN_PRICE", () -> eventLog.write(NewEvent.of(set ? EventCode.OWN_PRICE_SET : EventCode.OWN_PRICE_GIVEN_BACK)
				.subject(itemId, itemLabel).change(money(before), money(after)).amount(after)
				.details((set ? "Prix propre fixé pour " : "Prix du headoffice rendu à ") + itemLabel + " : " + text(money(before))
						+ " → " + text(money(after)) + ".")));
	}

	// ─── Promotions ──────────────────────────────────────────────────

	public static Map<String, String> describe(Promotion p) {
		Map<String, String> m = new LinkedHashMap<>();
		if (p == null) {
			return m;
		}
		m.put("Nom", p.getName());
		// 3.12.0: a progressive promotion and a linked offer by their names, never a code; any other promotion as before
		PromotionKind kind = PromotionKind.of(p);
		m.put("Type", kind != null ? kind.getLabel() : p.getPromotionType() == null ? null : p.getPromotionType().name());
		m.put("Portée", kind == PromotionKind.LINKED ? "articles de l'offre" : p.getScope() == null ? null : p.getScope().name());
		m.put("Article", p.getItem() != null ? p.getItem().getItemCode() : p.getNavItemNo());
		m.put("Famille", p.getItemFamily() == null ? null : String.valueOf(p.getItemFamily().getId()));
		m.put("Sous-famille", p.getItemSubFamily() == null ? null : String.valueOf(p.getItemSubFamily().getId()));
		// 3.10.0: only for a promotion on several targets of its level (the details unchanged otherwise)
		if (PromotionTargetRule.hasTargets(p)) {
			m.put("Cibles", p.getTargets().stream().map(PromotionTarget::getCode).sorted().collect(Collectors.joining(", ")));
		}
		// 3.10.0: only for a promotion with the soldé condition
		if (p.getClearanceCondition() != null && p.getClearanceCondition() != PromotionClearance.ALL) {
			m.put("Articles soldés", p.getClearanceCondition() == PromotionClearance.CLEARANCE_ONLY ? "soldés seulement"
					: "non soldés seulement");
		}
		m.put("Quantité minimum", p.getMinimumQuantity() == null ? null : String.valueOf(p.getMinimumQuantity()));
		m.put("Montant minimum", money(p.getMinimumAmount()));
		m.put("Avantage", kind == PromotionKind.PROGRESSIVE ? "un % par pièce"
				: kind == PromotionKind.LINKED ? p.getBenefitType() == PromotionBenefitType.FREE_QUANTITY ? "une pièce offerte" : "un % sur une pièce"
						: p.getBenefitType() == null ? null : p.getBenefitType().name());
		m.put("Remise %", number(p.getDiscountPercentage()));
		m.put("Remise", money(p.getDiscountAmount()));
		if (Promotion.isPerPiece(p)) { // 3.12.0, topic 4c: only for an amount per piece
			m.put("Remise par pièce", "oui");
		}
		m.put("Quantité offerte", p.getFreeQuantity() == null ? null : String.valueOf(p.getFreeQuantity()));
		if (Promotion.isLinked(p) && p.getParts() != null) { // 3.12.0: only for a linked offer
			for (com.digithink.zsretail.core.model.enumeration.PromotionPartRole role
					: com.digithink.zsretail.core.model.enumeration.PromotionPartRole.values()) {
				String listed = p.getParts().stream().filter(part -> part.getPart() == role)
						.map(part -> PART_LEVELS.get(part.getLevel()) + " " + part.getCode()).sorted().collect(Collectors.joining(", "));
				m.put(role == com.digithink.zsretail.core.model.enumeration.PromotionPartRole.GIFT ? "Articles du cadeau"
						: role == com.digithink.zsretail.core.model.enumeration.PromotionPartRole.BUY_2 ? "Articles à acheter avec"
								: "Articles à acheter", listed.isEmpty() ? null : listed);
			}
			m.put("Libellé du cadeau", p.getGiftLabel());
		}
		// 3.12.0, topic 3: only for a progressive promotion
		if (p.getProgressiveSteps() != null) {
			m.put("Paliers", steps(p) + (p.getProgressiveAfterLast()
					== com.digithink.zsretail.core.model.enumeration.PromotionAfterLast.KEEP_LAST ? ", puis le dernier %"
							: ", puis on recommence"));
		}
		m.put("Du", p.getStartDate() == null ? null : p.getStartDate().format(DAY));
		m.put("Au", p.getEndDate() == null ? null : p.getEndDate().format(DAY));
		// 3.11.0: only for a promotion with an extra discount
		if (p.getExtraDiscountPercentage() != null && p.getExtraStartDate() != null) {
			m.put("Remise supplémentaire", number(p.getExtraDiscountPercentage()) + " % "
					+ (p.getExtraEndDate() == null ? "à partir du " + p.getExtraStartDate().format(SHORT_DAY)
							: "du " + p.getExtraStartDate().format(SHORT_DAY) + " au " + p.getExtraEndDate().format(SHORT_DAY)));
		}
		m.put("Jours", p.getDayOfWeek());
		m.put("De", p.getTimeStart() == null ? null : p.getTimeStart().toString());
		m.put("À", p.getTimeEnd() == null ? null : p.getTimeEnd().toString());
		m.put("Active", Boolean.FALSE.equals(p.getActive()) ? "non" : "oui");
		// 3.6.0, conventions step 2: only for a promotion reserved to a convention (the details unchanged otherwise); its
		// code (PromotionConventionRule.label), else its number
		if (p.getConventionId() != null) {
			m.put("Réservée à", p.getConventionCode() != null ? p.getConventionCode() : "convention " + p.getConventionId());
		}
		// 3.10.0: the same line only for a promotion for loyalty members, with its levels' names (PromotionMemberRule.label)
		if (Promotion.isForMembers(p)) {
			m.put("Réservée à", p.getMemberLevelKeys() == null ? "membres fidélité" : "membres fidélité ("
					+ (p.getMemberLevelNames() != null ? p.getMemberLevelNames() : "niveaux choisis") + ")");
		}
		return m;
	}

	/** "2e pièce 10 %, 3e pièce 30 %". */
	private static String steps(Promotion p) {
		PromotionSteps steps = PromotionSteps.of(p);
		return steps == null ? p.getProgressiveSteps() : IntStream.rangeClosed(2, steps.last())
				.mapToObj(piece -> piece + "e pièce " + number(steps.percentageOf(piece)) + " %").collect(Collectors.joining(", "));
	}

	private static final Map<PromotionPartLevel, String> PART_LEVELS = Map.of(PromotionPartLevel.ITEM, "article",
			PromotionPartLevel.NAV_ITEM, "article ERP", PromotionPartLevel.ITEM_FAMILY, "famille",
			PromotionPartLevel.ITEM_SUBFAMILY, "sous-famille", PromotionPartLevel.SECTION, "section",
			PromotionPartLevel.CATEGORY, "catégorie", PromotionPartLevel.DIVISION, "division");

	public void promotionSaved(Map<String, String> before, Promotion p) {
		run("PROMOTION_SAVED", () -> saved(EventCode.PROMOTION_SAVED, p.getId(), "Promotion " + text(p.getCode()), before,
				describe(p), "Promotion " + text(p.getCode())));
	}

	public void promotionDeleted(Promotion p) {
		run("PROMOTION_DELETED", () -> deleted(EventCode.PROMOTION_DELETED, p.getId(), "Promotion " + text(p.getCode()),
				describe(p), "Promotion " + text(p.getCode())));
	}

	// ─── Stock, cost, inventories ────────────────────────────────────

	/** Stock corrected by hand: before, the change, after, the reason. */
	public void stockAdjusted(Object itemId, String itemLabel, BigDecimal before, BigDecimal delta, String reason, String note) {
		if (delta == null || delta.signum() == 0) {
			return;
		}
		run("STOCK_ADJUSTED", () -> {
			BigDecimal after = before == null ? null : before.add(delta);
			eventLog.write(NewEvent.of(EventCode.STOCK_ADJUSTED).subject(itemId, itemLabel)
					.change(qty(before), qty(after))
					.details("Stock de " + itemLabel + " ajusté : " + text(qty(before)) + " → " + text(qty(after)) + " ("
							+ (delta.signum() > 0 ? "+" : "") + qty(delta) + (blank(reason) ? "" : ", " + reason)
							+ (blank(note) ? "" : ", " + note.trim()) + ")."));
		});
	}

	public void costAdjusted(Object itemId, String itemLabel, Double before, Double after, String reason) {
		if (sameMoney(before, after)) {
			return;
		}
		run("COST_ADJUSTED", () -> eventLog.write(NewEvent.of(EventCode.COST_ADJUSTED).subject(itemId, itemLabel)
				.change(money(before), money(after)).amount(after)
				.details("CMP de " + itemLabel + " ajusté : " + text(money(before)) + " → " + text(money(after))
						+ (blank(reason) ? "." : " (" + reason.trim() + ")."))));
	}

	public void inventoryCreated(Object id, String number, int lines) {
		run("INVENTORY_CREATED", () -> eventLog.write(NewEvent.of(EventCode.INVENTORY_CREATED).subject(id, number)
				.details("Inventaire " + text(number) + " créé : " + lines + (lines > 1 ? " lignes." : " ligne."))));
	}

	/** An inventory applied: its lines, the stock raised and lowered (units), the lines with a difference. */
	public void inventoryValidated(Object id, String number, int lines, int different, BigDecimal up, BigDecimal down) {
		run("INVENTORY_VALIDATED", () -> eventLog.write(NewEvent.of(EventCode.INVENTORY_VALIDATED).subject(id, number)
				.details("Inventaire " + text(number) + " validé : " + lines + " lignes, " + different
						+ " avec un écart (+" + qty(up) + " / -" + qty(down) + " unités).")));
	}

	public void inventoryDeleted(Object id, String number) {
		run("INVENTORY_DELETED", () -> eventLog.write(NewEvent.of(EventCode.INVENTORY_DELETED).subject(id, number)
				.details("Inventaire " + text(number) + " supprimé (un brouillon : le stock n'avait pas changé).")));
	}

	// ─── Purchases, receptions, imports ──────────────────────────────

	public void purchaseProcessed(Object id, String number, String vendor, int lines, Double total) {
		run("PURCHASE_PROCESSED", () -> eventLog.write(NewEvent.of(EventCode.PURCHASE_PROCESSED).subject(id, number)
				.amount(total).details("Achat " + text(number) + " enregistré" + (blank(vendor) ? "" : " (" + vendor.trim() + ")")
						+ " : " + lines + (lines > 1 ? " lignes, " : " ligne, ") + "total " + text(money(total))
						+ ", stock et coûts mis à jour.")));
	}

	/** A delivery received: its lines, the quantities sent and received, the lines with a gap. */
	public void receptionDone(Object id, String number, int lines, BigDecimal sent, BigDecimal received, int gaps) {
		run("RECEPTION_DONE", () -> eventLog.write(NewEvent.of(EventCode.RECEPTION_DONE).subject(id, number)
				.change(qty(sent), qty(received)).details("Réception " + text(number) + " : " + lines + " lignes, " + qty(sent)
						+ " envoyées, " + qty(received) + " reçues" + (gaps > 0 ? ", " + gaps + " ligne(s) avec un écart." : "."))));
	}

	/** One import run (Data import page): its type and counts, never one event per row. */
	public void importRun(String type, int total, int success, int errors) {
		run("IMPORT_RUN", () -> eventLog.write(NewEvent.of(EventCode.IMPORT_RUN).subject(type, "Import " + text(type))
				.change(String.valueOf(total), String.valueOf(success))
				.details("Import " + text(type) + " : " + total + " lignes lues, " + success + " enregistrées, " + errors
						+ " en erreur.")));
	}

	// ─── Payment methods, loyalty ────────────────────────────────────

	public static Map<String, String> describe(PaymentMethod p) {
		Map<String, String> m = new LinkedHashMap<>();
		if (p == null) {
			return m;
		}
		m.put("Nom", p.getName());
		m.put("Type", p.getType() == null ? null : p.getType().name());
		m.put("Actif", p.getActive() == null ? null : Boolean.FALSE.equals(p.getActive()) ? "non" : "oui");
		m.put("Longueur du titre", p.getTitleNumberLength() == null ? null : String.valueOf(p.getTitleNumberLength()));
		m.put("Description", p.getDescription());
		// 3.6.0, loyalty rule C: null is yes
		m.put("Donne des points fidélité", Boolean.FALSE.equals(p.getGivesLoyaltyPoints()) ? "non" : "oui");
		return m;
	}

	public void paymentMethodSaved(Map<String, String> before, PaymentMethod p) {
		run("PAYMENT_METHOD_SAVED", () -> saved(EventCode.PAYMENT_METHOD_SAVED, p.getId(), "Mode " + text(p.getCode()), before,
				describe(p), "Mode de paiement " + text(p.getCode())));
	}

	public void paymentMethodDeleted(PaymentMethod p) {
		run("PAYMENT_METHOD_DELETED", () -> deleted(EventCode.PAYMENT_METHOD_DELETED, p.getId(), "Mode " + text(p.getCode()),
				describe(p), "Mode de paiement " + text(p.getCode())));
	}

	/**
	 * 3.12.0 (ZEN): the head office's list of payment methods changed something on this store: each thing replaced, before and
	 * after ({@code changes}, French, from the store's PaymentMethodListTrace). Written by the heartbeat (no user), after the
	 * list's commit. The details are cut to the column: the store's log has every line.
	 */
	public void paymentMethodsReceived(String version, List<String> changes) {
		if (changes == null || changes.isEmpty()) {
			return;
		}
		run("PAYMENT_METHODS_RECEIVED", () -> eventLog.write(NewEvent.of(EventCode.PAYMENT_METHODS_RECEIVED)
				.subject("PAYMENT_METHODS", "Modes de paiement").change(null, version)
				.details(EventLog.cut("Liste des modes de paiement du headoffice appliquée (version " + text(version) + "), "
						+ changes.size() + (changes.size() > 1 ? " changements : " : " changement : ") + String.join(" ; ", changes)
						+ ".", com.digithink.zsretail.core.eventlog.model.EventLogEntry.DETAILS_LENGTH))));
	}

	/**
	 * 3.13.0: the head office's company information changed something on this store, one event for the fields that arrived
	 * together: {@code before} and {@code after} by the field's French name ({@link #changes}). Written by the heartbeat (no
	 * user), after the commit. Nothing when nothing changed.
	 */
	public void companyInfoReceived(Map<String, String> before, Map<String, String> after) {
		List<String> changes = changes(before, after);
		if (changes.isEmpty()) {
			return;
		}
		run("COMPANY_INFO_RECEIVED", () -> eventLog.write(NewEvent.of(EventCode.COMPANY_INFO_RECEIVED)
				.subject("COMPANY_INFO", "Informations société")
				.details(EventLog.cut("Informations société changées par le headoffice : " + String.join(" ; ", changes) + ".",
						com.digithink.zsretail.core.eventlog.model.EventLogEntry.DETAILS_LENGTH))));
	}

	// ─── Ticket templates (3.5.0) ────────────────────────────────────

	/**
	 * A document's template saved on "Modèles de tickets" ({@code before} empty: its first save); the values that changed,
	 * nothing when none did. TicketTemplateService.describe gives the values.
	 */
	public void ticketTemplateSaved(String type, String label, Map<String, String> before, Map<String, String> after) {
		run("TICKET_TEMPLATE_SAVED", () -> saved(EventCode.TICKET_TEMPLATE_SAVED, type, "Modèle « " + label + " »", before,
				after, "Modèle de ticket « " + label + " »"));
	}

	/** A document's template reset: its row deleted, the default prints again; its values of before. */
	public void ticketTemplateReset(String type, String label, Map<String, String> before) {
		run("TICKET_TEMPLATE_RESET", () -> eventLog.write(NewEvent.of(EventCode.TICKET_TEMPLATE_RESET)
				.subject(type, "Modèle « " + label + " »").details("Modèle de ticket « " + label
						+ " » réinitialisé (le modèle par défaut s'imprime) ; il était : " + String.join(" ; ", values(before))
						+ ".")));
	}

	/**
	 * 3.5.0, step 5: the head office manages this store's ticket templates now; the store's own ones (their French names)
	 * kept aside and replaced. Written by the heartbeat (no user).
	 */
	public void ticketTemplatesManagedOn(List<String> replaced) {
		run("TICKET_TEMPLATES_MANAGED_ON", () -> eventLog.write(NewEvent.of(EventCode.TICKET_TEMPLATES_MANAGED_ON)
				.subject("TICKET_TEMPLATES", "Modèles de tickets")
				.details("Le headoffice gère désormais les modèles de tickets de ce magasin : "
						+ (replaced.isEmpty() ? "le magasin n'en avait pas enregistré."
								: "ceux du magasin (" + String.join(", ", replaced)
										+ ") sont gardés à part (ticket_template_saved) et remplacés par ceux du headoffice."))));
	}

	/**
	 * 3.5.0, step 5: the switch turned off: the templates received (their French names) are the store's own again. Step 6:
	 * the store's own templates it had kept (switched off before the head office's arrived, or carried at the upgrade)
	 * print too; the defaults only when it has none.
	 */
	public void ticketTemplatesManagedOff(List<String> kept, List<String> own) {
		String received = kept.isEmpty() ? "" : "les modèles reçus (" + String.join(", ", kept) + ") sont gardés et modifiables ici";
		String store = own.isEmpty() ? "" : "le magasin imprime ses propres modèles (" + String.join(", ", own) + ")";
		String text = !received.isEmpty() && !store.isEmpty() ? received + " ; " + store + "."
				: !received.isEmpty() ? received + "." : !store.isEmpty() ? "aucun modèle reçu, " + store + "."
						: "aucun modèle reçu, les modèles par défaut s'impriment.";
		run("TICKET_TEMPLATES_MANAGED_OFF", () -> eventLog.write(NewEvent.of(EventCode.TICKET_TEMPLATES_MANAGED_OFF)
				.subject("TICKET_TEMPLATES", "Modèles de tickets")
				.details("Le headoffice ne gère plus les modèles de tickets de ce magasin : " + text)));
	}

	/** Points given or taken by hand on a loyalty member's account (money: an Alert). */
	/**
	 * 3.7.0, loyalty members step 2b: one real run of the members import (a dry run writes none): the members imported as
	 * the amount, the lines read, refused and warned about, and the file, in the details. It runs in the background:
	 * the user who started it is given.
	 */
	public void loyaltyMembersImported(UserAccount user, long runId, String fileName, int read, int imported,
			int refused, int warned) {
		run("LOYALTY_MEMBERS_IMPORTED", () -> eventLog.write(NewEvent.of(EventCode.LOYALTY_MEMBERS_IMPORTED).user(user)
				.subject(runId, "Import n° " + runId).amount((double) imported)
				.details("Import d'adhérents n° " + runId + (fileName == null ? "" : " depuis « " + fileName + " »") + " : "
						+ read + (read > 1 ? " lignes lues, " : " ligne lue, ") + imported
						+ (imported > 1 ? " adhérents importés, " : " adhérent importé, ") + refused
						+ (refused > 1 ? " lignes refusées, " : " ligne refusée, ") + warned
						+ (warned > 1 ? " lignes avec avertissement." : " ligne avec avertissement."))));
	}

	/**
	 * 3.8.0, loyalty levels B5: a run of the levels that changed at least one member (none: no event). {@code by}: the
	 * user of "run now"; null: the night run.
	 */
	public void loyaltyLevelsUpdated(UserAccount by, int checked, int changed, boolean reclassification) {
		if (changed <= 0) {
			return;
		}
		String who = by != null ? AccessEvents.who(by) : "la tâche de nuit";
		run("LOYALTY_LEVELS_UPDATED", () -> eventLog.write(NewEvent.of(EventCode.LOYALTY_LEVELS_UPDATED).user(by)
				.subject("LOYALTY_LEVELS", "Niveaux de fidélité").amount((double) changed)
				.details((reclassification ? "Reclassement de tous les adhérents" : "Niveaux de fidélité mis à jour")
						+ " par " + who + " : " + checked + (checked > 1 ? " adhérents vérifiés, " : " adhérent vérifié, ")
						+ changed + (changed > 1 ? " niveaux changés." : " niveau changé."))));
	}

	public void loyaltyPointsAdjusted(Object memberId, String memberLabel, Number before, Number after, String reason) {
		if (Objects.equals(before == null ? null : before.doubleValue(), after == null ? null : after.doubleValue())) {
			return;
		}
		run("LOYALTY_POINTS_ADJUSTED", () -> eventLog.write(NewEvent.of(EventCode.LOYALTY_POINTS_ADJUSTED)
				.subject(memberId, memberLabel).change(points(before), points(after))
				.details("Points de " + memberLabel + " ajustés à la main : " + text(points(before)) + " → " + text(points(after))
						+ (blank(reason) ? "." : " (" + reason.trim() + ")."))));
	}

	public static Map<String, String> describe(LoyaltyProgram p) {
		Map<String, String> m = new LinkedHashMap<>();
		if (p == null) {
			return m;
		}
		m.put("Nom", p.getName());
		m.put("Du", p.getStartDate() == null ? null : p.getStartDate().format(DAY));
		m.put("Au", p.getEndDate() == null ? null : p.getEndDate().format(DAY));
		m.put("Points par dinar", number(p.getPointsPerDinar()));
		m.put("Valeur d'un point (millimes)", p.getPointValueMillimes() == null ? null : String.valueOf(p.getPointValueMillimes()));
		m.put("Points minimum pour payer", p.getMinimumRedemptionPoints() == null ? null : String.valueOf(p.getMinimumRedemptionPoints()));
		// 3.6.0, loyalty rule D: off (null or 0) is not written, so the events of a programme without it read as before
		m.put("Solde minimum pour la 1re conversion", p.getFirstConversionMinBalance() == null
				|| p.getFirstConversionMinBalance() <= 0 ? null : String.valueOf(p.getFirstConversionMinBalance()));
		// 3.10.0: written only when set, so the events of a programme without a suspension read as before
		m.put("Utilisation des points suspendue du", p.getRedemptionSuspendedFrom() == null ? null
				: p.getRedemptionSuspendedFrom().format(DAY));
		m.put("Utilisation des points suspendue jusqu'au", p.getRedemptionSuspendedTo() == null ? null
				: p.getRedemptionSuspendedTo().format(DAY));
		// 3.11.0: only "Oui" is written, for the same reason
		m.put("Numéro de carte automatique", Boolean.TRUE.equals(p.getCardNumberAutomatic()) ? "Oui" : null);
		// 3.6.0, loyalty rules A and B: only "Non" is written, so the events of a programme of before read as before
		m.put("Lignes en promotion ou remise donnent des points",
				Boolean.FALSE.equals(p.getPromotionLinesEarnPoints()) ? "Non" : null);
		m.put("Articles en prix de liquidation donnent des points",
				Boolean.FALSE.equals(p.getClearanceLinesEarnPoints()) ? "Non" : null);
		m.put("Part maximum payée en points (%)", number(p.getMaximumRedemptionPercentage()));
		m.put("Expiration des points (jours)", p.getPointsExpiryDays() == null ? null : String.valueOf(p.getPointsExpiryDays()));
		m.put("Paliers", p.getEarningTiers() == null ? null : p.getEarningTiers().stream()
				.map(t -> "dès " + text(money(t.getThresholdAmount())) + " : " + text(number(t.getPointsPerDinar())) + " pt/DT")
				.reduce((a, b) -> a + " | " + b).orElse(""));
		// 3.8.0, loyalty member levels: written only when set (on, more than 0 months, some levels), so the events of a
		// programme without levels read as before; turned off reads "Oui → —"
		m.put("Niveaux de fidélité", LoyaltyLevels.enabled(p) ? "Oui" : null);
		m.put("Validité des niveaux (mois)", LoyaltyLevels.validityMonths(p) > 0
				? String.valueOf(LoyaltyLevels.validityMonths(p)) : null);
		List<LoyaltyProgramLevel> levels = LoyaltyLevels.sorted(p);
		m.put("Niveaux", levels.isEmpty() ? null : levels.stream()
				.map(l -> text(l.getName()) + " dès " + l.getMinPoints() + " pts").collect(Collectors.joining(" | ")));
		m.put("Actif", p.getActive() == null ? null : Boolean.FALSE.equals(p.getActive()) ? "non" : "oui");
		return m;
	}

	public void loyaltyProgramSaved(Map<String, String> before, LoyaltyProgram p) {
		run("LOYALTY_PROGRAM_SAVED", () -> saved(EventCode.LOYALTY_PROGRAM_SAVED, p.getId(), "Programme " + text(p.getProgramCode()),
				before, describe(p), "Programme de fidélité " + text(p.getProgramCode())));
	}

	public void loyaltyProgramDeleted(LoyaltyProgram p) {
		run("LOYALTY_PROGRAM_DELETED", () -> deleted(EventCode.LOYALTY_PROGRAM_DELETED, p.getId(),
				"Programme " + text(p.getProgramCode()), describe(p), "Programme de fidélité " + text(p.getProgramCode())));
	}

	// ─── The common part ─────────────────────────────────────────────

	/** Created (before empty: its values) or changed (the fields changed); nothing when no value changed. */
	private void saved(EventCode code, Object id, String label, Map<String, String> before, Map<String, String> after,
			String what) {
		boolean created = before == null || before.isEmpty();
		List<String> changes = created ? values(after) : changes(before, after);
		if (changes.isEmpty()) {
			return;
		}
		eventLog.write(NewEvent.of(code).subject(id, label).details(what + (created ? " créé : " : " modifié : ")
				+ String.join(" ; ", changes) + "."));
	}

	private void deleted(EventCode code, Object id, String label, Map<String, String> before, String what) {
		eventLog.write(NewEvent.of(code).subject(id, label)
				.details(what + " supprimé" + (before.isEmpty() ? "." : " : " + String.join(" ; ", values(before)) + ".")));
	}

	/**
	 * "Field : before → after" for each value that changed. 3.6.0: a detail of before that the after no longer has (a
	 * line written only when set, as a promotion's "Réservée à") is a change to "—", after the others.
	 */
	public static List<String> changes(Map<String, String> before, Map<String, String> after) {
		List<String> out = new ArrayList<>();
		for (Map.Entry<String, String> e : after.entrySet()) {
			String old = norm(before.get(e.getKey()));
			String now = norm(e.getValue());
			if (!Objects.equals(old, now)) {
				out.add(e.getKey() + " : " + text(old) + " → " + text(now));
			}
		}
		for (Map.Entry<String, String> e : before.entrySet()) {
			String old = norm(e.getValue());
			if (!after.containsKey(e.getKey()) && old != null) {
				out.add(e.getKey() + " : " + text(old) + " → " + text(null));
			}
		}
		return out;
	}

	private static List<String> values(Map<String, String> m) {
		List<String> out = new ArrayList<>();
		m.forEach((k, v) -> {
			if (norm(v) != null) {
				out.add(k + " " + v.trim());
			}
		});
		return out;
	}

	private static String norm(String v) {
		return v == null || v.trim().isEmpty() ? null : v.trim();
	}

	private static String text(String v) {
		return v == null || v.trim().isEmpty() ? "—" : v.trim();
	}

	private static boolean blank(String v) {
		return v == null || v.trim().isEmpty();
	}

	private static String who(UserAccount u) {
		return AccessEvents.who(u) + (u != null && u.getUsername() != null && !u.getUsername().equals(AccessEvents.who(u))
				? " (" + u.getUsername() + ")" : "");
	}

	private static String roleName(AppRole role) {
		if (role == null) {
			return null;
		}
		return role.getLabel() != null && !role.getLabel().trim().isEmpty() ? role.getLabel().trim() : role.getName();
	}

	private static String count(Collection<String> rights) {
		int n = size(rights);
		return n + (n > 1 ? " droits" : " droit");
	}

	private static int size(Collection<String> c) {
		return c == null ? 0 : c.size();
	}

	/** Money to the millime, "12,500"; null stays null. */
	public static String money(Double v) {
		return v == null ? null : BigDecimal.valueOf(v).setScale(3, RoundingMode.HALF_UP).toPlainString().replace('.', ',');
	}

	private static boolean sameMoney(Double a, Double b) {
		return Objects.equals(money(a), money(b));
	}

	private static String number(Double v) {
		return v == null ? null : BigDecimal.valueOf(v).stripTrailingZeros().toPlainString().replace('.', ',');
	}

	private static String qty(BigDecimal v) {
		return v == null ? null : v.stripTrailingZeros().toPlainString().replace('.', ',');
	}

	private static String points(Number v) {
		return v == null ? null : number(v.doubleValue());
	}

	/**
	 * 3.7.0, exchange step 3, part 3f: a voucher hold never confirmed, released by hand at the head office (an Alert:
	 * the amount goes back to the voucher's rest). Written only where the event log is on (never on a head office in
	 * version 1: the use row keeps who released it).
	 */
	public void voucherHoldReleased(UserAccount user, Long useId, String voucherNumber, String voucherStoreCode,
			String usingStoreCode, String salesNumber, Double amount) {
		run("VOUCHER_HOLD_RELEASED", () -> eventLog.write(NewEvent.of(EventCode.VOUCHER_HOLD_RELEASED).user(user)
				.subject(useId, salesNumber).amount(amount)
				.details("Réservation du bon " + voucherNumber + " (magasin " + voucherStoreCode + ") par la vente "
						+ salesNumber + " du magasin " + usingStoreCode + " libérée à la main.")));
	}

	/** One event's making: nothing at all when the module is off; a mistake is one WARN, never the gesture's failure. */
	private void run(String what, Runnable making) {
		if (!eventLog.isOn()) {
			return;
		}
		try {
			making.run();
		} catch (RuntimeException e) {
			log.warn("Event log: {} not written ({})", what, e.toString());
		}
	}
}
