package com.digithink.zsretail.core.service;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import javax.annotation.PostConstruct;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.model.LicenseRecord;
import com.digithink.zsretail.core.model.enumeration.LicenseStatus;
import com.digithink.zsretail.core.repository.LicenseRecordRepository;
import com.digithink.zsretail.core.service.LicenseFile.Refusal;
import com.digithink.zsretail.core.service.LicenseFile.Refused;

import lombok.RequiredArgsConstructor;

/**
 * Core licensing service: checks an uploaded license file and says the status of the current one.
 *
 * What a license says is read from its signed file ({@link LicenseFile}), at the upload and afterwards: the columns of
 * license_record are for the screen and the history, changing them in the database changes nothing.
 */
@Service
@RequiredArgsConstructor
public class LicenseService {

    private static final Logger log = LoggerFactory.getLogger(LicenseService.class);
    private static final int WARNING_DAYS = 14;

    private final LicenseRecordRepository licenseRepo;
    private final MachineFingerprintService machineFingerprintService;

    private PublicKey publicKey;

    /** The last stored file checked and what came out: every request asks for the status, one signature check per file is enough. */
    private volatile Checked lastChecked;

    @RequiredArgsConstructor
    private static class Checked {
        private final String text;
        /** Null when refused. */
        private final LicenseFile file;
        private final LicenseStatus refused;
    }

    @PostConstruct
    private void loadPublicKey() {
        try (InputStream is = getClass().getResourceAsStream("/license/public_key.pem")) {
            if (is == null) {
                log.error("License public key: /license/public_key.pem is not in this application (a WAR built without it). No license can be"
                        + " checked, the one in place neither: the application is stopped (KEY_MISSING) until a WAR built with the key is installed.");
                return;
            }
            String pem = new String(is.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] keyBytes = Base64.getDecoder().decode(pem);
            publicKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(keyBytes));
            log.info("License public key loaded successfully");
        } catch (Exception e) {
            log.error("Failed to load license public key: {}", e.getMessage());
        }
    }

    // ─── Status ──────────────────────────────────────────────────────────────

    public LicenseStatus getStatus() {
        return licenseRepo.findByCurrentLicenseTrue().map(this::statusOf).orElse(LicenseStatus.MISSING);
    }

    private LicenseStatus statusOf(LicenseRecord current) {
        Checked checked = check(current.getRawJson());
        if (checked.refused != null) return checked.refused;
        // An ID read here that is not this one is read again in the background: a Windows that answered badly once stops nobody for the day
        machineFingerprintService.licenceIs(checked.file.getInstallationId());
        switch (machineFingerprintService.getState()) {
            case READ:
                if (!isThisMachine(checked.file)) return LicenseStatus.OTHER_MACHINE;
                break;
            case UNUSABLE:
                return LicenseStatus.MACHINE_UNUSABLE;
            default:
                // Windows did not answer yet: that says nothing against this license, it goes on until the ID is read
                break;
        }
        long daysLeft = daysLeft(checked.file);
        if (daysLeft < 0)  return LicenseStatus.EXPIRED;
        if (daysLeft <= WARNING_DAYS) return LicenseStatus.WARNING;
        return LicenseStatus.VALID;
    }

    /** Negative without a license, or with one refused for another reason than its date. */
    public long getDaysUntilExpiry() {
        LicenseRecord current = licenseRepo.findByCurrentLicenseTrue().orElse(null);
        if (current == null) return -1L;
        LicenseStatus status = statusOf(current);
        return status.isBlocking() && status != LicenseStatus.EXPIRED ? -1L : daysLeft(check(current.getRawJson()).file);
    }

    private static long daysLeft(LicenseFile file) {
        return ChronoUnit.DAYS.between(LocalDate.now(), file.getExpiresAt());
    }

    private Checked check(String text) {
        Checked last = lastChecked;
        if (last != null && Objects.equals(last.text, text)) return last;
        Checked now;
        try {
            now = new Checked(text, read(text), null);
        } catch (Refused e) {
            now = new Checked(text, null, refusedStatus(e.getRefusal()));
            log.warn("The current license is refused: {}", e.getMessage());
        }
        lastChecked = now;
        return now;
    }

    /** A license in place that cannot be read: the old format and the application without its key say so, anything else is a changed file. */
    private static LicenseStatus refusedStatus(Refusal refusal) {
        switch (refusal) {
            case LICENSE_OLD_FORMAT:
                return LicenseStatus.OLD_FORMAT;
            case LICENSE_KEY_MISSING:
                return LicenseStatus.KEY_MISSING;
            default:
                return LicenseStatus.BAD_SIGNATURE;
        }
    }

    private LicenseFile read(String text) {
        if (publicKey == null) {
            throw new Refused(Refusal.LICENSE_KEY_MISSING);
        }
        return LicenseFile.read(text == null ? "" : text, publicKey);
    }

    public Optional<LicenseRecord> getCurrentLicense() {
        return licenseRepo.findByCurrentLicenseTrue();
    }

    public List<LicenseRecord> getLicenseHistory() {
        return licenseRepo.findAllByOrderByUploadedAtDesc();
    }

    // ─── Upload ───────────────────────────────────────────────────────────────

    /**
     * Checks a license file, then keeps it as the new current license. Throws {@link Refused} with its reason; a refused
     * file changes nothing, the current license stays.
     * <p>
     * One transaction: the license in place stops being the current one and the new one takes its place together, or neither. Before,
     * a failure of the database between the two left the installation without a current license, stopped.
     */
    @Transactional
    public LicenseRecord uploadLicense(String licenseJson) {
        LicenseFile file = read(licenseJson);
        switch (machineFingerprintService.readNow()) {
            case NOT_READ:
                throw new Refused(Refusal.LICENSE_MACHINE_NOT_READ);
            case UNUSABLE:
                throw new Refused(Refusal.LICENSE_MACHINE_UNUSABLE);
            default:
                break;
        }
        if (!isThisMachine(file)) {
            throw new Refused(Refusal.LICENSE_OTHER_MACHINE);
        }
        if (daysLeft(file) < 0) {
            throw new Refused(Refusal.LICENSE_EXPIRED);
        }

        // Persist
        String uploadedBy = getCurrentUsername();
        licenseRepo.clearCurrentLicense();

        LicenseRecord record = new LicenseRecord();
        record.setCompanyName(file.getCompany());
        record.setInstallationId(file.getInstallationId());
        record.setIssuedAt(file.getIssuedAt());
        record.setExpiresAt(file.getExpiresAt());
        record.setRawJson(licenseJson);
        record.setUploadedAt(LocalDateTime.now());
        record.setUploadedBy(uploadedBy);
        record.setCurrentLicense(true);
        record.setCreatedBy(uploadedBy);

        LicenseRecord saved = licenseRepo.save(record);
        log.info("License uploaded: company='{}', installationId='{}', expires={}, by={}",
                file.getCompany(), mask(file.getInstallationId()), file.getExpiresAt(), uploadedBy);
        return saved;
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private String getCurrentUsername() {
        try {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            return (auth != null && auth.getName() != null) ? auth.getName() : "system";
        } catch (Exception e) {
            return "system";
        }
    }

    private String mask(String id) {
        if (id == null || id.length() < 12) return "N/A";
        return id.substring(0, 6) + "..." + id.substring(id.length() - 6);
    }

    private boolean isThisMachine(LicenseFile file) {
        return file.getInstallationId().equalsIgnoreCase(machineFingerprintService.getInstallationId());
    }
}
