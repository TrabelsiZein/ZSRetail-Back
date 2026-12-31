# ERP jobs of the stores, from the headoffice (3.14.0, in progress)

A headoffice sees the ERP jobs of its stores (on or off, schedule, last run and its result, documents waiting) and changes them. The
store may still change them on its own page: **the last change wins**, nothing is locked. Hidden without `storejobs.enabled=true` at
the headoffice (step 3); a store has no line to write.

Built: step 1 (the store's own jobs, `erp-sync.md`, "A job changed while jobs run") and step 2 (this page: the store tells its jobs and
applies the orders). **Not built yet**: the headoffice's tables, API and switch (3), its page (4), the Stores page (5), "Run now" from
there (6). Until step 3 no headoffice asks for the jobs: a store tells nothing and counts nothing.

## The rules

1. Nothing is sent by itself to a store, a new one neither.
2. An order is for one value of one job: on or off, or its schedule. It is applied with the locked change of the store's own page
   (`ErpSyncJobService.changeByHeadOffice`), so an order that arrives during a run stays. A job off has no next run.
3. Each value that really changes writes `ERP_JOB_CHANGED`, "changée par le headoffice", before and after. A value the job already has:
   nothing written, no event, its next run stays.
4. The same order received again changes nothing (its revision is kept in `hol_down_record`): what the store changed since stays.
5. "Last" is the order in which the changes reach the store. An order made while the link is cut, before a change of the store's own page,
   arrives after it and replaces it (as the settings, `store-settings.md`).
6. A store that was offline receives the last order of each value, once. An older store (before 3.14.0) ignores all of it, and receives
   the orders made meanwhile after its upgrade.
7. **An empty database starts no export.** A database made again has no cursor and is sent every order of before: an order made before
   the job's row (`created_at`) is refused, `NEW_DATABASE`. "Send again" makes a new one. The clocks of the store and of the headoffice
   are compared: a store whose clock is ahead refuses an order made in the first minutes. And a new database has every job off
   (`ZZDataInitializer`; the exports of returns and sessions were on for EMTOP and Happyness before 3.14.0).

## An order

Copies down `STORE_JOBS` (`DataDomain`), each record `{code, value, revision}` (`StoreSettingDTO`), the revision the time of the order in
milliseconds, always growing. `core.storejob.StoreJobOrder` reads it for both sides:

| Code | Value |
|---|---|
| `EXPORT_TICKETS.enabled` (any `ErpSyncJobType`) | `true` / `false` |
| `EXPORT_TICKETS.schedule` | a cron of 6 fields that comes one day, 64 characters at most |

In a page the schedules are applied before the on / off: a job turned on never runs with its old schedule.

Refused, nothing written, told with its reason and not tried again until a new order (`StoreJobRefusal`, params `{job, value}`):

| Reason | When |
|---|---|
| `UNKNOWN_JOB` | not a job of the store's version |
| `JOB_ABSENT` | a job of this version, without a row in this store |
| `NO_ERP` | a store without an ERP |
| `WRONG_VALUE`, `WRONG_SCHEDULE` | as above |
| `NEW_DATABASE` | rule 7 |
| `TECHNICAL_ERROR` | the database refused: tried again at each heartbeat |

## The heartbeat

Every 3 minutes. The answer's `storeJobs` `{version, mark}` (the last change of the domain, the mark of what the headoffice knows of this
store) says that the headoffice wants the jobs. Absent (an older headoffice, its switch off): nothing told, counted or pulled, and the
jobs stay as they are.

The store's `storeJobs`:

| Field | When |
|---|---|
| `mark`, `values` (the codes above), `runs` (`{job: {at, status}}`, the store's clock), `erp`, `schedulerOn` (`erp.sync.enabled`), `received`, `refused` | only when the mark differs from the headoffice's: a change, an order handled, a run. About 1 KB |
| `waiting` `{EXPORT_TICKETS: 5, ...}` | each time; without `mark`, the headoffice keeps the jobs it has |

After an order the store sends another heartbeat at once; after a run or a change of its own page, with the next one.

**Documents waiting**: one count per export (`ErpExportJob.waiting`), the condition of the export's own search. Native, `NOLOCK` (a run keeps
its rows locked to its end), 5 seconds at most, left out when it fails. The tickets have a filtered index (`ix_sales_header_erp_waiting`,
`db/3.14.0/update.sql`, section `erp-waiting`); measured on 982 tickets without it: 1 to 2 ms.

**Memory**: `memory` `{usedMb, maxMb}` in every heartbeat, asked for or not: the Java heap of the store's Tomcat, what `-Xmx` limits (not
the whole process). For the Stores page (step 5).

## The code

`StoreJobsDownHandler` on `SentValuesDownHandler` (shared with the settings and the company information), on every linked store.
Tests: `StoreJobsRoundTripTest` (network-tests), `JobScheduleTest`, `ZZDataInitializerErpJobsTest`.
