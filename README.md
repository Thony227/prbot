# GhostPR (version native Android)

Application Android qui fait les tâches PR.SOCIAL (Instagram) toute seule, sans PC, sans Termux.
Elle utilise un service d'accessibilité : elle lit l'écran de Chrome et d'Instagram et touche à ta place.

## Obtenir l'APK (depuis le téléphone)
1. Mets ce dossier dans un dépôt GitHub (voir INSTALLATION.txt).
2. GitHub compile tout seul : onglet **Actions** > « Build APK » (3 à 6 minutes).
3. Télécharge **GhostPR.apk** dans **Releases > latest**, installe-le (autorise « sources inconnues »).
4. Ouvre GhostPR > active le service d'accessibilité > ouvre pr.social dans Chrome > touche le bouton.

## En cas de souci
- L'appli affiche elle-même l'erreur si elle plante : bouton « Copier l'erreur ».
- Onglet **Outils > Diagnostic** : capture ce que GhostPR voit et copie le texte.
- Onglet **Réglages > Mode test** : lit les tâches sans rien faire sur Instagram.

## Limites de cette première version
- Les tâches qui exigent une capture d'écran sont sautées.
- Seul PR.SOCIAL est géré.
- Non testée sur un vrai téléphone au moment de l'écriture : prévoir un tour de réglage via le diagnostic.
