package com.digithink.zsretail.core.loyaltyimport;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import javax.annotation.PreDestroy;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.eventlog.service.AdminEvents;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportChecks.Issue;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportChecks.Member;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportChecks.Result;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportJdbc.Run;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.service.LoyaltyCardCheck;
import com.digithink.zsretail.core.service.LoyaltyCardRefusal;
import com.digithink.zsretail.core.service.LoyaltyLevels;
import com.digithink.zsretail.core.service.LoyaltyService;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, loyalty members step 2b: the members import of the head office (docs/modules/loyalty.md, "Members import").
 * <ol>
 * <li>{@link #start}: one import at a time; the function checked (required when an active function exists, no hidden
 * default); the run recorded (loyalty_import_run, RUNNING); the file saved to a temporary file (at most 100 MB) and its
 * header checked: a wrong file is refused at once, the run FAILED with its code. Then the run goes on in the
 * background.</li>
 * <li>Reading: the file streamed (LoyaltyImportFile), each line checked as it comes (LoyaltyImportChecks: a mandatory
 * field wrong refuses it, an optional one is a warning).</li>
 * <li>Checking: the shared card check on the whole list (LoyaltyCardCheck: the file's own duplicates too); a card an
 * import created: ALREADY_IMPORTED naming that run; the phones (8 digits, unique in the register and in the file).</li>
 * <li>A dry run stops there: its lines and counts recorded, nothing else written.</li>
 * <li>Writing: chunks of {@value #CHUNK}, each its transaction: cards and phones checked again (a store may have enrolled
 * one meanwhile), the members in a JDBC batch (created_by IMPORT:&lt;run&gt;, created_at the enrolment date; 3.8.0:
 * with the active programme's levels on, read once at the start of the run, each member's level for its opening
 * balance, no last purchase), one opening ledger row per balance above zero, the installation's hooks (the head
 * office: one bulk record of the copies down).</li>
 * <li>The end: the lines refused and warned about recorded, the counts, the event LOYALTY_MEMBERS_IMPORTED (a real run),
 * the temporary file deleted. A failure keeps the chunks already written (each committed): the same file run again
 * refuses them as ALREADY_IMPORTED.</li>
 * </ol>
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
@Log4j2
public class LoyaltyMemberImport {

	static final int CHUNK = 2000;
	public static final String OPENING = "Solde d'ouverture";
	public static final String CREATED_BY_PREFIX = "IMPORT:";
	static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

	private final LoyaltyImportJdbc jdbc;
	private final LoyaltyCardCheck cardCheck;
	private final TransactionTemplate transactions;
	private final ObjectProvider<LoyaltyImportHooks> hooks;
	private final ObjectProvider<AdminEvents> events;
	private final LoyaltyProgramRepository programs;

	private final AtomicBoolean busy = new AtomicBoolean();
	private final AtomicReference<Live> live = new AtomicReference<>();
	private ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "loyalty-import");
		t.setDaemon(true);
		return t;
	});
	private java.util.concurrent.Executor runner = executor;
	private Supplier<LocalDateTime> clock = LocalDateTime::now;
	/** The JVM's own temporary folder (Tomcat sets it to its temp/): not a configuration key of ours. */
	private static final String JVM_TEMP_FOLDER = "java.io.tmpdir";
	private Path folder = Paths.get(System.getProperty(JVM_TEMP_FOLDER), "zsretail-loyalty-import");

	public LoyaltyMemberImport(JdbcTemplate jdbcTemplate, LoyaltyCardCheck cardCheck,
			PlatformTransactionManager transactionManager, ObjectProvider<LoyaltyImportHooks> hooks,
			ObjectProvider<AdminEvents> events, LoyaltyProgramRepository programs) {
		this.jdbc = new LoyaltyImportJdbc(jdbcTemplate);
		this.cardCheck = cardCheck;
		this.transactions = new TransactionTemplate(transactionManager);
		this.hooks = hooks;
		this.events = events;
		this.programs = programs;
	}

	/** The tests: the run in the caller's thread, this clock, this folder. */
	void testing(java.util.concurrent.Executor runner, Supplier<LocalDateTime> clock, Path folder) {
		this.runner = runner;
		this.clock = clock;
		this.folder = folder;
	}

	/** The run going on: its phase and how far (the record is written per chunk; this is read between). */
	static final class Live {
		final long runId;
		volatile String phase = "READING";
		volatile int done;
		volatile int total;

		Live(long runId) {
			this.runId = runId;
		}
	}

	public LoyaltyImportJdbc jdbc() {
		return jdbc;
	}

	// ─── The start ───────────────────────────────────────────────────

	/**
	 * A run of the file (the request's body): recorded, saved, its header checked, then run in the background. Throws a
	 * LoyaltyImportException for a whole-file refusal (the run recorded FAILED with it, except BUSY and the function).
	 */
	public Run start(InputStream body, String fileName, boolean dryRun, Long functionId, UserAccount user) {
		if (!busy.compareAndSet(false, true)) {
			Live current = live.get();
			throw LoyaltyImportException.busy(current == null ? 0 : current.runId);
		}
		boolean handedOver = false;
		Long runId = null;
		File file = null;
		try {
			Long running = jdbc.runningRun();
			if (running != null) {
				throw LoyaltyImportException.busy(running);
			}
			String functionName = function(functionId);
			LocalDateTime now = clock.get();
			String login = user == null ? "System" : user.getUsername();
			runId = jdbc.createRun(name(fileName), 0, dryRun, login, user == null ? null : user.getFullName(), functionId,
					functionName, now);
			Files.createDirectories(folder);
			file = folder.resolve("run-" + runId + ".xlsx").toFile();
			long size = save(body, file);
			jdbc.fileSize(runId, size);
			LoyaltyImportFile.checkHeader(file);
			Live progress = new Live(runId);
			live.set(progress);
			long id = runId;
			File saved = file;
			runner.execute(() -> run(id, saved, dryRun, functionId, user, progress));
			handedOver = true;
			return jdbc.run(runId);
		} catch (LoyaltyImportException e) {
			if (runId != null) {
				jdbc.finish(runId, "FAILED", e.getCode(), e.getParams(), 0, 0, 0, 0, clock.get());
			}
			throw e;
		} catch (IOException e) {
			if (runId != null) {
				jdbc.finish(runId, "FAILED", LoyaltyImportException.FAILED, detail(e), 0, 0, 0, 0, clock.get());
			}
			throw new LoyaltyImportException(500, LoyaltyImportException.FAILED, detail(e));
		} finally {
			if (!handedOver) {
				delete(file);
				live.set(null);
				busy.set(false);
			}
		}
	}

	/** Required when an active function exists (the member form's rule), never guessed: its name, or null. */
	private String function(Long functionId) {
		if (functionId == null) {
			if (jdbc().activeFunctions() > 0) {
				throw LoyaltyImportException.functionRequired();
			}
			return null;
		}
		String name = jdbc.activeFunctionName(functionId);
		if (name == null) {
			throw LoyaltyImportException.functionUnknown(functionId);
		}
		return name;
	}

	private static String name(String fileName) {
		if (fileName == null || fileName.trim().isEmpty()) {
			return null;
		}
		String n = fileName.trim();
		return n.length() > 255 ? n.substring(n.length() - 255) : n;
	}

	private static long save(InputStream body, File file) throws IOException {
		long size = 0;
		byte[] buffer = new byte[64 * 1024];
		try (OutputStream out = Files.newOutputStream(file.toPath())) {
			int n;
			while ((n = body.read(buffer)) > 0) {
				size += n;
				if (size > LoyaltyImportFile.MAX_BYTES) {
					throw LoyaltyImportException.tooBig();
				}
				out.write(buffer, 0, n);
			}
		}
		if (size == 0) {
			throw LoyaltyImportException.empty();
		}
		return size;
	}

	// ─── The run ─────────────────────────────────────────────────────

	private void run(long runId, File file, boolean dryRun, Long functionId, UserAccount user, Live progress) {
		Counts counts = new Counts();
		try {
			process(runId, file, dryRun, functionId, user, progress, counts);
		} catch (LoyaltyImportException e) {
			log.warn("Loyalty import {}: stopped, {}", runId, e.getMessage());
			finish(runId, "FAILED", e.getCode(), e.getParams(), counts);
		} catch (RuntimeException | Error e) {
			log.error("Loyalty import {}: failed", runId, e);
			finish(runId, "FAILED", LoyaltyImportException.FAILED, detail(e), counts);
		} finally {
			delete(file);
			live.set(null);
			busy.set(false);
		}
	}

	private static final class Counts {
		int read;
		int imported;
		int refused;
		int warned;
	}

	private void finish(long runId, String status, String code, Map<String, Object> params, Counts c) {
		try {
			jdbc.finish(runId, status, code, params, c.read, c.imported, c.refused, c.warned, clock.get());
		} catch (RuntimeException e) {
			log.error("Loyalty import {}: its end could not be recorded ({})", runId, e.toString());
		}
	}

	private void process(long runId, File file, boolean dryRun, Long functionId, UserAccount user, Live progress,
			Counts counts) {
		LocalDateTime now = clock.get();
		LocalDate today = now.toLocalDate();
		long started = System.nanoTime();
		// 3.8.0, levels (B4): the active programme's levels, read once; the run keeps them to its end
		LoyaltyLevels.Settings levels = activeLevels(today);
		log.info("Loyalty import {}: levels {}", runId, levels.isEnabled() ? levels.getLevels().size() + " (on)" : "off");

		// Reading: each line checked as it comes
		List<Member> members = new ArrayList<>();
		List<Issue> issues = new ArrayList<>();
		LoyaltyImportFile.read(file, line -> {
			counts.read++;
			Result result = LoyaltyImportChecks.check(line, today);
			if (result.refusal != null) {
				issues.add(result.refusal);
			} else {
				members.add(result.member);
			}
			if (counts.read % 5000 == 0) {
				progress.done = counts.read;
			}
		});
		progress.done = counts.read;
		log.info("Loyalty import {}: {} lines read in {} ms", runId, counts.read, ms(started));

		// Checking: the cards on the whole list, then the phones
		progress.phase = "CHECKING";
		progress.done = 0;
		progress.total = members.size();
		jdbc.phase(runId, "CHECKING", 0, members.size());
		List<Member> kept = checkWholeFile(members, issues);
		members.clear();
		for (Member m : kept) {
			if (!m.warnings.isEmpty()) {
				counts.warned++;
				issues.addAll(m.warnings);
			}
		}
		counts.refused = (int) issues.stream().filter(i -> LoyaltyImportTexts.REFUSED.equals(i.level)).count();
		log.info("Loyalty import {}: checked in {} ms, {} to import, {} refused", runId, ms(started), kept.size(),
				counts.refused);

		if (dryRun) {
			counts.imported = kept.size();
			writeLines(runId, issues);
			finish(runId, "DONE", null, null, counts);
			return;
		}

		// Writing, chunk by chunk
		progress.phase = "WRITING";
		progress.done = 0;
		progress.total = kept.size();
		jdbc.phase(runId, "WRITING", 0, kept.size());
		String createdBy = CREATED_BY_PREFIX + runId;
		LoyaltyImportHooks hook = hooks.getIfAvailable();
		for (int from = 0; from < kept.size(); from += CHUNK) {
			List<Member> chunk = kept.subList(from, Math.min(kept.size(), from + CHUNK));
			List<Issue> late = new ArrayList<>();
			Integer written = transactions
					.execute(status -> writeChunk(chunk, functionId, createdBy, now, levels, hook, late));
			counts.imported += written == null ? 0 : written;
			counts.refused += late.size();
			issues.addAll(late);
			progress.done = from + chunk.size();
			jdbc.progress(runId, progress.done, counts.imported, counts.refused);
		}
		log.info("Loyalty import {}: {} members written in {} ms", runId, counts.imported, ms(started));
		writeLines(runId, issues);
		finish(runId, "DONE", null, null, counts);
		AdminEvents adminEvents = events.getIfAvailable();
		if (adminEvents != null) {
			Run run = jdbc.run(runId);
			adminEvents.loyaltyMembersImported(user, runId, run == null ? null : run.fileName, counts.read,
					counts.imported, counts.refused, counts.warned);
		}
	}

	/**
	 * The card check on the whole list (LoyaltyCardCheck: its form, the file's duplicates, every place), a card an import
	 * made named as ALREADY_IMPORTED, then the phones (unique in the register and in the file). The lines kept, in order.
	 */
	List<Member> checkWholeFile(List<Member> members, List<Issue> issues) {
		List<String> cards = new ArrayList<>(members.size());
		members.forEach(m -> cards.add(m.card));
		List<LoyaltyCardRefusal> refusals = cardCheck.check(cards);

		Set<String> taken = new HashSet<>();
		for (int i = 0; i < members.size(); i++) {
			if (refusals.get(i) != null && LoyaltyCardRefusal.TAKEN.equals(refusals.get(i).getCode())) {
				taken.add(members.get(i).card);
			}
		}
		Map<String, String> createdBy = taken.isEmpty() ? new HashMap<>() : jdbc.createdBy(taken);
		Map<Long, LocalDateTime> runs = jdbc.runStarts(importRuns(createdBy.values()));

		Map<String, String> phones = new HashMap<>();
		jdbc.eachPhone((phone, card) -> phones.putIfAbsent(LoyaltyService.normalizePhone(phone), card));
		Map<String, Integer> seen = new HashMap<>();
		List<Member> kept = new ArrayList<>(members.size());
		for (int i = 0; i < members.size(); i++) {
			Member m = members.get(i);
			LoyaltyCardRefusal refusal = refusals.get(i);
			if (refusal != null) {
				issues.add(cardIssue(m, refusal.getCode(), refusal.getParams(), createdBy, runs));
			} else if (seen.containsKey(m.phone)) {
				issues.add(refused(m, 4, LoyaltyImportTexts.PHONE_DUPLICATE, "phone", m.phone, "firstRow",
						seen.get(m.phone)));
			} else if (phones.containsKey(m.phone)) {
				issues.add(refused(m, 4, LoyaltyImportTexts.PHONE_TAKEN, "phone", m.phone, "card", phones.get(m.phone)));
			} else {
				seen.put(m.phone, m.row);
				kept.add(m);
			}
		}
		return kept;
	}

	/** A card refused: a member's card an import made is ALREADY_IMPORTED (its run and date), else the check's code. */
	private static Issue cardIssue(Member m, String code, Map<String, Object> params, Map<String, String> createdBy,
			Map<Long, LocalDateTime> runs) {
		if (LoyaltyCardRefusal.TAKEN.equals(code)) {
			Long run = importRun(createdBy.get(m.card.toUpperCase(Locale.ROOT)));
			if (run != null) {
				LocalDateTime at = runs.get(run);
				return refused(m, 1, LoyaltyImportTexts.ALREADY_IMPORTED, "card", m.card, "run", run, "date",
						at == null ? "?" : at.format(DATE));
			}
		}
		Map<String, Object> p = new java.util.LinkedHashMap<>(params);
		p.put("card", m.card);
		return new Issue(m.row, LoyaltyImportTexts.REFUSED, 1, m.card, code, p);
	}

	private static Issue refused(Member m, int column, String code, Object... keyValues) {
		return new Issue(m.row, LoyaltyImportTexts.REFUSED, column, m.card, code, LoyaltyImportChecks.params(keyValues));
	}

	/** "IMPORT:12" → 12; another creator → null. */
	static Long importRun(String createdBy) {
		if (createdBy == null || !createdBy.startsWith(CREATED_BY_PREFIX)) {
			return null;
		}
		try {
			return Long.valueOf(createdBy.substring(CREATED_BY_PREFIX.length()).trim());
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private static Set<Long> importRuns(java.util.Collection<String> creators) {
		Set<Long> ids = new HashSet<>();
		for (String c : creators) {
			Long id = importRun(c);
			if (id != null) {
				ids.add(id);
			}
		}
		return ids;
	}

	/**
	 * One chunk, in its transaction: its cards and phones asked again (a member enrolled meanwhile), the members, their
	 * opening rows, the hooks. Returns the members written; the lines refused now are added to late.
	 */
	private int writeChunk(List<Member> chunk, Long functionId, String createdBy, LocalDateTime now,
			LoyaltyLevels.Settings levels, LoyaltyImportHooks hook, List<Issue> late) {
		List<String> cards = new ArrayList<>(chunk.size());
		List<String> phoneList = new ArrayList<>(chunk.size());
		chunk.forEach(m -> {
			cards.add(m.card);
			phoneList.add(m.phone);
		});
		Map<String, String> cardsNow = jdbc.createdBy(cards);
		Map<String, String> phonesNow = jdbc.phonesTaken(phoneList);
		List<Member> write = new ArrayList<>(chunk.size());
		for (Member m : chunk) {
			if (cardsNow.containsKey(m.card.toUpperCase(Locale.ROOT))) {
				Long run = importRun(cardsNow.get(m.card.toUpperCase(Locale.ROOT)));
				late.add(run != null ? refused(m, 1, LoyaltyImportTexts.ALREADY_IMPORTED, "card", m.card, "run", run,
						"date", "?") : refused(m, 1, LoyaltyCardRefusal.TAKEN, "card", m.card));
			} else if (phonesNow.containsKey(m.phone)) {
				late.add(refused(m, 4, LoyaltyImportTexts.PHONE_TAKEN, "phone", m.phone, "card", phonesNow.get(m.phone)));
			} else {
				write.add(m);
			}
		}
		if (write.isEmpty()) {
			return 0;
		}
		jdbc.insertMembers(write, functionId, createdBy, now, now, levels);
		List<String> written = new ArrayList<>(write.size());
		write.forEach(m -> written.add(m.card));
		Map<String, Long> ids = jdbc.ids(written);
		List<long[]> openings = new ArrayList<>();
		for (Member m : write) {
			if (m.balance > 0) {
				Long id = ids.get(m.card.toUpperCase(Locale.ROOT));
				if (id == null) {
					throw new IllegalStateException("member " + m.card + " not found after its insert");
				}
				openings.add(new long[] { id, m.balance });
			}
		}
		if (!openings.isEmpty()) {
			jdbc.insertOpenings(openings, createdBy, now);
		}
		if (hook != null) {
			hook.membersImported(written);
		}
		return write.size();
	}

	/**
	 * 3.8.0: the levels of the active programme (HoLoyaltyReceiver's choice: the current active programmes, the first);
	 * OFF when its levels are off or none is active.
	 */
	private LoyaltyLevels.Settings activeLevels(LocalDate today) {
		return LoyaltyLevels.Settings.of(programs.findCurrentActivePrograms(today).stream().findFirst().orElse(null));
	}

	private void writeLines(long runId, List<Issue> issues) {
		issues.sort(Comparator.comparingInt((Issue i) -> i.row)
				.thenComparing(i -> LoyaltyImportTexts.REFUSED.equals(i.level) ? 0 : 1).thenComparingInt(i -> i.column));
		jdbc.insertLines(runId, issues);
	}

	// ─── Reading the runs ────────────────────────────────────────────

	/** A run, with the live progress when it is the one going on. */
	public Run run(long id) {
		Run run = jdbc.run(id);
		if (run == null) {
			throw LoyaltyImportException.runNotFound(id);
		}
		Live current = live.get();
		if (current != null && current.runId == id && "RUNNING".equals(run.status)) {
			run.phase = current.phase;
			run.progressDone = current.done;
			run.progressTotal = current.total;
			if ("READING".equals(current.phase)) {
				run.linesRead = current.done;
			}
		}
		return run;
	}

	/** The run going on, or null. */
	public Run current() {
		Live current = live.get();
		return current == null ? null : run(current.runId);
	}

	// ─── The start of the application ────────────────────────────────

	/** A run left RUNNING by a stop of the server is INTERRUPTED; the temporary files left are deleted. */
	@EventListener(ApplicationReadyEvent.class)
	public void cleanUpAtStart() {
		try {
			int interrupted = jdbc.interruptRunning(clock.get());
			if (interrupted > 0) {
				log.warn("Loyalty import: {} run(s) left running by the last stop marked INTERRUPTED", interrupted);
			}
		} catch (RuntimeException e) {
			log.warn("Loyalty import: the runs left running could not be marked ({})", e.toString());
		}
		if (Files.isDirectory(folder)) {
			try (DirectoryStream<Path> files = Files.newDirectoryStream(folder)) {
				for (Path f : files) {
					delete(f.toFile());
				}
			} catch (IOException e) {
				log.warn("Loyalty import: the temporary folder could not be cleaned ({})", e.toString());
			}
		}
	}

	@PreDestroy
	public void stop() {
		executor.shutdownNow();
	}

	// ─── Helpers ─────────────────────────────────────────────────────

	private static void delete(File file) {
		if (file != null) {
			try {
				Files.deleteIfExists(file.toPath());
			} catch (IOException e) {
				log.warn("Loyalty import: {} could not be deleted ({})", file, e.toString());
			}
		}
	}

	private static Map<String, Object> detail(Throwable e) {
		Map<String, Object> p = new HashMap<>();
		String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
		p.put("detail", message.length() > 300 ? message.substring(0, 300) : message);
		return p;
	}

	private static long ms(long since) {
		return (System.nanoTime() - since) / 1_000_000;
	}
}
