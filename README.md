# Spectre

Prototype Android pour explorer les supports d’antennes-relais répertoriés par l’ANFR dans la zone visible de la carte. Chaque marqueur regroupe les lignes du jeu de données portant le même identifiant de support, avec les opérateurs, générations et statuts disponibles.

## Compiler et lancer

Prévoir un JDK 17 ou 21, Android Studio compatible avec AGP 9.0, le SDK Android 34, les Build Tools 36.0.0 et un émulateur ou téléphone sous Android 11 minimum. Android Studio configure le SDK à l’ouverture. En ligne de commande, définir `ANDROID_HOME` sur le chemin du SDK.

```sh
./gradlew :app:assembleDebug :app:lintDebug :app:testDebugUnitTest
./gradlew :app:installDebug
```

Sous Windows, utiliser `gradlew.bat`. L’APK est généré dans `app/build/outputs/apk/debug/`. Le build télécharge les dépendances depuis Google Maven et Maven Central. Versions fixées pour le prototype : Gradle 9.2.1, AGP 9.0.1 et Kotlin 2.3.21. [Compatibilité Gradle/AGP](https://developer.android.com/build/releases/about-agp) · [Compatibilité KMP](https://kotlinlang.org/docs/multiplatform-compatibility-guide.html).

## Essayer la carte

Au lancement, la carte indique Paris comme zone de départ. **Ma position** demande la localisation au premier usage, privilégie un relevé récent du fournisseur fusionné/réseau puis le GPS et peut utiliser une dernière position connue de moins de deux minutes. L’application indique la précision estimée à côté du bouton **Recentrer**. Un émulateur Android ne reprend pas automatiquement la position de l’ordinateur : dans sa barre d’outils, ouvrir **Extended controls → Location**, choisir un point et l’envoyer. En cas de refus ou d’indisponibilité, utiliser la recherche d’adresse ou ouvrir **Saisir des coordonnées**.

La barre **Ville ou adresse** propose des adresses et des communes après trois caractères. Choisir une suggestion déplace la carte et charge les supports ANFR dans la zone visible de la carte. La recherche utilise le service de géocodage de la Géoplateforme IGN, gratuite, sans clé et adaptée aux adresses françaises ; elle retourne des coordonnées que le dépôt ANFR utilise directement. [Documentation BAN](https://adresse.data.gouv.fr/outils/api-doc/adresse) · [Exemple de recherche](https://data.geopf.fr/geocodage/search/?q=Paris&limit=2).

Le repère bleu indique le centre de recherche, les pictogrammes de pylône orange représentent les antennes relais ANFR. La carte occupe environ 70 % de la hauteur utile quand le panneau **Antennes relais** est réduit. Fais glisser la poignée vers le haut, puis fais défiler les supports par distance. Fais glisser la poignée vers le bas pour réduire le panneau. Une ligne ou un marqueur ouvre la fiche du support. Le panneau contient aussi le réglage des cercles de portée indicative. Leur rayon conventionnel varie selon la génération (2G : 1,5 km, 3G : 1 km, 4G : 700 m, 5G : 300 m). Ces cercles représentent une estimation conventionnelle. Les premiers supports s’affichent pendant la pagination. Le bouton flottant **Opérateurs** permet de choisir les opérateurs visibles sur la carte et dans la liste. Un support partagé reste visible s’il contient au moins un système d’un opérateur sélectionné. En mode avion, vérifier l’état d’erreur et relancer après avoir rétabli la connexion. Les coordonnées du centre sont envoyées à l’ANFR et le fond de carte demande les tuiles de la zone affichée.

## Données et architecture

- `app` contient Compose, la localisation Android et la carte OpenStreetMap via osmdroid. Le fond utilise le cache de tuiles local, avec attribution visible. [Politique des tuiles](https://operations.osmfoundation.org/policies/tiles/)
- `shared/commonMain` contient les coordonnées, le modèle, le contrat `TowerRepository` et le client paginé. Les moteurs HTTP Ktor sont OkHttp sur Android et Darwin sur les cibles iOS Arm64. L’application iOS et son interface restent à créer.
- Le client utilise l’API Data4Citizen du jeu `observatoire_2g_3g_4g` et vérifie aussi la distance côté client. Le plafond de 1 000 lignes par recherche peut produire des résultats partiels, signalés dans l’interface. [Jeu ANFR](https://data.anfr.fr/visualisation/?id=observatoire_2g_3g_4g) · [Documentation API](https://data.anfr.fr/api)
- Pour Room KMP, conserver le contrat de dépôt. Stocker les supports par identifiant ANFR et les résultats par zone, avec une date de fraîcheur et un indicateur d’exhaustivité. Écrire un instantané de recherche dans une transaction. En cas d’échec réseau, le dépôt pourra renvoyer le dernier instantané en signalant son ancienneté.
- Pour la couche thermique, agréger les identifiants de supports uniques par maille d’aire connue. Afficher des supports par km² et signaler les zones dont les données sont partielles. Les mesures de puissance ou de couverture nécessiteraient d’autres données.

## Couches de la carte

Le bouton **Couches** propose trois dispositions, des filtres 2G–5G et des interrupteurs indépendants. **Comparer deux opérateurs** donne le nombre de supports proches, la couverture déclarée au centre recherché et jusqu’à trois tests récents par opérateur. Les choix du filtre **Opérateurs** s’appliquent aux couches et à la liste. La comparaison reste disponible même quand un opérateur est masqué sur la carte.

- **Exposition mesurée** : l’application interroge le jeu [Sondes autonomes ANFR](https://data.anfr.fr/visualisation?id=mesures-sondes-autonomes). Elle regroupe jusqu’aux 100 relevés récents par position et affiche la date et la valeur en V/m du relevé le plus récent parmi ceux reçus. Une absence de point signifie qu’aucun relevé n’a été trouvé dans les résultats.
- **Couverture déclarée** : télécharger les fichiers GeoPackage de [Mon réseau mobile](https://www.data.gouv.fr/datasets/mon-reseau-mobile), ouvrir la couche dans QGIS, découper autour de la zone à étudier puis exporter en GeoJSON WGS84 (EPSG:4326). L’export doit avoir un champ `operator` ou `operateur` et peut inclure le champ `niveau`. Les codes métropolitains 20801, 20810, 20815 et 20820 sont reconnus. Si l’opérateur n’est indiqué que dans le nom du fichier, ajouter son nom dans un champ texte `operator` avant export. Les champs `techno` et `date` sont facultatifs. Importer ensemble les fichiers à comparer, 20 Mo maximum par fichier. Les polygones et leurs trous sont conservés.
- **Qualité mesurée** : télécharger les [campagnes Arcep](https://data.arcep.fr/mobile/mesures_qualite_arcep/), extraire les CSV au format courant (2022 et après), puis sélectionner les fichiers dans **Importer les mesures CSV**. Les colonnes `latitude_start`, `longitude_start`, `operator` et `protocole` sont requises. Des exports régionaux de moins de 35 millions de caractères par fichier limitent la mémoire utilisée. Les points sont filtrés aux limites visibles de la carte, et la carte affiche au plus 350 mesures par zone.

Les deux couches Arcep utilisent des imports locaux. Une nouvelle sélection de fichiers remplace l’import précédent de la couche concernée. La couverture déclarée et les mesures ponctuelles sont affichées sur des couches dédiées. Les cercles de portée restent une approximation conventionnelle optionnelle.

## Radio FM et DAB+

Dans **Couches**, active **Radio FM et DAB+**, puis coche les technologies souhaitées. Le champ de recherche filtre les sites, exploitants et fréquences ou bandes du catalogue. Les pictogrammes de poste radio turquoise et la liste représentent les sites déclarés dans la zone visible. La fiche donne les bandes publiées et la date de mise en service lorsqu’elle est renseignée. Les bandes larges sont affichées telles quelles. Elles ne donnent pas la fréquence d’un programme FM ni le canal d’un multiplex DAB+. Le lien Arcom permet de consulter les radios par nom et la réception estimée par commune.

Le catalogue embarqué est issu de l’export ANFR du 30 novembre 2026, publié en décembre 2026 sous Licence Ouverte 2.0. Pour le régénérer, télécharger les archives **Tables supports antennes émetteurs bandes** et **Tables de référence** du même millésime depuis [data.gouv.fr](https://www.data.gouv.fr/datasets/donnees-sur-les-installations-radioelectriques-de-plus-de-5-watts-1), puis lancer depuis le projet :

```sh
python3 scripts/build_radio_catalog.py donnees.zip reference.zip app/src/main/assets/radio-anfr.tsv
```

La carte actualise les résultats après un déplacement, un zoom ou un changement de taille. Les requêtes précédentes sont annulées lorsque la zone visible change. Pour les vues de plus de 100 km de large ou de haut, il faut zoomer pour charger les antennes et les mesures ANFR. Les émetteurs du catalogue local restent consultables, avec au plus 350 sites affichés par vue.

## Webcams publiques

Dans **Couches**, active **Webcams publiques**. Les caméras bleues et la liste suivent la zone visible de la carte. Choisis une catégorie ou ouvre une fiche pour charger l’image. **Plein écran** agrandit l’aperçu ou le lecteur. **Actualiser l’image** demande une nouvelle image. Pour les sources qui les proposent, **Direct** et **Timelapse** ouvrent le lecteur intégré au moment de l’appui.

- **Grand Lyon** fonctionne sans clé. Le jeu Criter fournit les coordonnées et des images du trafic, extraites du flux vidéo environ toutes les minutes. [Métropole de Lyon · données ouvertes](https://www.data.gouv.fr/datasets/cameras-web-criter-de-la-metropole-de-lyon)
- **Orléans Métropole** charge les webcams municipales géolocalisées. La fiche ouvre le lecteur officiel. [Catalogue Orléans](https://www.data.gouv.fr/datasets/webcam-orleans-metropole)
- **Loire-Atlantique** charge les images du pont de Saint-Nazaire et des bacs de Loire. Les repères indiquent les franchissements, avec une position indicative. [Catalogue Loire-Atlantique](https://data.loire-atlantique.fr/explore/dataset/224400028_webcams-du-pont-de-saint-nazaire-et-des-bacs-de-loire-rt/information/)
- **SkiRadar** affiche un repère par station de ski qui référence des webcams, avec le nombre de vues et un lien vers la section webcams de la fiche. [API SkiRadar](https://www.data.gouv.fr/dataservices/skiradar-feed-json-des-stations-de-ski-francaises)
- **Windy** est facultatif. Obtiens une clé **Webcams API**, puis saisis-la dans **Couches → Webcams publiques → Configurer Windy**. La clé est chiffrée et conservée dans une base SQLite locale exclue des sauvegardes. Elle est relue au prochain lancement et peut être retirée via **Modifier la clé Windy**. Windy charge jusqu’à 50 webcams par zone, une fois la carte suffisamment zoomée. Les images et lecteurs sont attribués à Windy.com et les aperçus ouvrent sa fiche. [Documentation Windy](https://api.windy.com/webcams/docs) · [Conditions](https://api.windy.com/webcams/terms)
