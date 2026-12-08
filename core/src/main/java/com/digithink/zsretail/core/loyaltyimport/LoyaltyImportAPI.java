package com.digithink.zsretail.core.loyaltyimport;

import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportChecks.Issue;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportJdbc.Run;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ZZDataInitializer;

/**
 * 3.7.0, loyalty members step 2b: the members import's API, at the head office (step 2d: the Data import page's tab
 * "Adhérents fidélité"). Every call
 * needs the right {@value ZZDataInitializer#LOYALTY_IMPORT_PERMISSION} (403 LOYALTY_IMPORT_FORBIDDEN). A refusal:
 * {error (in the language asked), code, params}. lang: fr (default), en, ar.
 * <ul>
 * <li>POST /loyalty/import/runs?dryRun=true|false&amp;memberFunctionId=&amp;fileName=: the .xlsx file as the request's
 * body (application/octet-stream, at most 100 MB). 202 and the run (RUNNING); the file's whole refusals at once (400:
 * empty, not .xlsx, no sheet, header, too big; 409: another import running; 400: the function).</li>
 * <li>GET /loyalty/import/runs: the last runs; GET /runs/current: the run going on (204 none); GET /runs/{id}: a run,
 * its phase and progress while it runs, its counts.</li>
 * <li>GET /runs/{id}/lines?severity=REFUSED|WARNING&amp;page=&amp;size=: its lines (row, level, column, card, code,
 * params, message), in the file's order.</li>
 * <li>GET /runs/{id}/report: the report file (.xlsx); GET /template: the empty import file.</li>
 * </ul>
 */
@RestController
@RequestMapping("/loyalty/import")
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
public class LoyaltyImportAPI {

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

	private final LoyaltyMemberImport imports;
	private final CurrentUserProvider users;

	public LoyaltyImportAPI(LoyaltyMemberImport imports, CurrentUserProvider users) {
		this.imports = imports;
		this.users = users;
	}

	private void requireRight() {
		if (!users.currentUserHasPermission(ZZDataInitializer.LOYALTY_IMPORT_PERMISSION)) {
			throw LoyaltyImportException.forbidden(ZZDataInitializer.LOYALTY_IMPORT_PERMISSION);
		}
	}

	private static ResponseEntity<Object> refusal(LoyaltyImportException e, String lang) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("error", LoyaltyImportTexts.text(lang, e.getCode(), e.getParams()));
		body.put("code", e.getCode());
		body.put("params", e.getParams());
		return ResponseEntity.status(e.getStatus()).body(body);
	}

	@PostMapping("/runs")
	public ResponseEntity<Object> start(HttpServletRequest request,
			@RequestParam(defaultValue = "true") boolean dryRun,
			@RequestParam(required = false) Long memberFunctionId,
			@RequestParam(required = false) String fileName,
			@RequestParam(required = false) String lang) {
		try {
			requireRight();
			if (request.getContentLengthLong() > LoyaltyImportFile.MAX_BYTES) {
				throw LoyaltyImportException.tooBig();
			}
			Run run = imports.start(request.getInputStream(), fileName, dryRun, memberFunctionId,
					users.getCurrentUser());
			return ResponseEntity.status(202).body(view(run, lang));
		} catch (LoyaltyImportException e) {
			return refusal(e, lang);
		} catch (IOException e) {
			return refusal(new LoyaltyImportException(400, LoyaltyImportException.FAILED,
					LoyaltyImportChecks.params("detail", e.toString())), lang);
		}
	}

	@GetMapping("/runs")
	public ResponseEntity<Object> runs(@RequestParam(defaultValue = "50") int limit,
			@RequestParam(required = false) String lang) {
		try {
			requireRight();
			List<Map<String, Object>> list = new ArrayList<>();
			for (Run run : imports.jdbc().runs(Math.max(1, Math.min(limit, 500)))) {
				list.add(view(run, lang));
			}
			return ResponseEntity.ok(list);
		} catch (LoyaltyImportException e) {
			return refusal(e, lang);
		}
	}

	@GetMapping("/runs/current")
	public ResponseEntity<Object> current(@RequestParam(required = false) String lang) {
		try {
			requireRight();
			Run run = imports.current();
			return run == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(view(run, lang));
		} catch (LoyaltyImportException e) {
			return refusal(e, lang);
		}
	}

	@GetMapping("/runs/{id}")
	public ResponseEntity<Object> run(@PathVariable long id, @RequestParam(required = false) String lang) {
		try {
			requireRight();
			return ResponseEntity.ok(view(imports.run(id), lang));
		} catch (LoyaltyImportException e) {
			return refusal(e, lang);
		}
	}

	@GetMapping("/runs/{id}/lines")
	public ResponseEntity<Object> lines(@PathVariable long id, @RequestParam(required = false) String severity,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size,
			@RequestParam(required = false) String lang) {
		try {
			requireRight();
			imports.run(id);
			String level = severity == null || severity.trim().isEmpty() ? null : severity.trim().toUpperCase();
			int s = Math.max(1, Math.min(size, 500));
			int p = Math.max(0, page);
			List<Map<String, Object>> content = new ArrayList<>();
			for (Issue issue : imports.jdbc().lines(id, level, p * s, s)) {
				Map<String, Object> m = new LinkedHashMap<>();
				m.put("row", issue.row);
				m.put("severity", issue.level);
				m.put("column", issue.column);
				m.put("columnName", issue.column >= 1 && issue.column <= LoyaltyImportFile.COLUMNS
						? LoyaltyImportTexts.column(lang, issue.column) : null);
				m.put("card", issue.card);
				m.put("code", issue.code);
				m.put("params", issue.params);
				m.put("message", LoyaltyImportTexts.text(lang, issue.code, issue.params));
				content.add(m);
			}
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("content", content);
			body.put("page", p);
			body.put("size", s);
			body.put("totalElements", imports.jdbc().countLines(id, level));
			return ResponseEntity.ok(body);
		} catch (LoyaltyImportException e) {
			return refusal(e, lang);
		}
	}

	@GetMapping("/runs/{id}/report")
	public ResponseEntity<Object> report(@PathVariable long id, @RequestParam(required = false) String lang,
			HttpServletResponse response) throws IOException {
		try {
			requireRight();
			Run run = imports.run(id);
			response.setContentType(LoyaltyImportFile.CONTENT_TYPE);
			response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\""
					+ LoyaltyImportReport.fileName(run) + "\"");
			LoyaltyImportReport.write(run, imports.jdbc(), lang, response.getOutputStream());
			return null;
		} catch (LoyaltyImportException e) {
			return refusal(e, lang);
		}
	}

	@GetMapping("/template")
	public ResponseEntity<Object> template(@RequestParam(required = false) String lang, HttpServletResponse response)
			throws IOException {
		try {
			requireRight();
			response.setContentType(LoyaltyImportFile.CONTENT_TYPE);
			response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"modele-import-adherents.xlsx\"");
			LoyaltyImportFile.template(response.getOutputStream());
			return null;
		} catch (LoyaltyImportException e) {
			return refusal(e, lang);
		}
	}

	/** A run for the front: its values, its error said in the language asked. */
	static Map<String, Object> view(Run run, String lang) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", run.id);
		m.put("fileName", run.fileName);
		m.put("fileSize", run.fileSize);
		m.put("dryRun", run.dryRun);
		m.put("status", run.status);
		m.put("phase", run.phase);
		m.put("login", run.createdBy);
		m.put("userName", run.userName);
		m.put("memberFunctionId", run.memberFunctionId);
		m.put("memberFunctionName", run.memberFunctionName);
		m.put("startedAt", run.startedAt == null ? null : run.startedAt.format(TIME));
		m.put("endedAt", run.endedAt == null ? null : run.endedAt.format(TIME));
		m.put("linesRead", run.linesRead);
		m.put("imported", run.imported);
		m.put("refused", run.refused);
		m.put("warnings", run.warnings);
		m.put("progressDone", run.progressDone);
		m.put("progressTotal", run.progressTotal);
		m.put("errorCode", run.errorCode);
		m.put("errorParams", run.errorParams);
		m.put("error", run.errorCode == null ? null : LoyaltyImportTexts.text(lang, run.errorCode, run.errorParams));
		return m;
	}
}
