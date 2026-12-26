# « Gestion » depuis la caisse : guide d'utilisation (3.6.0)

Pour les responsables et les administrateurs d'un magasin. La description technique est dans
`pos-management-access.md`.

## Le bouton « Gestion »

Sur l'écran de caisse (et sur l'ouverture de session), le bouton **« Gestion »** (l'ancien bouton « Admin ») ouvre les
pages de gestion sans fermer le travail du caissier :

- un utilisateur qui n'est pas caissier le voit toujours, comme avant ;
- sur la caisse d'un caissier, il n'apparaît que si le magasin l'a activé (réglage « Bouton « Gestion » sur la caisse
  d'un caissier », ci-dessous).

Le bouton ouvre la fenêtre **« Accès à la gestion »**.

## Entrer par badge ou par mot de passe

En haut de la fenêtre, le choix **« Badge | Mot de passe »** (quand le magasin accepte le badge). La caisse se souvient
du dernier mode utilisé ; la première fois, elle s'ouvre sur le badge.

- **Badge** : la zone « Scannez votre badge » est prête dès l'ouverture : passez le badge sur le lecteur. Si la zone
  indique « Touchez ici, puis passez le badge. », touchez-la d'abord. Un badge passé alors que « Mot de passe » est
  affiché est lu aussi.
- **Mot de passe** : un responsable connecté à la caisse saisit seulement son mot de passe (« Un autre utilisateur ? »
  pour entrer sous un autre nom) ; sur la caisse d'un caissier, saisissez l'identifiant et le mot de passe de celui qui
  entre.

Ce qui se passe ensuite :

- **c'est l'utilisateur de la caisse lui-même** (un responsable en mode caisse) : il retrouve ses pages de gestion,
  comme avant ;
- **c'est quelqu'un d'autre** : une **visite** commence. Le caissier reste connecté, sa session et son ticket en cours
  restent intacts ; tout ce qui est fait pendant la visite est enregistré au nom du visiteur (Journal des événements :
  « Visite de gestion commencée », « Visite de gestion terminée »).

Un refus est toujours expliqué dans la fenêtre : badge inconnu, révoqué ou expiré, compte désactivé, rôle de caissier
(un caissier n'a pas accès à la gestion), mot de passe incorrect. Après **5 refus de suite**, l'accès est bloqué
5 minutes sur ce poste ; la fenêtre indique l'heure à laquelle réessayer.

## Pendant la visite : le bandeau et le retour

- Sur chaque page de gestion, un bandeau rappelle qui visite la caisse de qui : « Sonia (Responsable) · visite sur la
  caisse de Amine », avec le bouton **« Retour à la caisse »**.
- Les écrans de caisse ne sont pas accessibles pendant une visite : aucune vente n'est faite au nom du visiteur. Dans
  la barre du haut, « Retour à la caisse » et « Déconnexion » terminent la visite (ils ne déconnectent pas le caissier).
- Le retour ne demande aucun mot de passe : le caissier retrouve sa caisse, son ticket, son client et sa table tels
  qu'il les a laissés. Si la page est rechargée pendant la visite, le ticket du caissier est conservé.

## Le retour automatique

- **Inactivité** : sans clic, touche, toucher ni défilement pendant le temps réglé (5 minutes par défaut), une fenêtre
  « Toujours là ? » compte 30 secondes. **« Rester »** continue la visite ; à zéro, la caisse revient au caissier.
- **Durée maximale** : une visite dure au plus 4 heures. Peu avant, la fenêtre « Fin de la visite » compte 30 secondes,
  même si le visiteur travaille ; pour continuer, rouvrez « Gestion » depuis la caisse.
- Sur une fiche de convention modifiée et non enregistrée, ou une réception de transfert dont des scans sont en cours,
  la fenêtre prévient : « Les modifications non enregistrées sur cette page seront perdues. » Enregistrez avant la fin
  du compte à rebours.

## Les trois réglages

Page **Configuration générale**, onglet **« Caisse et clôture »**, partie **« Gestion depuis la caisse »** (un magasin
seulement) :

| Réglage | Par défaut | Effet |
|---|---|---|
| Bouton « Gestion » sur la caisse d'un caissier | désactivé | Activé : un responsable peut ouvrir la gestion depuis la caisse d'un caissier |
| Entrer dans « Gestion » avec un badge | activé | Désactivé : le mot de passe seulement (pas de choix « Badge ») |
| Retour automatique à la caisse après (minutes) | 5 | De 1 à 60 minutes sans activité avant le retour automatique |

Les caisses prennent les nouveaux réglages au prochain chargement de leur écran.
