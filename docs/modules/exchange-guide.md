# L'échange en caisse : guide d'utilisation (3.7.0, mis à jour en 3.9.1)

Pour les caissiers, les responsables et les administrateurs d'un magasin. La description technique est dans
`../roadmap/exchange.md`.

## Ce que fait un échange

Le client rapporte des articles d'un ticket de ce magasin, ou d'un autre magasin du réseau (voir « Le ticket d'un autre
magasin »), et en prend d'autres, en une seule opération. Les articles rapportés donnent un **crédit d'échange** ; ce
crédit paie le nouveau ticket :

- **le nouveau ticket coûte plus que le crédit** : le client paie la différence avec les modes de paiement habituels ;
- **il coûte exactement le crédit** : rien à payer ;
- **il coûte moins que le crédit** : le reste devient un **bon de retour** (imprimé après le ticket), ou, si le magasin
  n'autorise pas le bon de retour, le client **renonce** au reste (le caissier le confirme). Un échange ne rend jamais
  d'espèces.

Le nouveau ticket garde le client et la carte de fidélité du ticket d'origine. Les points de fidélité suivent les
articles : le client finit avec les points des nouveaux articles.

## Activer l'échange

**Configuration générale › Retours produits** :

- **« Autoriser l'échange »** : affiche le choix « Échange » sur l'écran de retour (désactivé par défaut) ;
- **« Autoriser le bon de retour »** : sans bon de retour, le reste d'un échange est abandonné par le client.

## Les droits à la caisse

Page **Rôles**, bloc **« Actions de caisse »**. Un caissier dont le rôle n'a pas le droit passe le badge d'un responsable.

| Opération | Droits demandés |
|---|---|
| Échange sans reste, ou dont le client abandonne le reste | « Effectuer un retour » |
| Échange dont le reste devient un bon de retour | « Effectuer un retour » et « Émettre un bon de retour » |
| Retour avec un bon de retour | « Effectuer un retour » et « Émettre un bon de retour » |
| Retour remboursé en espèces | « Effectuer un retour » et « Rembourser en espèces » |

- « Effectuer un retour » est demandé à l'ouverture de l'écran **Retour**. Les deux autres le sont au moment de valider.
- Un seul passage de badge suffit pour une opération : le badge du responsable passé à l'ouverture sert aussi pour la
  validation, si son rôle a le droit demandé.
- Pour laisser les caissiers faire les échanges seuls, et demander un responsable pour les espèces et les bons : cochez
  seulement « Effectuer un retour » dans le rôle Caissier.

## Faire un échange

1. Le panier doit être vide. Ouvrez **Retour** et scannez ou saisissez le ticket d'origine.
2. Choisissez **« Échange »** (« Le client prend d'autres articles »), cochez les articles rapportés et leurs
   quantités. Le **crédit d'échange** s'affiche. Touchez **« Choisir les nouveaux articles »**.
3. La caisse s'ouvre en mode échange : le bandeau **« Échange en cours »** rappelle le ticket d'origine, le crédit, le
   client et la carte de fidélité (non modifiables). Ajoutez les nouveaux articles comme pour une vente.
4. Passez au paiement : la première ligne **« Échange »** montre le crédit utilisé. Encaissez la différence s'il y en
   a une. Si le crédit couvre le total, les modes de paiement sont grisés : rien à payer.
5. Touchez **« Valider l'échange »**. Si un bon de retour doit être émis pour le reste et que votre rôle n'a pas le droit
   « Émettre un bon de retour », le badge d'un responsable est demandé. Le retour et le nouveau ticket sont enregistrés ensemble : si l'un est refusé,
   rien n'est enregistré et la page reste comme elle était.

Pendant un échange, les tickets en attente, la division de l'addition, les tables, les autres retours et l'utilisation
des points sont fermés. **« Annuler l'échange »** arrête tout : rien n'a encore été enregistré (si le panier contient
de nouveaux articles, le droit « Vider le panier » est demandé).

## Ce qui est imprimé

- **Le ticket du nouvel achat** : ses articles, puis, avant les paiements, le bloc **« ARTICLES RETOURNÉS »** (le
  ticket d'origine, chaque article rapporté avec sa quantité, le crédit d'échange). La ligne de paiement « Échange »
  porte le crédit utilisé. En bas des paiements : **« Bon de retour pour le reste : VOU-… X TND »** ou **« Reste
  abandonné par le client : X TND »**.
- **Le bon de retour du reste** (s'il y en a un) : en grand, le montant que le client peut encore utiliser ; en petit,
  le montant initial du bon et la part déjà utilisée. La réimpression de tout bon utilisé en partie suit la même
  règle.

## Retrouver un échange

- **Retours** : le retour porte la marque **« Échange »** et le lien vers le nouveau ticket ; le montant abandonné par
  le client s'affiche s'il y en a un.
- **Historique des tickets** : le nouveau ticket porte la marque **« Échange »** et le lien vers le retour. Sa ligne de
  paiement « Échange » ne peut pas changer de mode de paiement (« Crédit d'échange : non modifiable »), et aucun
  paiement d'un ticket d'échange ne peut devenir un bon de retour.
- **Tickets X et Z** : dans le bloc des retours, la ligne **« dont échanges (n) »** avec le crédit des échanges (déjà
  compté dans les retours en bon : les totaux ne changent pas). Le crédit reste dans les paiements, il n'est pas dans le contrôle.
- **Clôture de la session** : le crédit d'un échange n'est pas à compter, il n'y a aucun papier dans le tiroir. Le montant
  attendu et l'écart ne le contiennent pas. Si la session n'a que des échanges, « Bon de Retour » n'est pas demandé. Un vrai bon de
  retour papier se compte comme avant. Le détail de la session indique « Crédit d'échange (n), non compté » avec le montant.
- **Journal du jour** et **détail d'une session** : la marque « Échange » sur le retour et le nouveau ticket.
- **Headoffice** : les pages Tickets et Retours du headoffice montrent la même marque, avec le numéro de l'autre document (un
  headoffice plus ancien ignore simplement ces informations).

## Le ticket d'un autre magasin

Un ticket acheté dans un autre magasin du réseau peut être **échangé** ici, quand les deux magasins participent aux
échanges entre magasins (réglage de chaque magasin, au headoffice). Saisissez ou scannez son numéro comme pour un ticket de ce
magasin : la caisse le demande au headoffice.

- **L'échange seulement** : pas de remboursement en espèces ni de bon de retour à la place de l'échange. Le reste d'un
  échange suit la même règle que pour un ticket de ce magasin.
- Les quantités déjà reprises dans un autre magasin sont décomptées : un article n'est jamais repris deux fois.
- Le **headoffice doit répondre** : sinon le ticket ne peut pas être repris pour le moment.
- Ne peuvent pas être repris ici : un ticket vendu avec une carte de convention, et un article inconnu dans ce magasin. Un
  ticket avec une carte de fidélité se reprend quand la fidélité est partagée par le headoffice.
