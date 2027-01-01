# ERP jobs of the stores, from the headoffice (3.14.0, in progress)

A headoffice sees the ERP jobs of its stores (on or off, schedule, last run and its result, documents waiting) and changes them. The
store may still change them on its own page: **the last change wins**, nothing is locked. Hidden without `storejobs.enabled=true` at
the headoffice (absent: false): no address, no right, and the stores are not asked for their jobs. A store has no line to write.

Built: step 1 (the store's own jobs, `erp-sync.md`, "A job changed while jobs run"), step 2 (the store tells its jobs and applies the
orders), step 3 (the headoffice: its tables, API, rights and switch), step 4 (its page, "The page" below) and step 6 (one run now of one job
of one store, "Run now" below). **Not built yet**: the Stores page (5).

## The rules

1. Nothing is sent by itself to a store, a new one neither.
2. An order is for one value of one job: on or off, or its schedule (one run now is not a value: "Run now"). It is applied with the locked change of the store's own page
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
   (`ZZDataInitializer`; the exports of returns and sessions were on for EMTOP and Happyness before 3.14.0), the three exports planned
   every hour. **A database made before 3.14.0 keeps its tickets planned once a year** (`0 0 0 1 1 *`), on or off.

## An order

Copies down `STORE_JOBS` (`DataDomain`), each record `{code, value, revision}` (`StoreSettingDTO`), the revision the time of the order in
milliseconds, always growing. `core.storejob.StoreJobOrder` reads it for both sides:

| Code | Value |
|---|---|
| `EXPORT_TICKETS.enabled` (any `ErpSyncJobType`) | `true` / `false` |
| `EXPORT_TICKETS.schedule` | a cron of 6 fields that comes one day, 64 characters at most |
| `EXPORT_TICKETS.run` | `now`: one run ("Run now") |

In a page the schedules are applied before the on / off: a job turned on never runs with its old schedule; the runs last.

Refused, nothing written, told with its reason and not tried again until a new order (`StoreJobRefusal`, params `{job, value}`):

| Reason | When |
|---|---|
| `UNKNOWN_JOB` | not a job of the store's version |
| `JOB_ABSENT` | a job of this version, without a row in this store |
| `NO_ERP` | a store without an ERP |
| `WRONG_VALUE`, `WRONG_SCHEDULE` | as above |
| `NEW_DATABASE` | rule 7 (not for a run) |
| `JOB_OFF` | a run: the job is off in the store when the order arrives |
| `ALREADY_RUNNING` | a run: the job is running (its schedule, the store's button) |
| `TECHNICAL_ERROR` | the database refused: tried again at each heartbeat |

## Run now (step 6)

One run of one job in one store, only when the job is on. Never of every store.

- **The store runs it as its own button does**, and never twice at the same time: `core.erp.service.ErpJobRuns`, one turn per job for the schedule, the
  button and the headoffice (`erp-sync.md`, "One run at a time"). The schedule stays; the next run counts from the end of this one, as after the button.
- **Never in the thread of the link**: each ordered run has its own (`erp-ordered-run`). The heartbeat and the copies go on during a long run.
- **Once.** `RUNNING` is written in `hol_down_record` before the run starts. The same order again: nothing. The store stopped during the run:
  `INTERRUPTED`, what was done is not known, and this order never runs it again.
- **Told at once**: "running" with the heartbeat that follows the order; the result by a heartbeat asked for at the end (`LinkJobScheduler.runSoon`, at most
  one a minute for each job of the link: a second result in the same minute comes within the next one).
- **It expires 15 minutes after it was sent**, by the headoffice's clock alone (`HoStoreJobs.RUN_LASTS`): the store is not given it any more, whatever its own
  clock says. An order the store took just before is corrected on the page as soon as the store tells it.
- **An export**: confirmed first, with the number of documents waiting. They are counted again after the run and sent with its result. Some still wait: the
  page says to open "Communications ERP" in the store, where each document the ERP refused has its line and its message. A failure before the call to the
  ERP (the document could not be built) is in the store's log only.

## The heartbeat

Every 3 minutes. The answer's `storeJobs` `{version, mark}` (the last change of the domain, the mark of what the headoffice knows of this
store) says that the headoffice wants the jobs. Absent (an older headoffice, its switch off): nothing told, counted or pulled, and the
jobs stay as they are.

The store's `storeJobs`:

| Field | When |
|---|---|
| `mark`, `values` (on or off and the schedule of each job), `runs` (`{job: {at, status}}`, the store's clock), `erp`, `schedulerOn` (`erp.sync.enabled`), `received`, `refused`, `ordered` (`{job: {revision, state, at, status, waiting}}`, the last run asked for by the headoffice: `RUNNING`, `DONE`, `INTERRUPTED`) | only when the mark differs from the headoffice's: a change, an order handled, a run. About 1 KB |
| `waiting` `{EXPORT_TICKETS: 5, ...}` | each time; without `mark`, the headoffice keeps the jobs it has |

After an order, and at the end of a run the headoffice asked for, the store sends another heartbeat at once; after any other run or a change of its own
page, with the next one.

**Documents waiting**: one count per export (`ErpExportJob.waiting`), the condition of the export's own search. Native, `NOLOCK` (a run keeps
its rows locked to its end), 5 seconds at most, left out when it fails. The tickets have a filtered index (`ix_sales_header_erp_waiting`,
`db/3.14.0/update.sql`, section `erp-waiting`); measured on 982 tickets without it: 1 to 2 ms.

**Memory**: `memory` `{usedMb, maxMb}` in every heartbeat, asked for or not: the Java heap of the store's Tomcat, what `-Xmx` limits (not
the whole process). For the Stores page (step 5).

## The headoffice

### The tables (`db/3.14.0/update.sql`, section `ho-store-jobs`; a headoffice only)

| Table | One row per | Holds |
|---|---|---|
| `ho_store_job_order` | store and code (`EXPORT_TICKETS.enabled`) | the last value sent, its revision, when, by whom. Empty at the beginning |
| `ho_store_job_report` | store | what it told: its jobs and runs (JSON, with its mark), the documents waiting, the memory, each with its hour |
| `ho_store_job_change` | action | who, when, the action, the job, the schedule asked for, the gap, the store copied, and the stores (JSON: each with the values it was sent; an export turned on: the documents it had waiting) |

A heartbeat without `mark` keeps the jobs known and writes the documents waiting and the memory only. The memory is kept only where the
switch is on.

### The API `/admin/headoffice/store-jobs`

Rights, given to ADMIN with the switch only: `read:admin-headoffice-store-jobs`, `write:admin-headoffice-store-jobs` (it reads too).
`GET /config`: `storeJobsEnabled`. A target is `storeId`, or `allStores: true`: every active store that has the job.

| Address | Body | What |
|---|---|---|
| `GET` | | every store: its state, its jobs, the last run and its result, the documents waiting, the memory |
| `GET /history` | `page, size, from, to, action, by, job, store` | the actions, the last one first |
| `PUT /{job}/enabled` | target, `enabled`, `confirmed` | on or off; the schedule stays |
| `PUT /{job}/schedule` | target, `schedule`, `gapMinutes` | the schedule; on or off stays |
| `POST /{job}/enabled/send-again`, `POST /{job}/schedule/send-again` | target, `confirmed` | the last value sent to each store, once more |
| `POST /{job}/run` | `storeId`, `confirmed` | one run now ("Run now"); `allStores`: refused |
| `POST /copy` | `fromStoreId`, `storeId` | on or off and the schedule of each job both stores have, as the first one last told them. **Never an export**; the hours are copied as they are |

**Seen before it is sent.** Every write takes `preview: true`: the same answer (`sent`, with the hour of each store and the documents waiting, and
`skipped`), nothing sent nor written, no confirmation asked. The write that follows gives the stores shown, `shownStoreIds`: when the stores
are others by then (one more, one less), 409 `STORES_CHANGED` and nothing is sent.

A write answers `{sent, skipped, stores}`: each store with its values, the active stores left out and why, and the new list. One write
at a time; refused, nothing is sent nor written in the history. A value the store already has is sent too: what it told may be 3 minutes
old, and it changes nothing there.

**An export is turned on only once confirmed** (`EXPORT_TICKETS`, `EXPORT_RETURNS`, `EXPORT_SESSIONS`, `POST_STORE_ORDERS`), for one store,
for all, and when "on" is sent again; and before it is run now. Without `confirmed: true`: 409 `CONFIRM_EXPORT` `{job, documents, stores: [{storeId, code, name,
enabled, schedule, notBefore, waiting, waitingAt}]}`. `documents` is the sum of what the stores last counted; `waiting` null: not counted (always so
for `POST_STORE_ORDERS`), so the sum may be too small. Turning one off, or changing its schedule, asks nothing.

**`notBefore`**, there and on each store of the preview's `sent`: the next run of an export turned on, when its schedule does not come in the next
24 hours (the one on its way, else the one the store told): nothing leaves before it. Absent otherwise. Not kept in the history.

**One schedule for every store** (`ScheduleSpread`, the stores by code):

| Schedule asked for | What each store gets |
|---|---|
| an hour of the day (`0 20 2 * * *`) | the gap after the store before it: 02:20, 02:30, 02:40... 10 minutes without `gapMinutes`, 0 to 720 |
| the same, on some days only (`0 0 23 * * 0`) | the same, but never after midnight, which would be another day: `GAP_TOO_LARGE` with the largest gap that fits |
| every hour, or some hours, at one minute (`0 0 * * * *`) | evenly over the 60 minutes, from the minute asked for: 3 stores, :00, :20, :40. The gap is not used |
| a step or several minutes (`0 */15 * * * *`) | the same for all |

The history keeps the schedule asked for and the hour of each store.

Refusals `{error, code, params}`, 403 `FORBIDDEN` `{right}`:

| Code | When |
|---|---|
| `TARGET_REQUIRED`, `WRONG_VALUE`, `WRONG_SCHEDULE`, `WRONG_GAP`, `GAP_TOO_LARGE`, `SAME_STORE` (400) | the request |
| `UNKNOWN_STORE`, `UNKNOWN_JOB` (404) | |
| `STORE_INACTIVE`, `NOT_CONNECTED`, `TOO_OLD`, `NOT_TOLD`, `NO_ERP`, `JOB_ABSENT`, `NEVER_SENT` (409) | one store: it cannot be sent this. Every store: it is in `skipped` with this reason (an inactive one is not named) |
| `OFFLINE`, `JOB_OFF`, `RUN_ASKED`, `STORE_INACTIVE` (409) | a run: the job's `cannotRun` |
| `NO_STORE` `{job, skipped}`, `NOTHING_TO_COPY`, `CONFIRM_EXPORT`, `STORES_CHANGED` (409) | |

### The state of a store

`NOT_CONNECTED` (never called), `TOO_OLD` (before 3.14.0), `NOT_TOLD` (at its next heartbeats), `NO_ERP`; then, of its orders:
`REFUSED`, `DIFFERENT` (the store changed one since), `WAITING` (not received yet), `UP_TO_DATE` (all applied, or none ever sent), the
first one that is true. Each job has its two orders (`enabledOrder`, `scheduleOrder`: value, when, by whom, `APPLIED` / `WAITING` /
`REFUSED` with its reason / `DIFFERENT`), null when none was sent. `schedulerOn` false: `erp.sync.enabled` is not true in the store's
file, no job runs by itself there. `online`: as on the Stores page (`headoffice.offline-after-seconds`).

A run says nothing of the state of the store. Each job has the last one asked for, `run` (when, by whom, null when none was):

| `run.state` | |
|---|---|
| `WAITING` | not received yet, for 15 minutes |
| `RUNNING` | |
| `DONE` | `at` (the store's clock), `status` (`SUCCESS`, `WARNING: ...`, `ERROR: ...`), `waiting` (an export: what still waits; null: not counted) |
| `REFUSED` | `reason` |
| `EXPIRED` | not received in time |
| `INTERRUPTED` | the store stopped before the end |

and `cannotRun`, why it cannot be run now from here (null: it can): `STORE_INACTIVE`, `JOB_ABSENT`, `OFFLINE`, `JOB_OFF` (off in the store as it last told, or an
order to turn it off on its way), `RUN_ASKED` (one is waiting or running). An older store tells no job: its state says why.

## The page (ZSRetail-Front, `views/admin/store-jobs/`)

"Tâches ERP des magasins", menu ERP, with the switch and the read right; also on a headoffice without an ERP of its own.

- **The table**: a row per store, a column per job that one store at least has. A cell: on or off, the schedule, the last run and its result in
  colour (the whole message in its tooltip), for an export the documents waiting or "non compté", and where its last orders are.
  The header and the stores stay while it scrolls. Read again every 30 seconds.
- **A job the store's ERP connector does nothing for is not shown**: the store does not tell it, so it has no column, no copy and no order (an order
  for it is refused, `JOB_ABSENT`). Today `IMPORT_SALES_PRICES_AND_DISCOUNTS` and `SYNC_ERP_DELETIONS` everywhere but at EMTOP. The rule is the store's own
  (`ApplicationModeService.ignoresErpJob`, `erp-sync.md`, "The jobs a connector does nothing for"); no list of hidden jobs in the headoffice nor in the page.
- **A cell opens the window** of this store and this job: "Ce magasin" or "Tous les magasins", what the store told, its two orders ("Renvoyer" on a
  refused one and on one changed in the store since), then on / off and the schedule, each with its button. Without the write right: read only.
- **Every store**: always a preview first, the hour of each store and the stores left out with the reason. **An export turned on**, for one or for
  all: a red confirmation, the stores and the documents, repeated by its button. A store whose export does not run in the next 24 hours
  (`notBefore`): said above the button and on its line, with the date, "changez d'abord la planification"; its documents are not in the button.
- **"Exécuter maintenant"**, for "Ce magasin" only, with the write right: the button, or why there is none (`cannotRun`). An import is sent at once; an export after a
  red confirmation with its documents. Beside it the last run asked for: en attente, en cours, exécuté with its result and the documents still waiting,
  refusé with its reason, expiré, interrompu. In the table: a badge while it is not over, and for a day when it did not run. One line in the history, "Exécution demandée".
- "Copier les tâches d'un autre magasin" shows what changes before it is sent. The tab "Historique" is filtered by the server.
- The filter "À vérifier" looks at the jobs shown: the last run failed (a job that is off counts), an order refused, documents waiting.

The schedule editor (`CronBuilder.vue`, `utils/cronParser.js`) is the one of the store's own page. An expression none of its kinds says exactly
stays as it is, "Planification personnalisée", until another kind is chosen. "Every hour" is written `0 20 * * * *`; "every N hours" (N from 2)
has no minute: it counts from the last run (`JobSchedule.next`).

## The code

The store: `StoreJobsDownHandler` on `SentValuesDownHandler` (shared with the settings and the company information), on every linked store.
The headoffice, package `headoffice.storejob`: `HoStoreJobs` (the link: what is told, the orders), `HoStoreJobActions` (what may be done),
`HoStoreJobHistory`, `StoreJobsState`, `HoStoreJobAPI`.
Tests: `StoreJobsRoundTripTest` (network-tests, both sides real), `HoStoreJobAPITest`, `ScheduleSpreadTest`, `HoStoreJobTablesTest`
(headoffice), `JobScheduleTest`, `ErpJobChangedDuringRunTest` (the turns), `ZZDataInitializerErpJobsTest`.
