ZS Retail - one file per installation, outside the WAR
======================================================

Two applications, each its WAR (docs/deploy-note.md): the store (StoreApplication) and the head office
(HeadOfficeApplication). The application is the installation type. Inside the WARs there are only three configuration
files, and they hold NO database, port or folder:
  application.properties             common lines (in core, in both WARs)
  application-store.properties       what a store is (the store WAR)
  application-headoffice.properties  what a head office is (the head office WAR)

Every installation has its own file. It says where it runs: database, port, log file, upload folder, NAV connection,
head office address and key; it may change an owner. It names no type: the application is the type, and a line that
names it stops the startup, as does any line of 2.2.2 that is no longer read (code cleanup step 8; what to change:
docs/deploy-note.md, "Upgrade from 2.2.2 to 2.3.0: the outside file"). Its keys win over the three files above.

The models of a new installation (3.6.0, they replaced machine-model.properties): docs/config/reference-store.properties
and docs/config/reference-headoffice.properties, every key of that type with what it does, its values and its default.

This folder holds every such file of the repository (code cleanup step 7: deploy/ joined it):
  dev\                       this PC's dev instances (store A, store B, store C, the dev head office, with NAV)
  rehearsal\                 the rehearsal pair (devenv\rehearsal.ps1)
  customers\                 customers' values without their passwords; happyness-headoffice: the Happyness head
                             office (catalogue only from the ERP, its stores' invoices from the ERP, no stock);
                             zen-headoffice and zen-store (3.1.0): the ZEN head office, configured as Happyness's with
                             erp.connector=zen (supply HEAD_OFFICE until step 9 of the item variants), and a store of
                             its network (erp.connector=none), every value a CHANGE_ME placeholder;
                             parafendri-store (3.1.2): a store of a ParaFendri point de vente on the ERP as EMTOP's,
                             erp.connector=parafendri (step 0: erp.sync.enabled=false), placeholders
  happyness-from-scratch\    the Happyness franchise as first set up on this PC on 2026-10-04: a head office and two
                             stores without the ERP catalogue (ports 889, 557, 558)
  local\                     this PC's own files (e.g. test_happyness_ho.properties), never committed since
                             2026-10-11 (the Happyness head office moved to customers\happyness-headoffice); a file
                             committed here would be read by the tests, upgraded

Given to the IDE by the VM argument of a launch (each developer's own, not in the repository since 2026-10-11), e.g.
  -Dzsretail.machine-file="${project_loc:zsretail-parent}/configs/dev/store-b.properties"

On a server: copy one of these files into the Tomcat as conf\zsretail\zsretailws.properties (the WAR is deployed as
zsretailws) and change its values (database, folders, head office address and key). The WAR of the installation's
type goes in its Tomcat and is never edited.

How to check: the log line "Installation: type ..., database ..., outside file ..." at startup.

ERP connector "POS pages" (erp.happyness.*, ERP catalogue step 5): a head office whose catalogue only comes from a NAV /
Business Central with the pages ItemCategory, PointStockPOS and ItemBarCodePOS. Its lines go in that head office's own
file here (customers\happyness-headoffice.properties has them), never in the WAR: erp.connector=happyness (the only line that
chooses a connector; erp.connector=emtop for EMTOP's NAV), then base-url, company, domain, username, password
(CHANGE_ME in the repository, filled on the PC only), default-vat, price-includes-vat.
GET only: it never writes to the ERP. List of keys and startup refusals: docs/deployment-modes.md.
