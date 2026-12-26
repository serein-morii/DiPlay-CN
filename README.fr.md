# DiPlay CN

[English](README.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [日本語](README.ja.md) · [Français](README.fr.md)

**CarPlay pour les autoradios Android BYD compatibles.** Filaire et sans fil, avec l’interface DiAuto qui vous est familière. Application indépendante : `com.shihab.diplay.cn`.

> **Périmètre de prise en charge BYD :** ces projets sont centrés sur les voitures BYD. Ils peuvent fonctionner sur d’autres marques, mais celles-ci ne sont pas prises en charge, et il n’est pas prévu d’en ajouter la prise en charge ni de corriger les incompatibilités propres à une marque.

[Téléchargement et site web](https://serein-morii.github.io/DiPlay-CN/fr/) · [Version](https://github.com/serein-morii/DiPlay-CN/releases/latest) · [Signaler un problème](https://github.com/serein-morii/DiPlay-CN/issues/new/choose)

![Accueil de DiPlay](site/assets/home.png)

## 0.2.23-cn.1 — préversion publique

Installez l’application sur la **voiture**, pas sur l’iPhone. Aucun jailbreak, dongle, Mac, compte ni serveur d’authentification n’est nécessaire pour l’utiliser. CarPlay de base ne nécessite pas ADB ; les fonctions facultatives du tableau de bord, de la batterie, de la vitesse des roues et de la vidéo à l’arrêt en ont besoin. Votre autoradio doit autoriser l’installation d’APK. L’APK prend en charge Android 7.1 et versions ultérieures (API 25). Les connexions filaire et sans fil de cette version CN restent à tester en voiture. Le sans fil prend en charge le Wi-Fi Direct, le point d’accès existant de la voiture ou Wi-Fi existant / même réseau local. Sous Android 7.1–9, le Wi-Fi Direct utilise un chemin hérité qui dépend du micrologiciel, avec des identifiants de groupe générés et une fréquence demandée non vérifiée ; voir [Wi-Fi Direct sous Android 9](docs/ANDROID9_WIFI_DIRECT.md) (en anglais). Android 10 et versions ultérieures vérifient la fréquence négociée du groupe.

- CarPlay filaire par USB et sans fil, avec authentification locale.
- Navigation HUD BYD avec flèches, distance et noms de rues sur les micrologiciels vérifiés.
- Prise en charge du point d’accès de la voiture, meilleure mise en mémoire tampon de l’audio et diagnostics de réception enregistrés.
- Découverte automatique de l’adresse, solutions de repli Wi-Fi à canal fixe et mémorisation des configurations réussies.
- Taille des icônes et du texte, résolution et fréquence d’images ; appliquer un changement d’affichage reconnecte CarPlay.
- Export local des diagnostics. Les rapports ne sont envoyés que si vous choisissez de les partager.
- Installation séparée à côté de DiAuto. N’exécutez qu’une seule application de projection à la fois.

Ceci n’est **pas un produit certifié Apple**. L’APK embarque une identité d’accessoire expérimentale récupérée dans un micrologiciel public, et non une identité MFi nouvellement attribuée à DiPlay. Une clé privée embarquée est extractible. L’acceptation après les futures mises à jour d’iOS, la fiabilité selon les autoradios et l’adéquation de cette identité à une distribution générale restent non résolues. Cette version invite la communauté à tester ; elle ne garantit pas une compatibilité universelle.

Les versions précédentes ont été testées sur la voiture de développement DiLink 5.1 : le guidage en direct sur le pare-brise et les noms de rues fonctionnent, le point d’accès de la voiture lance désormais CarPlay, et les performances du Wi-Fi Direct sont nettement meilleures. La reprise après sous-alimentation audio est améliorée dans la 0.2.15 ; les coupures restantes nécessitent des rapports de diagnostic récents. Le repli logiciel Opus du microphone de la 0.2.16 a été accepté sur un autoradio BOS Mini A1 (Android 9) avec un iPhone 12 sous iOS 27. La version de test de la carte flottante a été installée sur la voiture de développement DiLink 5.1 ; les retours ont conduit aux corrections du pincement dans la 0.2.9. Les contributions antérieures sur la vitesse des roues et la vidéo ont été testées sur une BYD Tang avec DiLink 5.0 et un iPhone 15 Pro sous iOS 27 ; la navigation à l’estime dans les tunnels à partir de la vitesse des roues reste non vérifiée. Une compatibilité plus large avec les autoradios et iOS n’est pas garantie. Le périmètre de micrologiciel du HUD et les limites de nettoyage sont documentés dans [Navigation BYD](docs/BYD_NAVIGATION.md) (en anglais).

## Nouveautés de la 0.2.23

- CarPlay filaire devrait démarrer bien plus vite là où il attendait la liaison USB de l’iPhone, et deux iPhone qui partagent une voiture ne demandent plus « Se fier à cet accessoire ? » à chaque fois.
- CarPlay sans fil se coupe moins souvent : plus de redémarrage toutes les 50 s environ quand l’écran CarPlay est fermé et que l’iPhone lit de l’audio, plus de redémarrage toutes les 11 à 19 s pendant un itinéraire après un bref blocage, et un basculement vers IPv4 ou IPv6 quand l’autre ne fonctionne pas.
- La musique sans fil garde la vitesse de l’iPhone quand le Wi-Fi perd des paquets, et un microphone d’appel qui échoue ou n’enregistre que du silence est recréé pendant l’appel.
- CarPlay se reconnecte moins souvent quand la taille de sa fenêtre change, le menu rapide ne fige plus l’écran tactile sur les autoradios lents, et avec **Vidéo à l’arrêt** activé, Retour depuis le lecteur vidéo ramène à CarPlay.
- Une nouvelle page **Paramètres → Autorisations**, un écran facultatif du titre en cours (expérimental) pour le tableau de bord, et DiPlay en français, en vietnamien et en portugais du Brésil.
- Nouvelles options, désactivées par défaut : appels via la sortie multimédia, couper ou rétablir la musique Bluetooth de la voiture, vidéo via le réseau de l’iPhone, activation automatique du Bluetooth, choix de l’iPhone à connecter, un mode pour autoradio bas de gamme et des tuiles du panneau latéral avec les valeurs de la voiture. Le mainteneur n’a pas testé cette version en voiture.

Voir les [notes de version 0.2.23](docs/RELEASE-NOTES-0.2.23.md) (en anglais) et la [validation](docs/VALIDATION.md) (en anglais) pour les liens vers les contributions et les tests physiques restants. Les signalements sur les saccades en général, les appels/Siri, le décodeur et les modèles précis ont encore besoin de preuves sur des appareils actuels. Les [notes de la 0.2.22](docs/RELEASE-NOTES-0.2.22.md) (en anglais) restent disponibles comme référence historique.

Si un problème persiste, reproduisez-le sur la **0.2.23-cn.1**, puis utilisez **Paramètres → Diagnostics → Enregistrer un rapport de diagnostic**. Android 10 et versions ultérieures enregistrent normalement dans **Downloads/DiPlay** ; Android 7.1–9 demande l’accès au stockage et enregistre aussi à cet endroit. Si ce n’est pas possible, utilisez **Afficher le rapport** ou **Partager** depuis la confirmation, qui indique le stockage de repli externe ou privé. Relisez le fichier `.txt` et joignez-le à un [ticket existant](https://github.com/serein-morii/DiPlay-CN/issues) correspondant, ou [créez-en un](https://github.com/serein-morii/DiPlay-CN/issues/new/choose). Indiquez le modèle du véhicule et de l’autoradio, le micrologiciel exact et la version d’Android/DiLink, le téléphone et la version d’iOS, le mode de connexion, les paramètres concernés, les étapes et l’heure de la panne. Les rapports ne sont partagés que si vous le choisissez ; ne publiez jamais le mot de passe de votre point d’accès.

## Documentation

[Wi-Fi existant / même réseau local](docs/EXISTING_WIFI.md) (en anglais) garde l’iPhone et l’autoradio
sur un routeur externe. Consultez le guide pour la configuration, les prérequis de compilation et le
résultat de la validation d’une installation propre sur BYD DiLink 4.0 / Android 10.

- [Installation et connexion](docs/INSTALL.fr.md)
- [Compatibilité et dépannage](docs/COMPATIBILITY.md) (en anglais)
- [CarPlay sans fil fluide](docs/SMOOTH_WIRELESS.md) (en anglais)
- [Confidentialité et rapports de diagnostic](docs/PRIVACY.fr.md)
- [Compiler depuis les sources](docs/BUILD.md) (en anglais) — choisissez `mobile` pour l’application DiPlay principale ; `maphost` est un exemple de carte.
- [Validation](docs/VALIDATION.md) (en anglais)
- [Notes de version](CHANGELOG.md) (en anglais)
- [Crédits et licences](docs/THIRD_PARTY_NOTICES.md) (en anglais)

L’application et le site web existent en anglais, arabe, russe, ukrainien, espagnol, chinois simplifié, chinois traditionnel (Taïwan), japonais, italien, coréen, turc et français ; l’application est aussi disponible en vietnamien et en portugais du Brésil. Le chinois traditionnel suit le vocabulaire de Taïwan ; l’application reconnaît aussi Hong Kong/Macao et les sélections explicites Hant sans prétendre proposer de traductions régionales distinctes. Choisissez la langue de l’application dans les Paramètres ; sous Android 13 et versions ultérieures, elle reste synchronisée avec le réglage de langue par application d’Android. Voir le [guide en chinois traditionnel](README.zh-TW.md) pour l’installation, les paramètres, le dépannage, la confidentialité et les instructions de compilation.

## Sources et crédits

Basé sur [xcertplay](https://github.com/shilapi/xcertplay), GPL-3.0. L’interface d’accueil et de paramètres ainsi que le site web adaptent [DiAuto](https://github.com/shihabal3amri/DiAuto), AGPL-3.0 ; cette licence est incluse dans `docs/licenses`. Conservez ces mentions lors de la distribution de modifications. CarPlay et son icône appartiennent à Apple Inc. ; aucune affiliation ni aucun soutien d’Apple ou de BYD n’est suggéré.

Ce dépôt part d’un instantané propre des sources publiques. Les recherches locales et les rapports des testeurs en sont exclus. Les sources complètes correspondant à l’APK sont fournies avec chaque version ; les ressources d’identité d’exécution expérimentales sont décrites séparément dans les instructions de compilation et les mentions légales.

## Empaquetage local d’une version

L’APK de version contient volontairement l’identité d’accessoire expérimentale. La clé de signature Android de CN est publique pour préserver la compatibilité des mises à jour. Sa signature ne garantit pas la provenance de l’APK. Consultez [SECURITY.md](SECURITY.md). Les tests génèrent des identités synthétiques à l’exécution. Les compilations depuis les sources ou la CI omettent par défaut les ressources d’identité d’exécution. Les compilations de version locales sélectionnent explicitement un dossier de ressources externe. Publier l’APK rend son identité embarquée extractible ; compiler en local ne préserve pas la confidentialité de cette identité.
