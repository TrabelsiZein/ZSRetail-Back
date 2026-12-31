# On-prem licensing

A signed file, checked by the back end without internet, that works on **one physical machine**. Rewritten in 3.13.0: the ID of the machine is
its hardware's. The licences of before are taken until **2027-02-28** (3.13.1, "The old format" below), then refused.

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
- **A value that proves nothing is not used**: empty, one character repeated (all 0, all F), a UUID of one byte repeated (FE FE FE...), "To be filled by
  O.E.M.", "Default string", "Type2 - Board Serial Number", "Unknow", the factory UUIDs seen on many PCs (`03000200-0400-...`, `11111111-2222-3333-4444-555555555555`,
  `00112233-4455-6677-8899-AABBCCDDEEFF`...; the lists are in `MachineId`). The system disk's serial takes its place, and the Licence page says it with the serial.
  The disk proves nothing either: the one good value alone (a virtual machine). None at all: **no ID** (`UNUSABLE`), a message, no licence possible.
- **A system disk Windows cannot name** (a mirror or a dynamic disk of Windows, a storage space: no physical disk behind the system drive) is a disk that proves
  nothing, not a failed read: the one good value alone is the ID. Before, such a PC never had an ID.
- **A failed read is not a value.** A timeout, an error of WMI, an answer cut before its end: tried again during the start, 3 times at most and **60 seconds in all,
  never more** (a question to Windows gets what is left of them), then in the background (after 15 seconds, then twice as long each time, 10 minutes at most) until Windows answers. Meanwhile
  there is no ID (`NOT_READ`), never another one. A value missing or worthless, a disk not named too, is believed only when two reads in a row say the same.
- **An ID that is not the one of the licence in place is read again**, every minute, for as long as they differ (`MachineFingerprintService.licenceIs`, said by
  `LicenseService` at each look at the licence). A Windows that answered badly at its start, twice the same, gives the right values at a later read: the status is
  `VALID` again **by itself, without a restart** (the pages show it at their next reading of `/config`). A really different machine gives the same other ID at each
  read and stays `OTHER_MACHINE`: no day of grace. One WARN line when these reads begin, one when the ID changes; the reads that change nothing are DEBUG lines.
- **Meanwhile a valid licence goes on**: its signature, its version and its end are checked, the machine is not. The page shows it in red and each failed read is a WARN
  line ("Machine ID: the hardware could not be read"). The limit of this choice: a cloned PC where somebody breaks WMI on purpose is not stopped.
- **The account of the Tomcat service** (`LocalService`) is enough: these classes are open to every account of the PC. The reading is a
  PowerShell started by its whole path. A site that forbids PowerShell to that account (AppLocker) has no ID: `NOT_READ`.
- **What changes the ID**: another motherboard, a BIOS update that writes other numbers (rare), and another system disk on the PCs that use its serial. Not:
  Windows installed again, another disk on the other PCs, another network card, another name of the PC.
- **A virtual machine** has the UUID its host gives it. Copied with its UUID, it is the same machine for the licence.

**The rules of `MachineId` never change once a licence of version 2 was given**: a filler added to a list, and the PCs that have it get another ID, their licence
refused. `MachineIdTest.neverChanges`. The lists were completed on 2026-12-29, before the first one.

## The licence file (`LicenseFile`)

```json
{ "data": { "version": 2, "company": "...", "installationId": "<the ID>", "issuedAt": "2026-12-29", "expiresAt": "2027-12-31" },
  "signature": "<base 64, SHA256withRSA of the compact JSON of data>" }
```

Every field of `data` is signed, `version` too. A file without `version` is of the old format (below). The signature is checked
first: nothing is believed of a changed file. It is checked on the compact JSON written by a mapper of `LicenseFile`'s own, never the application's: no setting of
Jackson (an indentation, another version) can make the licences in place changed files.

**The public key** is in the WAR (`core/src/main/resources/license/public_key.pem`, not in git). A WAR without it checks no licence, the one in place neither:
- **the packaging of the two WARs fails without the file** (maven-enforcer, `licence-public-key`, at `prepare-package` of store and headoffice; the parent pom), with
  a message that says where to put it. Compiling and testing need no key;
- a WAR that lacks it all the same has the status **`KEY_MISSING`**, its own words on the pages ("Clé de vérification absente", the licence is not at fault) and an
  ERROR line at the start. Never "signature".

**The signed file counts, not the columns of `license_record`** (`raw_json` holds it): it is checked again at the start; a date or an ID changed in the
database changes nothing.

## The old format, until 2027-02-28 (3.13.1)

3.13.0 refused it at once: 34 stores to change in one day, and a server whose Windows gives no hardware value could have no licence at all. A file without
`version`, its signature valid, is taken **until 2027-02-28 included** (`LicenseFile.OLD_FORMAT_END`, a constant: no configuration key; the same date in `LicenseGenerator`).

- **Its machine is the old ID** (`OldMachineId`): `SHA-256("<MachineGuid>|<serial of the system volume>")`, spaces out, upper case; the serial from `vol`, or from
  `Win32_LogicalDisk` when `vol` writes none. The rules are those of 3.11.0, letter for letter: never change them. The hardware ID counts for nothing in it, read or not.
- **Read only when it is needed**: an old licence in place or uploaded, or no valid licence. In the background (no request waits), 20 seconds per command, kept once read.
  A failed read is never another ID: tried again after 1 minute, then twice as long each time, 10 minutes at most; the licence in place goes on, an upload waits for the
  read and is refused with `LICENSE_MACHINE_NOT_READ`. Until the first read ends (under a second) an old licence of another machine passes.
- **Its end** is its own or 2027-02-28, the earlier: for the status, the days left, the 14 days of `WARNING` (from 2027-02-14) and the date of the Licence page. The column
  `expires_at` of a licence uploaded before keeps what the file says. The day after 2027-02-28: `OLD_FORMAT`, stopped.
- **Without a valid licence, one INFO line per start gives the whole old ID**: "No valid licence. Old machine ID, ...". The page never shows it: the ID of the page is the
  hardware's. This is how a machine without a hardware ID gets a licence (`LicenseGenerator --old`).
- `MachineFingerprintService.licenceIs` is told null: with an old ID the hardware would be read again every minute for nothing.
- With an old licence valid and the hardware not read, the page is green and still says in red that the ID is not known: that is true, and a version 2 cannot be made there.
- PCs installed from one disk image have the same old ID: until that day one old licence works on all of them, as before 3.13.0.

**After 2027-02-28**: delete `OldMachineId`, `LicenseFile.isOld` and `--old`. A machine whose Windows gives no hardware value needs its answer before that day.

## Statuses and refusals

| Status (`GET /config`, `GET /license/status`) | The application |
|---|---|
| `VALID`, `WARNING` (14 days or less) | works |
| `MISSING`, `EXPIRED`, `OTHER_MACHINE`, `OLD_FORMAT`, `BAD_SIGNATURE`, `MACHINE_UNUSABLE`, `KEY_MISSING` | stopped: 402 `{licenseError, status}` (`LicenseFilter`), but the sign-in, `/config`, the company and the licence |

`POST /admin/license/upload` (right of the Licence page): 400 `{error, code}`, the sentence in the language of the screen (`serverErrors.<code>`). A refused
file changes nothing, the licence in place stays. The upload is one transaction: the licence in place stops being the current one and the new one takes its
place together, or neither.

| Code | When |
|---|---|
| `LICENSE_OTHER_MACHINE` | made for another machine |
| `LICENSE_OLD_FORMAT` | a licence of before 3.13.0, after 2027-02-28 |
| `LICENSE_EXPIRED` | its end is passed (until 3.12.0 such a file was taken, and replaced the good one) |
| `LICENSE_BAD_SIGNATURE` | changed, or not made by us |
| `LICENSE_FILE_INVALID` | not a licence, or of a version this application does not know |
| `LICENSE_MACHINE_NOT_READ` | Windows does not give the hardware values now (or, for an old licence, the values of the old ID): again in a minute |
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
java LicenseGenerator.java "<company>" "<installationId>" "<expiresAt>" [--old]
```

It writes `license-<company>-<first 8 characters of the ID>.json` and never writes over a file. When a licence is needed, and when to upload it:
`docs/deploy-note.md`, "The licence of each machine".

**Its register**, `LicenseGenerator/licences-given.tsv` (not in git: it names the customers and their machines): one line per licence made. An ID asked for
another company than the one it was given to is said in a WARNING, and the licence is made all the same: either the ID was copied from the wrong page, or two PCs
have hardware that says the same (factory values not yet in the lists of `MachineId`: one licence would then work on both).

Do not make a new pair of keys unless the private one is known to somebody else: every licence would be refused.

## The key of the sign-ins

`SignInKey` (`sign-in.md`) knows its installation by this ID: **the first start of 3.13.0 finds another ID and makes a new key, everybody signs in again
once**. Then nothing changes from one start to the next. While the ID is not read, the key in place is kept. The key follows the ID read at the start: a
start that read a wrong ID (corrected by the reads of every minute) makes a new key, and the next start, with the right ID, one more.

## Tests

`MachineIdTest`, `MachineFingerprintServiceTest` (with the real reading of the PC that runs it; `readAgain`, `otherMachine`, `diskNotFound`, `startLimit`),
`LicenseServiceTest` (keys of its own; the generator run for real, with its register; `keyMissing`, `readAgain`), `OldLicenseTest` and `OldMachineIdTest` (the old format), `SignInKeyTest.machineNotRead`. Front:
`tools/license-check.mjs`.
