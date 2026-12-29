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
- **An ID copied from a version before 3.13.0 is worth nothing now**: it looks the same, the licence would be refused ("made for another machine").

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
- `version` 2 since 3.13.0. A file without it is refused ("old format"), whatever its end date.
- Private key: PKCS#8 PEM. Public key: X.509 PEM.

## What the application checks

At the upload, in this order: the signature, the version, the machine, the end date. Each has its own message. Then, at every request, the stored file is
the licence: without one, or refused, or expired, everything but the sign-in and the Licence page answers 402.
It warns from 14 days before the end.
