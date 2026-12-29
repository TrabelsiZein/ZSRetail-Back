# RFID

**Status**: release 3.1.0. A store reads the RFID tags of its pieces with Hopeland readers (HZ100, TCP/IP) on its
network, through the vendor's Java SDK. First customer: ZEN (franchise stores, clothes).

**Store application only**: the head office never has RFID. No tag information goes to an ERP: everything is in the
store's database.

| Part | State |
|---|---|
| Back end: the switch, the readers and POS machines, the Hopeland reader, the reads, the endpoints | done (RFID steps 1 to 9) |
| Front: the RFID menu, the Readers page, the POS machines page with "Add this machine" | done (below, "The front pages") |
| Tags: the table (one tag = one piece, in stock / sold, linked to an item), the Tags page, the Tag assignment page and its button on the reception lines | done ("Tags", "Tag assignment") |
| The RFID button of the POS and its cart lines (`ItemSelection.vue`, front 10d3961, c9488f1, aa8b512, 2bfbe49) | done ("The front pages", "POS: the RFID button") |
| Payment and pending tickets: the cart's tags sent with the ticket, a recalled pending ticket's tags (front 9656b58); a pending ticket paid with its tags (back 59aff36) | done ("POS: payment and pending tickets", "At the POS") |
| The Read button of the return screen (`ReturnProducts.vue`, front 3a68335); the RFID texts checked in five languages and right to left (front 2e5395c) | done ("POS: the Read button of the return screen") |

**Package map** (store project, `com.digithink.zsretail.store.rfid`): `model` (`RfidReader`), `repository`,
`service` (`RfidReaderService`, `RfidReadService`, `RfidAddresses`), `reader` (`RfidReaderDevice`,
`HopelandRfidReader`, `RfidTag`, `RfidTagCollector`), `controller` (`RfidReaderAPI`, `RfidAPI`,
`RfidErrors`), `dto`, `RfidException`. In core: the key and the question (`NodeOwnership`, `Installation.RFID`),
`GET /config` `rfidEnabled`, the summary word.

**3.2.0: the POS machines left RFID** (`pos-machines.md`). `PosMachine`, its repository, service and API moved to
`com.digithink.zsretail.store.posmachine` and exist on every store, RFID on or off; the page moved to the Caisse menu.
What stays RFID's: the machine's reader (set only with RFID on), `GET /rfid/my-machine`, the reads. Every RFID behaviour
is unchanged: the same endpoints, answers and messages (the "add this machine on the RFID POS machines page" of a read
included). Below, "the POS machines page" is that page.

## Turning RFID on in a store

1. The store runs 3.1.0 (`db/3.1.0/update.sql` run: the two tables).
2. Give every POS machine that will read a **fixed address** (a DHCP reservation on the store's router, or a static
   address), and the reader too. The back end (its Tomcat) must reach the reader's ip:port on the store's network.
3. In the store's outside file: `rfid.enabled=true`; restart. The startup summary says `RFID on`.
4. On the RFID readers page: add the reader (name, address, port 9090 on the HZ100, power, reading time), Test
   connection, Test read with tags in front of it. Close the vendor's tool first: the reader takes one connection.
5. On each POS machine, open the POS by the server's IPv4 address, then the POS machines page: "Add this machine"
   (`GET /rfid/my-machine` gives the address the back end sees), choose its reader.

## The switch: `rfid.enabled`

| Key | Values | When absent |
|---|---|---|
| `rfid.enabled` | `true` \| `false`, trimmed, any case; blank (3.5.0) = `false` | `false` |

- The store type file states `rfid.enabled=false`; an installation turns it on in its outside file
  (`docs/config/reference-store.properties` shows the line, commented).
- Blank (the line with nothing after the `=`, 3.5.0) is `false`, as a missing line (`NodeOwnership.moduleSwitch`,
  the rule of the three store module switches: `rfid.enabled`, `warranty.enabled`, `eventlog.enabled`).
- Any other value stops the startup: `Invalid value '<v>' for property rfid.enabled: true (this store
  reads RFID tags) or false (no RFID)`. `true` on a head office stops it too: `... a head office reads no RFID tags (the
  readers belong to a store). Remove the line.` `false` on a head office is accepted.
- Read by `NodeOwnership.isRfidSet` (core), checked in `NodeOwnership.resolve` like the other keys.
- `true` gives the installation question `Installation.RFID`. Every RFID bean (the services, the Hopeland reader, the
  controllers, the repositories) carries `@ConditionalOnInstallation(Installation.RFID)`: with `false`, none
  of them exists (the endpoints answer 404; since 3.2.0 the POS machines are not RFID beans: `pos-machines.md`), and
  `InstallationBeansProofTest` shows it in every file of `configs/` (its shape `store, RFID on` lists them).
- `GET /config` field `rfidEnabled` (last); the frontend shows the RFID pages and buttons only when it is `true`.
- Startup summary: `RFID on` (after the supply words, before the ERP connector) only when on; nothing when off, so an
  EMTOP or Happyness store logs the same line as before.
- What exists whatever the switch: the two tables (below; `ddl-auto=update` creates a table for every entity of the
  WAR, like the `hol_*` tables) stay empty, and the SDK jar is in the store WAR (no class of it is loaded while off).

Tests: `RfidKeyTest` (network-tests), `AppConfigAPITest` (the field), the two proofs.

## Readers and POS machines (RFID step 3)

Package `com.digithink.zsretail.store.rfid` (store project): `model`, `repository`, `service` (the POS machine in
`store.posmachine` since 3.2.0). Both entities extend
`_BaseEntity` (`id`, `active`, `created_*`, `updated_*`). Created by `db/3.1.0/update.sql` on a store database only (a
database with `ho_store` is a head office; but a store database of the single WAR era has an empty `ho_store` too:
`db/3.2.0/update.sql` creates them there, `pos-machines.md`), and by `ddl-auto` with the same names and types.

`rfid_reader` (`RfidReader`):

| Column | Type | Rule (`RfidReaderService`) |
|---|---|---|
| `name` | varchar(100) NOT NULL | required, trimmed, at most 100 characters, unique in any case (`uk_rfid_reader_name`) |
| `ip_address` | varchar(45) NOT NULL | an IPv4 address, four numbers 0 to 255 without leading zeros; never a name |
| `port` | int NOT NULL | 1 to 65535; the address and port pair unique (`uk_rfid_reader_address`) |
| `power` | int NOT NULL | 0 to 30 (the vendor's limit for the HZ100 is not known yet), default 30 |
| `read_time_ms` | int NOT NULL | 100 to 10000, default 1500 |
| `min_signal` | int NOT NULL, default -50 (`df_rfid_reader_min_signal`) | -90 to 0 dB: a tag whose best signal is below it is **weak** ("A tag below this signal is marked weak") |
| `active` | bit | an inactive reader is never read; default true |

A reader still linked to a POS machine is not deleted: `This reader is used by the POS machines A, B: give them another
reader, or none, first.` Antenna 1 is a constant of the reading, not a column.

`pos_machine` (`PosMachine`; every store since 3.2.0, `pos-machines.md`):

| Column | Type | Rule (`PosMachineService`) |
|---|---|---|
| `name` | varchar(100) NOT NULL | required, trimmed, at most 100 characters, unique in any case (`uk_pos_machine_name`) |
| `ip_address` | varchar(45) NOT NULL | the address of the machine's requests, normalised; unique (`uk_pos_machine_ip`) |
| `reader_id` | bigint NULL, `fk_pos_machine_reader` | its reader, which must exist; none: the machine cannot read yet |
| `active` | bit | an inactive machine cannot read; default true |

**The address of a POS machine** (`RfidAddresses.normalise`): the back end recognises a POS machine by the address of
its request (`request.getRemoteAddr()`: the frontend calls `/zsretailws/` on the same Tomcat, nothing in between), kept
in one form so that a machine always gives the same text: every loopback (`127.x.x.x`, `::1`, Tomcat's
`0:0:0:0:0:0:0:1`) is `127.0.0.1` (the browser on the PC of the back end); `::ffff:192.168.1.5` is `192.168.1.5`; an
IPv6 address loses its zone (`fe80::1%12`) and is written in Java's full form (`fe80:0:0:0:0:0:0:1`). A name is refused,
never looked up.

**Fixed addresses (installation rule)**: every POS machine that reads RFID needs a fixed address, a DHCP reservation on
the store's router or a static address. If two machines swap addresses, each one reads the other's reader without any
error. Open the POS by the server's IPv4 address (`http://192.168.x.y:...`), not by its name: by name, Windows may use
an IPv6 address that changes. Every read result names the POS machine and the reader, so a cashier sees a wrong link.
A reverse proxy in front of Tomcat would give every machine the proxy's address: not supported.

Every refusal is a `RfidException` with a reason (`INVALID`, `NOT_FOUND`, `NOT_READY`, `BUSY`, `UNREACHABLE`,
`READER_ERROR`) and its message; the endpoints (step 7) turn the reason into the HTTP status.

Tests: `RfidAddressesTest`, `RfidReaderServiceTest`, `PosMachineServiceTest` (over `store.support.InMemoryRfid`),
`RfidBeansTest` (no service and no repository without `rfid.enabled=true`: Spring Data's repository scan evaluates the
condition too).

## Reading (RFID step 4)

`store.rfid.reader.RfidReaderDevice`, what the back end asks of a reader, antenna 1 always:
- `testConnection(reader)`: connect, ask the reader's information, disconnect;
- `read(reader, millis)`: connect, set the power when it differs, read for the time, stop, disconnect: every tag once
  (`RfidTag`: EPC, best signal in dB, times seen; `RfidTagCollector` merges the many reports of a tag, from any thread).

Failures are `RfidException` `UNREACHABLE` or `READER_ERROR`. Two implementations: the Hopeland one (step 5, the only
class that uses the SDK) and `store.support.FakeRfidReader` in the store's test sources (tag reports per address, an
unreachable or failing address, a read held open). No key chooses between them: production has only the Hopeland one.

`RfidReadService` (conditional, like every RFID bean):

| Call | What | Refusals |
|---|---|---|
| `testConnection(readerId)` | the reader answers: `RfidConnectionResult` (reader, ip:port, its information, duration); allowed on an inactive reader | `NOT_FOUND` |
| `testRead(readerId)` | a read for the reader's reading time: `RfidReadResult` without a POS machine | `NOT_FOUND`; `NOT_READY` inactive reader |
| `readForRequest(remoteAddress)` | a read with the reader of the POS machine whose address the request comes from | below |

`RfidReadResult`: `posMachineName` (null for a test read), `readerName`, `readTimeMs`, `durationMs`, `tags` (each with
`weak`), `minSignal`, `lowestRssi`, `highestRssi` (the lowest and highest best signal of the read, null without a tag:
to tune the reader's minimum signal). Every read names the reader, and the POS machine when there is one.

**Weak tags** (decision of 2026-10-11, replacing "10 dB below the best tag of the read", which marked 2 of 5 tags lying
on the reader, -23 -25 -25 -37 -44, as weak): a tag is weak when its best signal is below the reader's `min_signal`
(default -50; equal is not weak). One rule, `RfidReadService.isWeak`, applied to every read: the Test read shows it, the
assignment takes it. The 3.1.0 script adds the column to a `rfid_reader` made before it, -50 for the readers there.

Refusals of `readForRequest`, the reader never called:
- `NOT_FOUND`: `No POS machine has the address 192.168.1.99: add this machine on the RFID POS machines page (it needs a
  fixed address).` (the address as normalised: `127.0.0.1` for the PC of the back end);
- `NOT_READY`: `The POS machine 'X' is inactive.`, `The POS machine 'X' has no RFID reader.`, `The RFID reader 'R' of the
  POS machine 'X' is inactive.`

**One request at a time per reader**: a lock per reader id, taken without waiting; a second request for a busy reader
answers at once `BUSY` (`The RFID reader 'R' is busy with another read: try again in a moment.`), never queues. Two
readers read at the same time. The lock is freed whatever happens (a failure included). Every read goes through it:
the POS cart's `POST /rfid/pos-read` and the return screen's `POST /rfid/read` (the reader of the request's machine),
the tag assignment read and the Test read (the reader by id), Test connection; so a second click on the same machine,
and a read from another machine linked to the same reader, are refused (409) while a read runs. The POS machines page
accepts the same reader on several machines (no unique key on `pos_machine.reader_id`): their reads take turns.
The lock is held until the reader call returns; there is no time limit of its own: a read lasts the TCP check (at
most 2 s), the SDK's connection (its own 5 s limit), the reading time and 300 ms. The browser's 30 s timeout does not
free it: the read ends on the server as it would have.

Tests: `RfidTagCollectorTest`, `RfidReadServiceTest` (with `FakeRfidReader`), `RfidReaderBusyTest` (a POS read held
open: the same machine again, another machine on the reader, the return read, the assignment, the Test read all BUSY at
once, another reader reads meanwhile, all free after), `RfidBeansTest`.

## The Hopeland reader (RFID step 5)

`store.rfid.reader.HopelandRfidReader`, the `RfidReaderDevice` of the WAR (conditional), the only class that uses the
SDK (`com.rfidread`):
- **TCP check first**: a plain TCP connection to ip:port, 2000 ms at most, closed at once. No answer: `UNREACHABLE`
  (`The RFID reader 'R' does not answer at ip:port (no connection within 2 s): is it on, and on this network?`) without
  calling the SDK, so no 5 s wait and no SDK stack trace in the log. The reader accepts the SDK's connection right after.
- **A connection for each request**, closed in a `finally`. The SDK keeps its connections in one static map that is not
  thread-safe: every connect and close holds one lock for the whole SDK; the reads themselves run in parallel, one per
  reader (`RfidReadService`). The SDK refusing the connection (another program connected to the reader, such as the
  vendor's tool): `UNREACHABLE` `... answers at ip:port but refuses the connection ...`.
- **A read**: stop, set the power of antenna 1 only when it differs from the reader's (`GetANTPowerParam`, then
  `SetANTPowerParam`: a change may be written to the reader's memory), `GetEPC` on antenna 1 (`Inventory`), wait the
  reading time, stop, wait 300 ms for the last reports, close. One INFO line per read (reader, tags, time).
- **Shutdown**: every connection still open is closed (`@PreDestroy`).

Tests: `HopelandRfidReaderTest` (no reader: a closed port is `UNREACHABLE` at once and the SDK is never called; an
address that never answers is `UNREACHABLE` within the TCP check). **Manual test, out of the normal suite**,
`HopelandRfidReaderManualTest`, runs only with the reader's address:

```
mvn test -pl store -am -Dtest=HopelandRfidReaderManualTest -Dsurefire.failIfNoSpecifiedTests=false \
    -Drfid.reader=192.168.100.200:9090 [-Drfid.reader.power=30] [-Drfid.reader.absent=192.168.100.201:9090]
```

(with the JDK and settings of the root `CLAUDE.md`). Result on the dev desk reader, 2026-10-11, 15 tags in front of
it: test connection 83 ms (`V5.4.0.1|Ex10APN32G4FR build: 23110711`); two reads of 1500 ms, 15 tags each, 1853 ms
each; the absent address `UNREACHABLE` after 2016 ms.

## The address I see for you (RFID step 6)

`GET /rfid/my-machine` (`RfidAPI`, logged users): `RfidMachineStatus` = `address` (the request's address, normalised:
`127.0.0.1` for the browser on the PC of the back end), `posMachineId` and `posMachineName` (the machine recorded at that
address, null when none), `readerName` (its reader, null when none), `canRead`, and `message` (why it cannot read: the
refusal a read would give, null when it can), and since 3.13.0 `code` and `params` (that refusal's code and values, below;
null when it can). The reader is never called. Used by the "Add this machine" button (the
address to record) and the POS (show the RFID button only when `canRead`).

`RfidReadService.machineStatus` and `readForRequest` share one check (`readyMachine`): the same address, the same
messages.

**Refusals of every RFID endpoint** (`RfidErrors`): `{"error": "<message>", "reason": "<reason>"}`, status by reason:
`INVALID` 400, `NOT_FOUND` 404, `NOT_READY` 409, `BUSY` 409, `READER_ERROR` 502, `UNREACHABLE` 503. The project's other
endpoints answer `{"error"}` too; `reason` is added so the frontend can tell a busy reader from a wrong link.

**Refusals with a code (3.13.0)**: a refusal about the POS machine of a request also has `"code"` and `"params"`
(`RfidException`), and the front shows its own text in French, English and Arabic (`serverErrors.<code>`, by the
interceptor of every answer: `libs/server-messages.js`); the English `error` stays, for a front that does not know the
code. The other RFID refusals have no code and keep their English message.

| Code | Values | When |
|---|---|---|
| `RFID_MACHINE_UNKNOWN` | `address` | no POS machine has the request's address (404) |
| `RFID_MACHINE_INACTIVE` | `machine` | the POS machine is inactive (409) |
| `RFID_MACHINE_NO_READER` | `machine` | the POS machine has no reader (409) |
| `RFID_MACHINE_READER_INACTIVE` | `reader`, `machine` | the reader of the POS machine is inactive (409) |
| `RFID_READER_INACTIVE` | `reader` | a test read of an inactive reader (409) |
| `RFID_NO_READER_HERE` | `address` | `POST /rfid/pos-read` from a PC that is no POS machine, or one without a reader (409) |

A POS machine without a reader is normal (a machine that reads no tag): the POS machines page says "sans lecteur" and
shows no warning for `RFID_MACHINE_NO_READER` (`rfidStatusRefusal`, `rfid-api.js`); for the three other refusals of
`GET /rfid/my-machine` it shows the text of the code. Front check: `tools/rfid-refusal-check.mjs`.

The endpoints answer JSON to a request that asks for it (`Accept: application/json`, as axios sends); `jackson-dataformat-xml`
is in the WAR, so a request with no `Accept` header may get XML, as for the other endpoints.

Tests: `RfidAPITest` (Spring MVC over the controller, standalone `MockMvc`, the remote address set as Tomcat gives it).

## The endpoints (RFID step 7)

All exist only with `rfid.enabled=true` (otherwise 404), except `/pos-machine` (every store since 3.2.0, with
`GET /pos-machine/my-machine`; with RFID off a reader sent is ignored: `pos-machines.md`), for logged users (none is in
`SecurityConfig`'s `permitAll`).
Under the context path: `/zsretailws/...` in Tomcat, `/zsretail/api/...` from the IDE. Refusals: `{"error", "reason"}`
(above).

| Method and path | Answer |
|---|---|
| `GET /rfid-reader` | every reader (`id`, `name`, `ipAddress`, `port`, `power`, `readTimeMs`, `active`, `created*`, `updated*`), last changed first |
| `GET /rfid-reader/{id}` | one reader; 404 when none |
| `POST /rfid-reader` | 201 and the reader saved, defaults filled in; 400 a broken rule |
| `PUT /rfid-reader/{id}` | 200 and the reader saved; 400 a broken rule; 404 when none |
| `DELETE /rfid-reader/{id}` | 204; 400 while POS machines read with it (named); 404 when none |
| `POST /rfid-reader/{id}/test-connection` | `RfidConnectionResult`: `readerName`, `address` (ip:port), `information`, `durationMs`; 404, 409 busy, 503, 502 |
| `POST /rfid-reader/{id}/test-read` | `RfidReadResult` with `posMachineName` null; 404, 409 inactive or busy, 503, 502 |
| `GET /pos-machine` | every POS machine (`id`, `name`, `ipAddress`, `reader` (the whole reader or null), `active`, ...) |
| `GET /pos-machine/{id}` | one machine; 404 when none |
| `POST /pos-machine` | 201 and the machine saved (address normalised; the reader sent as `{"reader": {"id": n}}` or null); 400 |
| `PUT /pos-machine/{id}` | 200 and the machine saved; 400; 404 |
| `DELETE /pos-machine/{id}` | 204; 404 when none |
| `GET /rfid/my-machine` | `RfidMachineStatus` (step 6): the address seen, the machine there, its reader, `canRead`, `message` |
| `POST /rfid/read` | `RfidReadResult` with the reader of my machine: `posMachineName`, `readerName`, `readTimeMs`, `durationMs`, `tags` [`epc`, `bestRssi`, `seen`]; 404 no machine at my address (named), 409 not ready or busy, 503, 502 |

Create, update and delete are the controllers' own (a broken rule answers 400 or 404 with its message, not the generic
500).

**Guard**: `RfidSdkConfinementGuardTest` (network-tests): `com.rfidread` is named by `HopelandRfidReader` only, in the
main code of every project, and only the store's pom takes `rfid-reader-api`.

Tests: `RfidReaderAPITest`, `PosMachineAPITest`, `RfidAPITest` (standalone `MockMvc`, `RfidMvc`).

## Tags (RFID tags step)

`rfid_tag` (`RfidTag`), one row per tag, one piece of an item of the store; created by `db/3.1.0/update.sql` on a store
database only, like the other two tables:

| Column | Type | Rule |
|---|---|---|
| `epc` | varchar(128) NOT NULL, `uk_rfid_tag_epc` | unique; kept trimmed, upper case, hexadecimal digits only, at most 128 (`RfidTagService.normaliseEpc`) |
| `item_id` | bigint NOT NULL, `fk_rfid_tag_item` → `item`, `ix_rfid_tag_item` | the item of the piece |
| `status` | varchar(10) NOT NULL, `ix_rfid_tag_status` | `IN_STOCK` (at its assignment, and back by a return) or `SOLD` (set when its ticket is paid, "At the POS") |
| `source_type` | varchar(10) NOT NULL | `MANUAL` (the Tag assignment page) or `RECEPTION` (a delivery reception line) |
| `source_document`, `source_line` | varchar(30), int NULL | the delivery number and line of a reception |
| `sold_at`, `ticket_number` | datetime2, varchar(100) NULL | filled when its ticket is paid: when, and `sales_header.sales_number`; cleared by a return |

Plus the `_BaseEntity` columns (`created_by` is who assigned the tag).

**The Tags page** (`RfidTagService`, `RfidTagAPI`, `/rfid-tag`): a page of tags newest first with each tag's item, the
filters item, status, a part of the EPC (any case). **Move** a tag to another item: an explicit action, `IN_STOCK` tags
only (`SOLD`: 409 `The tag <epc> is sold: it is not moved.`). **Delete**: `IN_STOCK` tags only (decision of 2026-10-11:
a `SOLD` tag is the record of the piece sold: 409 `... it is kept as the record of the piece sold.`). A tag is never
created by these endpoints: only an assignment creates one.

**An item with tags is not deleted**: `DELETE /item/{id}` asks the core hook `ItemDeletionCheck` (any bean; none by
default); RFID's `RfidItemDeletionCheck` answers 409 `This item has N RFID tags: move them to another item or delete
them first (RFID, Tags page).`, instead of the foreign key error (decision of 2026-10-11). Only a local item can be
deleted on a store: a head office or ERP item is made inactive, never deleted. With RFID turned off after tags were
assigned, the check does not exist and the database's foreign key refuses the deletion (500 with its message, as for an
item used in sales).

Tests: `RfidTagServiceTest`, `RfidItemDeletionTest` (the real `ItemAPI`), `RfidTagAPITest`.

### Tag assignment (`RfidAssignmentService`)

**A pack holds no tag** (decision of 2026-10-11, RFID POS step): the POS sells a pack (`ItemType.PACKAGE`) as its pieces,
so the read, the save and a move to a pack are refused, INVALID `The item <code> is a pack: a pack holds no RFID tag. Link
the tags to the items of its pieces.` (`RfidTagService.notAPack`).

**Read** (`POST /rfid-tag/assignment/read {readerId, itemId, expectedQuantity}`): the item exists and is active; the
expected quantity none or 0 to 100000. The reader is read like a Test read (`RfidReadService.testRead`: the same
refusals, inactive 409, busy 409, unreachable 503, error 502). The tags seen, each with its best signal, times seen and
**weak** (its best signal below the reader's minimum signal: likely a piece further away), in four groups for the item:

| Group | The tag | On save |
|---|---|---|
| `newTags` (NEW) | unknown | linked to the item |
| `sameItem` (SAME_ITEM) | already on this item | left as it is |
| `otherItem` (OTHER_ITEM) | on another item (`otherItemId`, `otherItemCode`, `otherItemName`) | refused, never changed (the Tags page moves a tag) |
| `sold` (SOLD) | sold (with its item) | refused, never changed |

Plus `newCount`, `sameItemCount`, `otherItemCount`, `soldCount`, `expectedQuantity`, `bestRssi`, `minSignal`,
`readerName`, `readTimeMs`, `durationMs`. A read writes nothing.

**Save** (`POST /rfid-tag/assignment/save {itemId, epcs, sourceType, sourceDocument, sourceLine}`): checked again on the
server, whatever the read said: each EPC normalised and taken once; an unknown tag is created `IN_STOCK` on the item
(with the source, the user, the time); a tag already on the item is left as it is (`alreadyOnItem`: saving twice changes
nothing); a tag now on another item or sold, and a value that is not an EPC, are reported in `refused` (`reason`
`OTHER_ITEM`, `SOLD`, `INVALID`, with the item and a message), never changed. `sourceType` `MANUAL` (default: no
document) or `RECEPTION` (the delivery number, at most 30, and the line, both required, else 400). At most 5000 EPCs a
save. One save at a time in the store (a lock around one transaction), the unique EPC as the last guard.

**Reception**: each line of `GET /admin/deliveries/{id}` gives `itemId`, this store's item (null while the item is not
here, with `itemHere` false): the tag button of the line opens the assignment on that item, the source `RECEPTION` with
the delivery number and the line number (`DeliveryReceptionServiceTest`).

Tests: `RfidAssignmentServiceTest` (the groups, weak, the refusals, the save rules, saving twice, a tag linked elsewhere
between the read and the save, the reception source), `RfidTagAPITest`.

## At the POS (RFID POS step)

`rfid_sale_tag` (`RfidSaleTag`), the tags of the tickets' lines; created by `db/3.1.0/update.sql` on a store database
only. `rfid_tag` does not change while a ticket is open: a pending ticket holds its tags here, a completed ticket keeps
them with its paid line.

| Column | Type | Rule |
|---|---|---|
| `sales_header_id` | bigint NOT NULL, `fk_rfid_sale_tag_header` → `sales_header` | the ticket; `uk_rfid_sale_tag_header_epc` (a tag once per ticket) |
| `item_id` | bigint NOT NULL, `fk_rfid_sale_tag_item` → `item` | the item of the piece (the lines of a pending ticket are made again at each save: the row is keyed on the ticket and the item, not the line) |
| `epc` | varchar(128) NOT NULL, `ix_rfid_sale_tag_epc` | as `rfid_tag` keeps it |
| `sales_line_id` | bigint NULL, `fk_rfid_sale_tag_line` → `sales_line` | the paid line, set when the ticket is completed |
| `return_line_id` | bigint NULL, `fk_rfid_sale_tag_return_line` → `return_line` | the return line that put the tag back in stock |

**The hook** (decision of 2026-10-11: the sale code does not depend on RFID). `store.service.SaleTagHooks`, no RFID
import, called by `SalesHeaderService` and `ReturnHeaderService` inside the ticket's transaction when a bean exists
(none with RFID off: nothing is read or written). The POS sends the tags with a line (`SaleLineDTO.epcs`, the paid
pieces; a free line of a promotion holds no tag) and with a return (`ProcessReturnRequestDTO.returnedEpcs`).

| Sale code | Hook | `RfidSaleTags` |
|---|---|---|
| `savePendingSale`, `updatePendingSale` | `ticketHeld` | the ticket's rows replaced by the tags of its lines now; `rfid_tag` unchanged |
| `processCompleteSale`, `completePendingSale` | `ticketCompleted` | the held rows deleted; each tag still `IN_STOCK` becomes `SOLD` (`sold_at`, `ticket_number` = `sales_number`), its row kept with the paid line |
| `cancelPendingSale` | `ticketCancelled` | the ticket's rows deleted |
| `processReturn` | `returned` | see the return below |

A tag is kept for a line only when it is known, `IN_STOCK`, of the line's item, once per ticket and at most the
item's whole pieces on the ticket (4 pieces with 3 tags: the fourth scanned by its barcode, sold as today). A free
piece of a "buy N get M" promotion is scanned or read like the others (decision of 2026-10-12, `promotion.md`): the
pieces of the item are its paid line and its free line (`quantity` + `freeQuantity` of the line the POS sent; paid 2
and free 1 with 3 tags: 3 `SOLD`), counted from the ticket's saved lines (`RfidSaleTagRepository.linesOf`); the rows
stay on the paid line. Any other tag (unknown,
sold meanwhile by another ticket, of another item, not an EPC) is **skipped with a warning in the log, never a
refusal**: the ticket goes through.

**Return** (decisions of 2026-10-11 and 2026-10-12): only the lines the cashier gave a quantity, per item of the
ticket. When **every line of the item** on the ticket, paid and free, is fully returned after this return
(`returnedQuantity` of each), every tag of the item not yet returned goes back `IN_STOCK`. Otherwise (a line returned
in part, or the paid line returned whole while the free piece is kept) only the tags read (`returnedEpcs`) among the
item's own go back, in the order read, at most the pieces of the item this return takes back.
A tag not read stays `SOLD`: fewer tags than the quantity, a failed or skipped read never blocks the return. A tag
back in stock loses `sold_at` and `ticket_number`; its row keeps the return line.

**The endpoints** (`RfidPosAPI`, `RfidPosService`, both write nothing):

- `POST /rfid/pos-read {pendingTicketId, cartEpcs}` (the body optional): a read with the reader of my POS machine
  (`RfidReadService.readForRequest`), each tag in one group in this order: `notReadClearly` (weak), `unknown`,
  `alreadySold`, `inCart` (in `cartEpcs`), `onPendingTicket` (held by a pending ticket other than
  `pendingTicketId`), else added: `items` [{`itemId`, `itemCode`, `itemName`, `epcs`}], one piece per tag. Plus
  `added`, `posMachineName`, `readerName`, `durationMs`. No machine at my address, or a machine with no reader:
  409 NOT_READY `This POS machine (<ip>) has no reader.`, code `RFID_NO_READER_HERE` (the reader is not called); the other refusals as
  `POST /rfid/read`.
- `GET /rfid/ticket-tags?salesHeaderId=` or `?ticketNumber=`: the ticket's tags [{`epc`, `itemId`, `salesLineId`
  (null on a pending ticket), `returned`}]; 404 no such ticket, 400 neither given.

Out of 3.1.0: RFID on table tickets (no button on a table ticket; `splitAndPay`, `transferTable` unchanged).

**The rows of a ticket written again** (fix of 2026-10-12, ticket 6): held, completed and cancelled first delete the
ticket's rows and flush (`RfidSaleTags.releaseRows`). Hibernate keeps a delete until the flush but inserts a new row
(identity id) at once: without the flush, a pending ticket paid with its own tags inserted them while its old rows were
still there (`uk_rfid_sale_tag_header_epc`).

Tests: `RfidSaleTagsTest` (`tagsSoldPaidPlusFree`, `paidLineReturnedFreeKept`), `RfidSaleTagsJpaTest` (the hooks on the
real repositories over H2: a pending ticket paid with the same tags, one more, one less, saved again, a direct payment, a
pending ticket deleted), `RfidPosAPITest`; the hook calls in `SaleCompletionLoyaltyStampTest` and
`ReturnRefundLoyaltyTest` (`RecordingSaleTagHooks`).

## The front pages (ZSRetail-Front)

A store menu **RFID** (after Inventory; 3.2.0: after Achats; icon Radio) with its pages, only when `GET /config` `rfidEnabled` is true
(never on a head office: its menu is its own, and the getter `appConfig/rfidEnabled` is false there).
`RFID_ROUTES` (`navigation/store-mode-routes.js`): the menu (`VerticalNavMenu`, the group removed when empty), the
router guard (home) and the search bar hide them, like the other store-mode pages. The POS machines page left this menu
in 3.2.0 (Caisse menu, every store, route `admin-pos-machines`: `pos-machines.md`); the description below is of 3.1.0,
its reader parts shown only with `rfidEnabled`.

| Route | Path | Page | Permission |
|---|---|---|---|
| `admin-rfid-readers` | `/admin/rfid/readers` | `views/admin/rfid/RfidReaders.vue` | `read:admin-rfid-readers` |
| `admin-rfid-tags` | `/admin/rfid/tags` | `views/admin/rfid/RfidTags.vue` | `read:admin-rfid-tags` |
| `admin-rfid-assignment` | `/admin/rfid/assignment` | `views/admin/rfid/RfidTagAssignment.vue` | `read:admin-rfid-assignment` |

- **Readers**: the list (name, IP address, port, power, reading time, active), add / edit (a modal; the back end's
  message shown in it as it comes) / delete (a refusal in a toast, e.g. a reader still used by POS machines). Per
  reader: **Test connection** (a spinner, then under the buttons "Connected in N ms: <information>" in green, or the
  error in red) and **Test read** (`components/admin/rfid/RfidReadModal.vue`: reads at once, a spinner, then the tags,
  EPC, best signal, times seen, how many different tags and the duration, or the error; **Read again**). Test read is
  off for an inactive reader.
- **POS machines**: the list (name, IP address, its reader with its address), add / edit / delete, the reader chosen in
  a dropdown of the active readers (the machine's own reader stays in it when it became inactive). At the top, **This
  PC** from `GET /rfid/my-machine`: the address the back end sees, its POS machine and reader and "Ready to read", or
  why it cannot read (3.13.0: in the language of the screen, and nothing for a machine without a reader); **Add this machine** (when no machine has that address) opens the add form with the address
  filled in. From the dev server the address is `127.0.0.1` (the browser calls the back end on the same PC).
- **Field checks in the two popups** (front d8947ec, vee-validate as the Roles page, `@validations`): each field while
  typing and on leaving it, the message under it in red, Save off while a field is wrong or a required one is empty; the
  back end's own refusal still shown above the fields. IP address: `components/inputs/Ipv4Input.vue` (reusable: digits
  and dots only, typed or pasted, four parts of at most 3 digits, the dot added after 3 digits, no fifth part) and the
  rule `ipv4` (four parts 0 to 255, no leading zeros); a POS machine is entered in IPv4 only. Port, power, reading time:
  digits only, rule `int-between` (1-65535, 0-30, 100-10000, "ms" at the right). Name: required, at most 100
  characters, trimmed. Messages `common.validation.*` in the five languages.
- Every request passes `skipErrorPopup` (`components/admin/rfid/rfid-api.js`, timeout 30 s): the page shows the back
  end's `{"error"}` itself, once.
- Labels: `admin.rfid.*` in en, fr, ar (Reader / Lecteur / قارئ; Tag / Étiquette / وسم; de and pt removed in 3.2.0;
  the POS machine texts moved to `admin.posMachines.*` in 3.2.0). The Roles page
  (fixed French labels, like its other groups): group RFID, "Lecteurs RFID", "Étiquettes RFID", "Affectation des
  étiquettes RFID", only when `rfidEnabled`; "Postes de caisse" is in the group Vente on every store since 3.2.0.
- **Tags**: a page of tags (newest first) with the filters item (`components/inputs/ItemPicker.vue`), status, a part of
  the EPC; Move to another item (a popup with the item picker) and Delete, both off for a sold tag (tooltip: kept as the
  record of the piece sold).
- **Tag assignment** (`components/admin/rfid/RfidAssignmentPanel.vue`, the page and the reception popup
  `RfidAssignmentModal.vue`): the reader among the active ones; by default the one marked **Use as default on this PC**
  (`localStorage` key `zsretail.rfid.defaultReaderId`, read and written in try/catch), else the reader of this POS
  machine (`/rfid/my-machine`, matched by name), else none. The item by scanning a barcode or by search (`ItemPicker`:
  `/item/search` while typing; on Enter the exact barcode `/item-barcode/barcode/{code}` first, then the only result or
  the exact code). The expected quantity (optional). **Read**: the counts, NEW ticked except the weak ones (marked
  "weak", tooltip with the reader's minimum signal), OTHER_ITEM in red with their item, SAME_ITEM and SOLD shown; a warning when the
  ticked count differs from the expected quantity. **Save** ("Link N tags"): the ticked NEW tags, then what was linked,
  already on the item, and each refusal with the back end's message.
- **Delivery reception** (`views/admin/holink/DeliveryReception.vue`): on each item line of the four tables (to receive
  and received, BL and ERP invoice) a tag button that opens the assignment as a popup over the reception (the quantities
  being typed are kept): the item fixed, the expected quantity of the line (received, else typed, else sent; a whole
  number only), the source `RECEPTION` with the delivery number and the line. Off (tooltip) while the item is not in this
  store (`itemId` null); hidden without `rfidEnabled` or the Tag assignment permission. It never blocks or changes Receive.
- **POS: the RFID button** (`views/pos/ItemSelection.vue`, in the top row between the barcode field and the families
  search, as high as the fields; the search a little shorter): only with `rfidEnabled` and never in table mode (no RFID
  on table tickets in 3.1.0). Filled with the primary colour and a soft glow, the waves of its radio icon pulsing slowly;
  while reading they pulse fast with a stronger glow (disabled); after a read a flash under a second, green (pieces
  added, no warning) or amber (a warning or an error); with `prefers-reduced-motion` no pulse, the flash colour only.
  A click calls `POST /rfid/pos-read` with the cart's tags and the pending ticket open. Each tag added is one piece of
  its item, one line per item (on the item's line when it is in the cart), its EPC kept on the line (`epcs`, Vuex; sent
  with the payment and the pending ticket, below); the line is priced
  again like any quantity change, so the free pieces rule counts every tag (3 tags of "buy 2, get 1 free": 2 paid + 1
  free). A line with tags shows their count and has no -, + or typed quantity (the bin still removes it); a scan of its
  item goes on it (4 pieces, 3 tags) and it stays locked. A result line above the cart: "POS 1 · Reader 1: 4 added,
  1 already in the cart, 1 already sold, 2 unknown, 3 on a pending ticket, 1 piece(s) not read clearly, check the
  pieces on the reader" (weak is never shown), plus "<item>: N piece(s) scanned before the read, check the quantity"
  for a line that had pieces without a tag (a scanned piece's tag does not work: the read does not count it again;
  nothing is blocked); a refusal (409 no reader here) in red, the back end's message as it comes. Texts
  `pos.itemSelection.rfid.*` in the five languages.
- **POS: payment and pending tickets** (`Payment.vue`, `ItemSelection.vue`; front 9656b58): a line that holds tags sends
  them all with the ticket (`SaleLineDTO.epcs`, the free pieces included: the payment sends quantity = paid and
  `freeQuantity` = free, the back end keeps at most the item's paid + free pieces; Save as pending sends quantity = all
  the pieces), so the payment marks them sold and the pending ticket holds them. A line without tags, and every line
  with RFID off, is sent with no `epcs` field, as before. A pending ticket recalled from the list gets its tags back
  (`GET /rfid/ticket-tags?salesHeaderId=`), each on the line of its item, counted and locked as after a read; a read
  then counts them as already in the cart (the cart's tags are sent). Not loaded: the result line says so in red (do not
  read its pieces again). The result line is cleared when a line is deleted, the cart is cleared, a ticket is recalled,
  and when the screen is left for a payment or a save. After a payment or a save the cart is empty and holds no tags.
- **Save as pending on a recalled ticket** (front 3f5fb37, every store, RFID or not): outside table mode a recalled
  pending ticket is saved again as itself (`update-pending/{id}`: same ticket, number, date and session), never as a
  second one, and the till then works on no pending ticket (before, it kept the old id and the next new sale was paid as
  that old ticket's completion); the customer goes back to the passenger customer, as after a payment. A new cart still
  posts `save-pending`. Table mode is unchanged: there Save as pending on an occupied table still posts `save-pending`
  and leaves a second pending ticket on the table (known, not changed in 3.1.0).
- **POS: the Read button of the return screen** (`views/pos/ReturnProducts.vue`, front 3a68335): on a store with RFID a
  ticket loaded for a return gets its tags (`GET /rfid/ticket-tags?ticketNumber=`); when some are still sold, a panel
  under the lines: **Read** (the POS button's look: `components/pos/RfidReadButton.vue` and `RfidResultLine.vue`, shared
  with the cart) reads with this POS machine's reader (`POST /rfid/read`; a refusal, such as no reader here, is that
  endpoint's own message, decision of 2026-10-12: `pos-read` gives no EPC of a sold tag). A tag read is kept for the
  return when it is of this ticket, still sold, of an item with a return quantity: the first read, at most the item's
  whole pieces typed, its paid and free lines together. The others are counted on the result line: not from this
  ticket, already returned, of an item with no return quantity, above the return quantity, not read clearly (weak, never
  named). The tags kept are worked out from the last read and the quantities typed now, so a change of quantity adjusts
  them: the request never carries more tags than the pieces. A note per item returned that holds tags: returned whole
  (every line of the item, paid and free, to its last piece), its tags go back in stock automatically, no read; in part,
  "N piece(s) not read, their tag stays sold". The return is never blocked. `ProcessReturnRequestDTO.returnedEpcs` is
  sent only when tags are kept: with RFID off or a ticket without tags the screen and the request are as before. The
  tags not loaded: said in red (the pieces of a line returned in part then stay sold). Texts `pos.returnProducts.rfid.*`
  in the five languages.
- **The RFID texts** (step 9, front 2e5395c): every RFID text of the POS screen, the payment, the pending tickets and the
  return screen goes through an i18n key, each in the five languages with the same placeholders. Right to left: the
  button, the result line and the return panel use flex and gap only, so they mirror; the POS machine, reader and item
  names before a count are set apart for the text direction (`rfidIsolate`, Unicode FSI ... PDI), else in Arabic the
  count showed away from its word.

## Permissions (the front pages)

Three role permissions, one per page: `read:admin-rfid-readers` (RFID readers), `read:admin-rfid-tags` (Tags) and
`read:admin-rfid-assignment` (Tag assignment, also the tag button of a delivery reception line). Like the Licence page,
ADMIN gets them without anyone ticking them (`ZZDataInitializer`, `RFID_ADMIN_PERMISSIONS`), but only on a store with
`rfid.enabled=true`: in ADMIN's set of a new database, and given to ADMIN at the first start with RFID on for a database
of before (once; nothing else added or removed). With RFID off nothing RFID's is added. The Roles page lists them (group
RFID) only when `rfidEnabled`; `AppRoleAPI` lists them. As everywhere, the API does not check roles: the permissions
drive the menu and the route guard. Test: `ZZDataInitializerRolesTest.rfidPagesGivenToAdmin`.

`read:admin-rfid-pos-machines` (the POS machines page) was the fourth until 3.2.0; it keeps its key but is no longer
RFID's: every store's ADMIN gets it, so an EMTOP or Happyness ADMIN role gains this one key at its first 3.2.0 start
(`pos-machines.md`, "Permission").

## The SDK

`com.hopeland:rfid-reader-api:2.11-zs1`, a cleaned copy of the vendor's jar in the file repository `libs/maven`, taken by
the store pom only. Why cleaned, the hashes and how to make it again: `libs/hopeland/README.md`.

Measured on the dev desk reader (RFID step 0, 2026-10-11): connect 10 to 16 ms; a read of 1500 ms takes about 1850 ms
in all (connect, stop, start, 1500 ms, stop, 300 ms for the last tags, close); 15 tags every time; a connect to an
address with no reader fails after 5 s (the SDK's own timeout, with a stack trace on the standard error).

## Proofs and tests (RFID step 8)

- `ConfigurationKeysProofTest`: the record gained the key `rfid.enabled` (`keys 52`; `false` in the 14 store
  configurations, `(none)` in the 6 head office ones); no other line changed.
- `InstallationBeansProofTest`: the 7 RFID beans are decided by `Installation.RFID` (`decided 90`; 14 and `decided 97`
  since the tags and POS steps), present only in the
  shape `store, RFID on`; every file of `configs/` and every other shape has none of them (each row unchanged). 3.2.0:
  `PosMachineAPI` and `PosMachineService` left them (every store): `store, RFID on | 12`, `decided 110`.
- `RfidSdkConfinementGuardTest`, and the existing guards (`ProjectSortingGuardTest`: every RFID class under the store's
  package root).
- Store tests: `HopelandSdkJarTest`, `RfidBeansTest`, `RfidAddressesTest`, `RfidReaderServiceTest`,
  `PosMachineServiceTest`, `RfidTagCollectorTest`, `RfidReadServiceTest`, `HopelandRfidReaderTest`, `RfidAPITest`,
  `RfidReaderAPITest`, `PosMachineAPITest`; network-tests: `RfidKeyTest`; core: `AppConfigAPITest` (`rfidEnabled`).
  Test helpers in `store.support`: `InMemoryRfid` (the two tables), `FakeRfidReader`.
- `HopelandRfidReaderManualTest`: the real reader, only with `-Drfid.reader=ip:port` (step 5 above); skipped otherwise.

Full suite on 2026-10-11 after step 7: 974 tests, 0 failures, 2 skipped (the two live tests that need hardware). On
2026-10-12 after the pending ticket payment fix (59aff36): 1031 tests, 0 failures, 2 skipped; with
`RfidReaderBusyTest` (cc6759d): 1032 tests, 0 failures, 2 skipped.
