# Fiber Follow-up

Application locale de suivi des installations fibre, Windows et Android. Aucun LLM, serveur payant, abonnement ou télémétrie. Projet indépendant.

## Utilisation

1. Installer `Release/Fiber-Follow-up-Setup.exe` et ouvrir le raccourci du bureau.
2. Choisir la langue, saisir le numéro WhatsApp, puis associer le compte par QR ou code d’association si disponible. Le numéro réel doit correspondre au numéro saisi.
3. Importer `Release/Customers-Template.xlsx`, contrôler les colonnes et l’aperçu puis confirmer.
4. Dans Messagerie, sélectionner les clients et démarrer. Les plages horaires, délais, messages et réponses se règlent dans Paramètres.
5. Pour Android, installer l’APK, activer la liaison LAN sur Windows, créer un QR puis le scanner avec Android sur le même réseau privé.

Consulter les guides AR/FR, `TEST-REPORT.md`, `ARCHITECTURE.md` et `BUILD-INSTRUCTIONS.md` dans Release.

## Fonctionnement et limites

- Le moteur WhatsApp s’exécute sur Windows. Windows doit rester allumé, connecté et l’application ouverte ou réduite dans la zone de notification.
- Android est un client natif Java/WebView, connecté par HTTPS avec épinglage du certificat. Il ne remplace pas le moteur Windows. Aucune preuve de moteur WhatsApp autonome stable sur Android n’a été obtenue ; il n’est pas proposé.
- Les bibliothèques WhatsApp Web sont non officielles. Le protocole peut changer. Aucun abonnement technique, mais Internet, électricité et éventuels coûts de données restent à votre charge.
- Les tests automatisés emploient exclusivement des données et un adaptateur WhatsApp simulés. Le compte réel n’a pas été lié et aucun client réel n’a reçu de message.
- Les messages audio sont signalés ; ils restent à écouter dans WhatsApp. Pas de transcription ni de téléchargement automatique des médias.
- Les sauvegardes .ffb sont chiffrées ; SQLite et le profil Chromium locaux sont protégés par ACL Windows, sans chiffrement individuel. Le chiffrement du disque est recommandé pour une protection au repos.
- Installateur Windows non signé commercialement. APK signé avec la clé locale du projet. Mises à jour manuelles.

## Développement

`npm ci`, `npm test`, `npm run build`, `npm start`, `npm run package:win`.

Le moteur local écoute seulement sur loopback. Activer LAN expose TCP 47832 (HTTPS) et UDP 47833 (découverte), restreints aux adresses privées et protégés par appairage. Aucun transfert de port vers Internet n’est nécessaire.

Les sources, outils locaux nécessaires au packaging, clés de signature locales et preuves QA restent dans ce dossier. Ne publiez pas les clés, bases, profils de session ou dossiers QA contenant des certificats de test.
