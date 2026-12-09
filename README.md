# Spectre

Prototype Android pour explorer les supports d’antennes-relais répertoriés par l’ANFR dans un rayon de 2 km. Chaque marqueur regroupe les lignes du jeu de données portant le même identifiant de support, avec les opérateurs, générations et statuts disponibles.

## Compiler et lancer

Prévoir un JDK 17 ou 21, Android Studio compatible avec AGP 9.0, le SDK Android 34, les Build Tools 36.0.0 et un émulateur ou téléphone sous Android 11 minimum. Android Studio configure le SDK à l’ouverture. En ligne de commande, définir `ANDROID_HOME` sur le chemin du SDK.

```sh
./gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest
./gradlew :app:installDebug
```

Sous Windows, utiliser `gradlew.bat`. L’APK est généré dans `app/build/outputs/apk/debug/`. Le build télécharge les dépendances depuis Google Maven et Maven Central. Versions fixées pour le prototype : Gradle 9.2.1, AGP 9.0.1 et Kotlin 2.3.21. [Compatibilité Gradle/AGP](https://developer.android.com/build/releases/about-agp) · [Compatibilité KMP](https://kotlinlang.org/docs/multiplatform-compatibility-guide.html).

## Essayer la carte

Au lancement, la carte indique Paris comme zone de départ. **Ma position** demande la localisation au premier usage, privilégie un relevé récent du fournisseur fusionné/réseau puis le GPS et peut utiliser une dernière position connue de moins de deux minutes. L’application indique la précision estimée à côté du bouton **Recentrer**. Un émulateur Android ne reprend pas automatiquement la position de l’ordinateur : dans sa barre d’outils, ouvrir **Extended controls → Location**, choisir un point et l’envoyer. En cas de refus ou d’indisponibilité, utiliser la recherche d’adresse ou ouvrir **Saisir des coordonnées**.

La barre **Ville ou adresse** propose des adresses et des communes après trois caractères. Choisir une suggestion déplace la carte et charge les supports ANFR dans un rayon de 2 km. La recherche utilise l’API de la Base Adresse Nationale (`api-adresse.data.gouv.fr`), gratuite, sans clé et adaptée aux adresses françaises ; elle retourne des coordonnées que le dépôt ANFR utilise directement. [Documentation BAN](https://adresse.data.gouv.fr/outils/api-doc/adresse) · [Exemple de recherche](https://api-adresse.data.gouv.fr/search/?q=Paris&limit=2).

Le repère bleu indique le centre de recherche, les repères orange représentent les supports ANFR. La section **Affichage** permet d’activer ou de masquer les cercles indicatifs : leur rayon conventionnel varie selon la génération (2G : 1,5 km, 3G : 1 km, 4G : 700 m, 5G : 300 m). Ces cercles ne sont pas des zones de couverture mesurées ou fournies par l’ANFR ; les générations inconnues n’ont pas de cercle. Les premiers supports s’affichent pendant la pagination. Toucher un marqueur ou l’un des cinq supports les plus proches sous la carte pour ouvrir sa fiche. En mode avion, vérifier l’état d’erreur et relancer après avoir rétabli la connexion. Les coordonnées du centre sont envoyées à l’ANFR et le fond de carte demande les tuiles de la zone affichée.

## Données et architecture

- `app` contient Compose, la localisation Android et la carte OpenStreetMap via osmdroid. Le fond utilise le cache de tuiles local, avec attribution visible. [Politique des tuiles](https://operations.osmfoundation.org/policies/tiles/)
- `shared/commonMain` contient les coordonnées, le modèle, le contrat `TowerRepository` et le client paginé. Les moteurs HTTP Ktor sont OkHttp sur Android et Darwin sur les cibles iOS Arm64. L’application iOS et son interface restent à créer.
- Le client utilise l’API Data4Citizen du jeu `observatoire_2g_3g_4g` et vérifie aussi la distance côté client. Le plafond de 1 000 lignes par recherche peut produire des résultats partiels, signalés dans l’interface. [Jeu ANFR](https://data.anfr.fr/visualisation/?id=observatoire_2g_3g_4g) · [Documentation API](https://data.anfr.fr/api)
- Pour Room KMP, conserver le contrat de dépôt. Stocker les supports par identifiant ANFR et les résultats par zone, avec une date de fraîcheur et un indicateur d’exhaustivité. Écrire un instantané de recherche dans une transaction. En cas d’échec réseau, le dépôt pourra renvoyer le dernier instantané en signalant son ancienneté.
- Pour la couche thermique, agréger les identifiants de supports uniques par maille d’aire connue. Afficher des supports par km² et signaler les zones dont les données sont partielles. Les mesures de puissance ou de couverture nécessiteraient d’autres données.
