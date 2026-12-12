# L'échange en caisse : guide d'utilisation (3.7.0)

Pour les caissiers, les responsables et les administrateurs d'un magasin. La description technique est dans
`../roadmap/exchange.md`.

## Ce que fait un échange

Le client rapporte des articles d'un ticket de ce magasin et en prend d'autres, en une seule opération. Les articles
rapportés donnent un **crédit d'échange** ; ce crédit paie le nouveau ticket :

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

## Faire un échange

1. Le panier doit être vide. Ouvrez **Retour** et scannez ou saisissez le ticket d'origine.
2. Choisissez **« Échange »** (« Le client prend d'autres articles »), cochez les articles rapportés et leurs
   quantités. Le **crédit d'échange** s'affiche. Touchez **« Choisir les nouveaux articles »**.
3. La caisse s'ouvre en mode échange : le bandeau **« Échange en cours »** rappelle le ticket d'origine, le crédit, le
   client et la carte de fidélité (non modifiables). Ajoutez les nouveaux articles comme pour une vente.
4. Passez au paiement : la première ligne **« Échange »** montre le crédit utilisé. Encaissez la différence s'il y en
   a une. Si le crédit couvre le total, les modes de paiement sont grisés : rien à payer.
5. Touchez **« Valider l'échange »**. Le retour et le nouveau ticket sont enregistrés ensemble : si l'un est refusé,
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
  compté dans les retours en bon : les totaux ne changent pas).
- **Journal du jour** et **détail d'une session** : la marque « Échange » sur le retour et le nouveau ticket.
- **Siège** : les pages Tickets et Retours du siège montrent la même marque, avec le numéro de l'autre document (un
  siège plus ancien ignore simplement ces informations).

## Limites de cette version

L'échange se fait sur un ticket **de ce magasin** seulement. L'échange d'un ticket d'un autre magasin est prévu pour
plus tard.
