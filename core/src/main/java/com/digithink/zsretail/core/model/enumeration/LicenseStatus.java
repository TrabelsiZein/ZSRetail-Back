package com.digithink.zsretail.core.model.enumeration;

/** The licence of this installation. Every value but VALID and WARNING stops the application (402), each for its own reason. */
public enum LicenseStatus {
    /** No license has been uploaded yet. */
    MISSING,
    /** License exists and is valid, expiry > 14 days away. */
    VALID,
    /** License exists and is valid, but expires within 14 days. */
    WARNING,
    /** License exists but the expiry date has passed. */
    EXPIRED,
    /** 3.13.0: made for another machine than this one. */
    OTHER_MACHINE,
    /** A license of before the ID of the hardware, after the last day it is taken (LicenseFile.OLD_FORMAT_END): a new one is needed. */
    OLD_FORMAT,
    /** 3.13.0: its content is not the one that was signed, or was signed by somebody else. */
    BAD_SIGNATURE,
    /** 3.13.0: this PC gives no value an ID can be made of. */
    MACHINE_UNUSABLE,
    /** 3.13.0: the application was built without the public key (license/public_key.pem): it checks no license, the one in place neither. */
    KEY_MISSING;

    public boolean isBlocking() {
        return this != VALID && this != WARNING;
    }
}
