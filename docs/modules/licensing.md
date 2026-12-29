# On-prem licensing

A signed file, checked by the back end without internet, that works on **one physical machine**. Rewritten in 3.13.0: the ID of the machine is
its hardware's, the licences of before are refused.

## The rule

The licence depends only on the PC (or server) where ZS Retail is installed. Not on the store, its code, its place nor its type: a store and a
headoffice on the same machine have the same ID and take the same file; the same store moved to another PC needs a new licence.

## The ID of a machine (`MachineId`, `HardwareReader`, `MachineFingerprintService`)

`SHA-256("ZSR2|UUID=<uuid>|BOARD=<serial>")`, 64 characters in upper case, each value in upper case with its letters and digits only:

| Part | Windows (WMI, `root\cimv2`) |
|---|---|
| `UUID` | `Win32_ComputerSystemProduct.UUID` |
| `BOARD` | `Win32_BaseBoard.SerialNumber` |
| `DISK`, only when one of the two proves nothing | `Win32_DiskDrive.SerialNumber` of the physical disk that holds the system drive |

- **No value of Windows** (until 3.12.0: `MachineGuid` and the serial of the volume `C:`): a disk image carries them to every PC it is copied on, and
  one licence worked on all of them.
- **A value that proves nothing is not used**: empty, one character repeated (all 0, all F), "To be filled by O.E.M.", "Default string", the
  factory UUIDs seen on many PCs (lists in `MachineId`). The system disk's serial takes its place, and the Licence page says it with the serial.
  The disk proves nothing either: the one good value alone (a virtual machine). None at all: **no ID** (`UNUSABLE`), a message, no licence possible.
- **A failed read is not a value.** A timeout, an error of WMI, an answer cut before its end: tried again, 3 times during the start (about a
  minute when Windows does not answer at all), then in the background (after 15 seconds, then twice as long each time, 10 minutes at most) until Windows answers. Meanwhile
  there is no ID (`NOT_READ`), never another one. A value missing or worthless is believed only when two reads in a row say the same.
- **Meanwhile a valid licence goes on**: its signature, its version and its end are checked, the machine is not. The page shows it in red and each failed read is a WARN
  line ("Machine ID: the hardware could not be read"). The limit of this choice: a cloned PC where somebody breaks WMI on purpose is not stopped.
- **The account of the Tomcat service** (`LocalService`) is enough: these classes are open to every account of the PC. The reading is a
  PowerShell started by its whole path. A site that forbids PowerShell to that account (AppLocker) has no ID: `NOT_READ`.
- **What changes the ID**: another motherboard, a BIOS update that writes other numbers (rare), and another system disk on the PCs that use its serial. Not:
  Windows installed again, another disk on the other PCs, another network card, another name of the PC.
- **A virtual machine** has the UUID its host gives it. Copied with its UUID, it is the same machine for the licence.

**The rules of `MachineId` never change**: a filler added to a list, and the PCs that have it get another ID, their licence refused. `MachineIdTest.neverChanges`.

## The licence file (`LicenseFile`)

```json
{ "data": { "version": 2, "company": "...", "installationId": "<the ID>", "issuedAt": "2026-12-29", "expiresAt": "2027-12-31" },
  "signature": "<base 64, SHA256withRSA of the compact JSON of data>" }
```

Every field of `data` is signed, `version` too. A file without `version` is of the old format: refused, no compatibility. The signature is checked
first: nothing is believed of a changed file. The public key is in the WAR (`core/src/main/resources/license/public_key.pem`, not in git: **a WAR built without
it refuses every licence, the one in place too**).

**The signed file counts, not the columns of `license_record`** (`raw_json` holds it): it is checked again at the start; a date or an ID changed in the
database changes nothing.

## Statuses and refusals

| Status (`GET /config`, `GET /license/status`) | The application |
|---|---|
| `VALID`, `WARNING` (14 days or less) | works |
| `MISSING`, `EXPIRED`, `OTHER_MACHINE`, `OLD_FORMAT`, `BAD_SIGNATURE`, `MACHINE_UNUSABLE` | stopped: 402 `{licenseError, status}` (`LicenseFilter`), but the sign-in, `/config`, the company and the licence |

`POST /admin/license/upload` (right of the Licence page): 400 `{error, code}`, the sentence in the language of the screen (`serverErrors.<code>`). A refused
file changes nothing, the licence in place stays.

| Code | When |
|---|---|
| `LICENSE_OTHER_MACHINE` | made for another machine |
| `LICENSE_OLD_FORMAT` | a licence of before 3.13.0 |
| `LICENSE_EXPIRED` | its end is passed (until 3.12.0 such a file was taken, and replaced the good one) |
| `LICENSE_BAD_SIGNATURE` | changed, or not made by us |
| `LICENSE_FILE_INVALID` | not a licence, or of a version this application does not know |
| `LICENSE_MACHINE_NOT_READ` | Windows does not give the hardware values now: again in a minute |
| `LICENSE_MACHINE_UNUSABLE` | this PC can have no ID |
| `LICENSE_KEY_MISSING` | the WAR was built without the public key |

`GET /license/status` answers without a sign-in: the ID (a digest), `machineState`, `machineSources`. The serial of the disk (`machineDiskSerial`) only to who is signed in.

## The screens

- **The Licence page** (`views/admin/License.vue`; store `admin-license`, `/admin/license`, `read:admin-license`; headoffice twin
  `admin-headoffice-license`, `/headoffice/settings/license`, `read:admin-headoffice-license`): the status and its reason, the ID of this machine with its button "Copier"
  (also by http on a network address), what to know of that ID, the upload, the history.
- **The application stopped** (`views/admin/LicenseExpired.vue`) says the reason. Its button opens the Licence page, the only page besides the login and itself
  that a stopped licence lets through (`licenseBypassRoutes` in `router/index.js`, the headoffice twin by `meta.twinOf`). Without the right, a line asks to sign in again.
- The banner of the last 14 days (`LicenseWarningBanner.vue`) on the admin pages, never on the POS screens (3.9.0).
- The words of a status and its reason: `libs/license.js`. A status the page does not know stops the application too.
- The right is given at every start to the ADMIN role that lacks it (`ZZDataInitializer.LICENSE_ADMIN_PERMISSIONS`, `HEAD_OFFICE_ADMIN_PERMISSIONS`).

## Making a licence

`LicenseGenerator/` (developer side, never delivered; it needs `private_key.pem`, never committed): `LicenseGenerator/LICENSE_LOGIC.md`.

```
java LicenseGenerator.java "<company>" "<installationId>" "<expiresAt>"
```

It writes `license-<company>-<first 8 characters of the ID>.json` and never writes over a file. When a licence is needed, and when to upload it:
`docs/deploy-note.md`, "The licence of each machine".

Do not make a new pair of keys unless the private one is known to somebody else: every licence would be refused.

## The key of the sign-ins

`SignInKey` (`sign-in.md`) knows its installation by this ID: **the first start of 3.13.0 finds another ID and makes a new key, everybody signs in again
once**. Then nothing changes from one start to the next. While the ID is not read, the key in place is kept.

## Tests

`MachineIdTest`, `MachineFingerprintServiceTest` (with the real reading of the PC that runs it), `LicenseServiceTest` (keys of its own; the generator run for real),
`SignInKeyTest.machineNotRead`. Front: `tools/license-check.mjs`.
