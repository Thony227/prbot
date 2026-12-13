# GhostPR (application Android native)

GhostPR utilise un service d'accessibilité Android pour lire les éléments exposés par le navigateur et Instagram, puis interagir avec les écrans visibles.

## Construire l'APK

1. Ouvre le dépôt GitHub et sélectionne la branche de correction souhaitée.
2. Dans **Actions**, attends la fin du workflow **Build APK**.
3. Récupère l'artefact **GhostPR-apk** du workflow correspondant au commit.
4. Installe l'APK sur Android et active le service d'accessibilité.

## Fonctionnalités présentes dans le code

- Lecture de l'arbre d'accessibilité et observation des événements de changement d'écran.
- Navigation vers PR.SOCIAL et actualisation de la page courante.
- Gestion des tâches Instagram reconnues par le parseur : suivi, J'aime, commentaire, story, vue, enregistrement et republication.
- Capture et tentative de jonction d'une preuve lorsque la consigne l'exige.
- Pause/reprise coopérative, compteur séparé des tâches détectées, commencées, validées, échouées et à vérifier.
- Mode test et journal de diagnostic.

## Limites à garder en tête

- Une compilation réussie ne prouve pas le fonctionnement sur un téléphone réel.
- La lecture repose principalement sur les éléments d'accessibilité exposés par les applications. L'OCR n'est pas encore intégré.
- Les validations dépendent des états réellement présentés par PR.SOCIAL et Instagram. En cas de résultat incertain, GhostPR s'arrête et ne compte pas la tâche comme terminée.
- Les captures d'écran nécessitent Android 11 ou plus et l'autorisation du service d'accessibilité.
- Le comportement des navigateurs autres que Chrome/Firefox doit encore être vérifié sur appareil.

## Diagnostic

Dans **Outils > Diagnostic**, copie l'arbre d'accessibilité de l'écran actif. Le mode test permet d'analyser les missions sans effectuer d'action Instagram.
