<p align="center"><img src="src/main/resources/icon.png" width="96" alt=""></p>

# Younesh (Java)

Version Java de [Younesh](https://github.com/jonasmelheb/younesh), avec la même apparence : un terminal qui range les discussions dans une barre latérale, en dossiers colorés. Un seul fichier `.jar`, qui tourne partout où Java 17+ est installé (Windows, macOS, Linux).

![Younesh](docs/screenshot.png)

## Lancer

1. Télécharger `Younesh-x.y.z.jar` depuis les [Releases](https://github.com/jonasmelheb/younesh-java/releases).
2. `java -jar Younesh-x.y.z.jar` (ou double-clic si les `.jar` sont associés à Java).

Vérifier la version de Java : `java -version` (17 ou plus).

Si l'affichage d'un terminal est bizarre, lance Younesh avec la variable `YOUNESH_PTY_LOG=1` : ce que reçoit chaque terminal est copié dans `%APPDATA%\younesh-java\pty-<nom>.log`. Les collages envoyés au programme sont notés dans `pty-<nom>.collages.log`, sans le texte collé : une ligne par envoi, par exemple `[début] 11 caractères [fin]`.

Younesh se met ensuite à jour tout seul : il télécharge la nouvelle version et remplace son `.jar` à la fermeture (case à décocher dans les Réglages). S'il n'y arrive pas, il signale la nouvelle version.

## Ce qu'il y a dedans

- **Discussions dans la barre latérale**, rangées en **dossiers colorés** (palette ou couleur personnalisée), repliables, avec glisser-déposer pour déplacer et réordonner. Un dossier coloré teinte en pâle tout ce qu'il contient.
- **Trois boutons en haut de la barre latérale**, de même largeur : « ✳ Claude », « ›_ Terminal » et « ⧉ Sandbox ». Quand la barre est étroite, ils ne gardent que leur logo, et le nom passe dans la bulle d'aide.
- **Terminal rapide** : le bouton ›_ Terminal ouvre tout de suite un terminal dans le dossier personnel avec le shell par défaut (Ctrl+Maj+Q).
- ▶ sur un dossier lance toutes ses discussions ; « Tout arrêter » les arrête.
- **Jusqu'à 4 discussions dans la même page** : clic droit sur une discussion → « ◫ Ouvrir à côté » ajoute un panneau (à 4, elle remplace le panneau actif). Deux panneaux côte à côte, trois avec un grand à gauche et deux empilés à droite, quatre en grille 2 × 2. Les séparateurs se déplacent à la souris ; chaque panneau a son en-tête avec le nom et un × pour le fermer. Le panneau actif a un liseré, les autres sont légèrement atténués ; un clic dans un panneau le rend actif, et un clic dans la barre latérale remplace le panneau actif. Chaque panneau reste un terminal complet (liens, copie, souris dans Claude Code). La disposition revient au redémarrage.
- **Shells détectés** : PowerShell 7, Windows PowerShell, Invite de commandes, Git Bash, WSL (zsh/bash sur macOS). Vrai pseudo-terminal (ConPTY sous Windows) grâce à pty4j.
- **Sessions Claude Code** : le bouton ✳ Claude ouvre la fenêtre « Nouvelle discussion » avec Claude Code présélectionné (Terminal reste au choix) et lance `claude` dans le répertoire choisi ; la conversation reprend au prochain lancement, même après `/clear`, `/resume` ou un Claude relancé à la main : un hook SessionStart, passé par `--settings` sans toucher aux réglages de Claude, note son dernier id. Un `claude` tapé dans un terminal de Younesh (PowerShell, cmd, zsh, bash) reçoit le même hook, et si Claude y tournait quand Younesh s'est fermé, il y est relancé sur sa conversation.
- **Claude attend** : la discussion passe en orange quand Claude se tait après avoir répondu (et sur la cloche du terminal). La notification Windows s'active dans les Réglages.
- `/rename` dans Claude Code renomme la discussion.
- **Sandbox sbx** : le bouton ⧉ Sandbox crée une sandbox pour un projet en cochant ce qu'il faut y installer ; le bouton cube, à côté de la recherche, sert aussi à **ouvrir une sandbox existante** (liste tirée de `sbx ls`, même celles créées dans un autre terminal), préparer le poste et configurer sbx. Clic droit sur une sandbox : rouvrir Claude, installer, supprimer, et **« Réseau et commandes sbx… »** (aussi par le bouton « ⧉ Commandes sbx » de la barre du haut et la palette) : les règles réseau de la sandbox, séparées entre « Cette sandbox » et « Toutes les sandboxes », avec « Retirer » pour celles ajoutées à la main ; autoriser ou bloquer des adresses (pour cette sandbox ou pour toutes, avec méthodes HTTP, chemin et protocole en option) ; publier et retirer des ports ; définir un secret pour la sandbox (la commande s'ouvre dans un terminal, où sbx demande la valeur : Younesh ne la voit pas) ; voir les détails (`sbx inspect`) et arrêter la sandbox. Ces commandes partent sans shell, avec des champs vérifiés, et la réponse de sbx s'affiche telle quelle. Comme la version Electron, la configuration est en trois couches (`cli`, `setup`, `installs`) ; sous Windows, « Préparer le poste » commence par les trois étapes sans lesquelles sbx ne marche pas (plateforme d'hyperviseur, winget, sbx), chacune ouverte dans un PowerShell administrateur après la confirmation de Windows. La configuration reste sur le PC et s'importe ou s'exporte en JSON (bouton cube → Configurer sbx). Variables : `{projet}`, `{dossier}`, `{script}`, et `{secret:NOM}`, demandé au lancement et jamais enregistré : Younesh le donne au shell comme variable d'environnement, la commande tapée ne contient que son nom (`$env:NOM`, `"%NOM%"` ou `"$NOM"`), la variable est effacée après la commande (en PowerShell même après Ctrl+C), le shell d'aide repart à neuf avant l'étape suivante, et la discussion « Préparation du poste (sbx) » n'est pas gardée d'une session à l'autre. Un secret placé dans un texte entre apostrophes ('…'), où le shell ne remplacerait pas la variable, est refusé avec un message.
- **SSH et tunnels** (à activer dans les Réglages), comme la version Electron : le bouton serveur ajoute des connexions SSH dans la barre latérale ou les importe depuis `~/.ssh/config`. Younesh lance le client OpenSSH livré avec Windows : clés, agent SSH et `known_hosts` marchent comme d'habitude. Les **tunnels** (local `-L`, distant `-R`, proxy SOCKS `-D`) tournent en arrière-plan, chacun avec son interrupteur. Quand ssh demande un mot de passe, une phrase de passe ou de confirmer un nouveau serveur, Younesh pose la question dans une petite fenêtre. Un tunnel qui coupe se relance tout seul, et un tunnel peut s'ouvrir au démarrage. Aucun mot de passe n'est enregistré.
- **Liens** : les adresses web dans le terminal, et les liens OSC 8 (texte qui cache une adresse, comme en écrit Claude Code), sont en bleu souligné ; un clic les ouvre directement dans le navigateur, sans fenêtre de confirmation. Le texte qui suit un lien OSC 8 n'est plus souligné.
- **Sélection dans Claude** : Claude Code reçoit les clics, le glisser et la molette ; sa propre sélection marche, copy on select compris, et Ctrl+C sur sa sélection copie. Maj + glisser sélectionne côté terminal, puis Ctrl+C copie ; sans sélection, Ctrl+C interrompt.
- **Presse-papiers rempli par un programme** (OSC 52, ce que fait Claude Code, aussi dans une sandbox ou par SSH) : le texte va dans le presse-papiers de Windows. Younesh ne renvoie jamais le presse-papiers à un programme qui le demande, et `YOUNESH_PTY_LOG` ne note pas ce qui est copié.
- **Branche git** sous le nom de chaque discussion, lue directement dans `.git`. Le chemin est dans la barre du haut.
- **Palette rapide** (Ctrl+Shift+P), recherche dans la barre latérale (sans accents).
- **Thèmes** Sombre, Minuit, Graphite, Clair ; police, taille, historique, shell et répertoire par défaut.
- Points d'état : vert = en cours, bleu = nouvelle sortie, rouge = terminé, gris = pas démarré.
- **Contenu des terminaux retrouvé** au redémarrage (shells et SSH, à décocher dans les Réglages).
- **Fenêtres** : une fenêtre plus haute que l'écran défile au milieu ; le titre et les boutons restent visibles.
- Tout est enregistré dans `%APPDATA%\younesh-java\younesh.json` (`~/.younesh-java` ailleurs).

Pas encore porté depuis la version Electron : recherche dans le terminal (Ctrl+Maj+F), import/export, thème automatique et style du curseur, taille du texte au clavier, fichier déposé dans le terminal, notifications OSC 9/777/99, effet Mica.

## Raccourcis

| Action | Touches |
| --- | --- |
| Palette rapide | Ctrl+Shift+P |
| Nouvelle discussion | Ctrl+Shift+T |
| Nouvelle session Claude | Ctrl+Shift+N |
| Terminal dans le dossier personnel | Ctrl+Shift+Q |
| Nouveau dossier | Ctrl+Shift+D |
| Discussion suivante / précédente | Ctrl+Tab / Ctrl+Shift+Tab, ou Ctrl+PgDn / Ctrl+PgUp |
| Ouvrir à côté la dernière discussion / revenir à une seule | Ctrl+Shift+E |
| Panneau suivant / précédent (sans panneau : discussion suivante / précédente) | Ctrl+Shift+PgDn / Ctrl+Shift+PgUp |
| Fermer la discussion | Ctrl+Shift+W |
| Renommer | F2 |
| Aller à la discussion qui attend | Ctrl+Shift+U |
| Afficher / masquer la barre latérale | Ctrl+Shift+B |
| Copier / coller | Ctrl+C (avec une sélection) ou Ctrl+Maj+C / Ctrl+V |
| Nouvelle ligne dans Claude (même lancé à la main dans un shell) | Shift+Entrée |

Clic droit sur une discussion ou un dossier pour toutes les options, double-clic pour renommer, clic molette pour fermer.

## Développement

```bash
mvn package                 # construit target/Younesh.jar
java -jar target/Younesh.jar
```

Chaque tag `v*` construit le jar sur GitHub Actions et le publie dans une Release ([workflow](.github/workflows/build.yml)). La note de la Release reprend le message du commit taggé : son titre, puis son texte, à écrire pour les utilisateurs.

Construit avec Swing, [FlatLaf](https://www.formdev.com/flatlaf/), [JediTerm](https://github.com/JetBrains/jediterm) et [pty4j](https://github.com/JetBrains/pty4j).

## Licence

[MIT](LICENSE)

---

<p align="right"><em>Made by Y</em></p>
