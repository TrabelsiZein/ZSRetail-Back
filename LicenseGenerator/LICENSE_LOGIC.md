# ZS Retail licence: how it works

For who makes the licences. The application's side in detail: `docs/modules/licensing.md`.

## In short

A licence is a small JSON file signed with our private key. The application has the public key, checks the signature without internet, and accepts the
file **on one physical machine only**: the one whose ID is written in it.

| | |
|---|---|
| **installationId** | the ID of the machine, 64 characters, shown by its Licence page |
| **the licence file** | made here, uploaded by the administrator on the Licence page |
| **public_key.pem** | in the application, checks |
| **private_key.pem** | here only, signs. **Never sent, printed nor committed** |

## Making a licence

1. On the machine, in ZS Retail **3.13.0 or later**: user menu > Licence > "Copier". The page opens without a valid licence too.
2. Here, from this folder:
   ```
   java LicenseGenerator.java "<company>" "<installationId>" "<expiresAt YYYY-MM-DD>"
   ```
   Example: `java LicenseGenerator.java "Client ABC" "A1B2...F9" "2030-12-31"`
3. Send the file it names, `license-<company>-<first 8 characters of the ID>.json`, to be uploaded on **that machine's** Licence page.

- One run per machine. The name has the company, so a run does not write over another customer's file; the 8 characters tell the PCs of one customer apart; the
  same machine again ends with `-2`, `-3`. No file is ever written over.
- It refuses an ID that does not have 64 characters and a date already passed.
- **An ID copied from a version before 3.13.0 is worth nothing for this command**: it looks the same, the licence would be refused ("made for another machine").

### The old format, until 2027-02-28 (3.13.1)

For a machine that cannot have its new licence yet, or whose Licence page shows no ID (Windows does not give the hardware values):
```
java LicenseGenerator.java "<company>" "<OLD installationId>" "<expiresAt>" --old
```
- **The ID is the old one**: the Licence page of 3.12.0 or before, or the log of 3.13.1 without a valid licence, line "Old machine ID". Never the one the page of 3.13 shows.
- An end after 2027-02-28 is cut to that day: the application takes no old licence after it. After that day `--old` is refused.
- PCs installed from one disk image have the same old ID: one such licence works on all of them.

## The register of the licences made

`licences-given.tsv`, in this folder, written by the generator: one line per licence made, separated by tabs: the date, the ID, the end, the company, the file.
**Not in git** (`.gitignore`): it names the customers and their machines. Keep it with the private key, on the PC that makes the licences.

When the ID asked for is already in it **for another company**, the generator writes a WARNING with the lines found, and makes the licence all the same. One
machine has one ID, so there are two cases:
- the ID was copied from the Licence page of another machine: ask for the right one, do not send the file;
- two PCs really show the same ID: their UUID and motherboard serial are factory values the application does not know yet, and one licence works on both. Tell
  the developers before sending, with the model of the PCs.

The same company again (a renewal, another spelling of its spaces or capitals) is not a warning. A licence made on another PC is not in this register.

## The ID of a machine

`SHA-256("ZSR2|UUID=<uuid>|BOARD=<serial>")` in upper case: the UUID of the PC and the serial of its motherboard, letters and digits only. When one of them proves nothing
("To be filled by O.E.M.", all 0...), the serial of the physical system disk takes its place (`|DISK=<serial>`), and the Licence page says so.
Nothing of Windows is in it: PCs installed from one disk image have different IDs.

A new licence is needed when the motherboard is changed, and when the system disk is changed on a PC whose page says that the disk is used.

## The file

```json
{
  "data": {"version":2,"company":"ABC Store","installationId":"<64 characters>","issuedAt":"2026-12-29","expiresAt":"2027-12-31"},
  "signature": "<base 64>"
}
```

- `signature`: SHA256withRSA (PKCS#1 v1.5) of the compact JSON of `data`, in UTF-8, its keys **in this order**; standard base 64.
- `version` 2 since 3.13.0. A file without it is of the old format: taken until 2027-02-28 on the machine of the old ID (3.13.1), then refused, whatever its end date.
- Private key: PKCS#8 PEM. Public key: X.509 PEM.

## What the application checks

At the upload, in this order: the signature, the version, the machine, the end date. Each has its own message. Then, at every request, the stored file is
the licence: without one, or refused, or expired, everything but the sign-in and the Licence page answers 402.
It warns from 14 days before the end.
