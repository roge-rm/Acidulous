# La grille du morceau
La grille sert d’arrangeur ou de lanceur de clips. Passez de l’un à l’autre
avec le bouton du coin supérieur gauche de la grille.

## En arrangeur

C’est le mode par défaut. Le morceau joue scène par scène, de gauche à droite.
Chaque scène joue tous ses clips, se répète autant de fois que l’indique son
en-tête, puis la scène suivante commence.

- Touchez l’en-tête d’une scène pour commencer là. Avec **⟳**, cette scène se
  répète, et avec **⇥ fin**, le morceau joue à partir d’elle jusqu’à la fin et
  s’arrête.
- Maintenez l’en-tête d’une scène pour son menu : réglages, renommer, insérer une scène
  après, dupliquer, supprimer et déplacer à gauche ou à droite (pas aux bouts).
- Touchez le bouton de boucle à gauche de la barre du bas pour boucler tout le
  morceau ou seulement la scène en cours. Maintenez-le pour choisir **⟳** pour
  boucler sans fin ou **⇥ fin** pour jouer une fois jusqu’au bout et arrêter.
- Après un arrêt, jouer reprend au début du morceau.
- L’affichage au-dessus de la barre du bas montre la scène qui joue, à quelle
  répétition elle en est (**×1/2** est la première de deux) et la mesure et le
  temps. Le temps à sa droite montre où vous êtes dans le morceau et sa durée.
  Touchez-le pour voir plutôt le temps qui reste, ou le temps depuis que vous
  avez appuyé sur jouer, et touchez encore pour revenir.
- Si quelque chose continue de sonner, maintenez jouer pour couper chaque note,
  écho et queue. **Ctrl+.** ou **Alt+P** au clavier et **Panique** dans À propos, à la fin de l’aide, font la même chose.
- La lecture s’arrête d’elle-même quand un appel entre, qu’une autre appli se
  met à jouer ou qu’on débranche les écouteurs.
- Si Acidulous se ferme sans prévenir, il le dit à la prochaine ouverture et
  offre de partager un rapport. Les rapports restent sur le téléphone sauf si
  vous en partagez un, et le dernier est aussi dans À propos.

### Le tempo d’une scène

Dans les réglages d’une scène, **tempo** peut suivre le morceau ou être propre
à la scène, soit en sautant au début de la scène, soit en glissant sur sa
première mesure. Son bpm et le **vers** de la rampe se tapent ou se changent par pas comme le tempo du morceau.

**Rampe à la fin** amène le tempo au bpm réglé par **vers** sur les dernières
mesures réglées par **sur**, pour ralentir vers la scène suivante ou accélérer
sur toute une scène. Ça se fait au dernier passage de la scène, et la scène
suivante commence à son propre tempo. Une scène avec une rampe montre ↘ ou ↗
dans son en-tête, et un export MIDI l’écrit comme un changement de tempo à
chaque temps.

## Les pistes

Maintenez le nom d’une piste pour son menu : changer de machine, réglages,
renommer, figer, dupliquer et supprimer. Touchez le nom, ou choisissez
**Réglages…**, pour les réglages de la piste :

- **nom** et **couleur**. Sinon, la couleur d’une piste vient de sa place.
- **transposer** - déplace chaque note vers le haut ou le bas pendant qu’elle
  joue, celles du clip comme celles de vos doigts. Le clip garde ce qui est
  écrit, donc revenir à 0 remet la partie comme avant. Pas sur les boîtes à
  rythmes.
- **accordage** - celui du morceau, ou celui de la piste. Voir
  [Accordages](05-effects-and-mixing.md).
- **vélocité** - **telle que jouée**, ou toutes les notes à une même vélocité.
- **swing** - celui du morceau, ou une quantité propre à la piste.
- **sortie midi** et **canal** - **non**, **les deux** (la machine et le
  matériel) ou **seule** (le matériel seulement).
- **sortie** - la sortie principale ou un des groupes du mixage. Sur la tranche du mixage, c’est un menu.

La sortie est aussi sur la tranche de mixage de la piste, où une étiquette **midi** montre le canal quand la sortie MIDI est active.

## En lanceur

Touchez le bouton du coin et la grille devient un lanceur de clips, où chaque
piste joue son propre clip, de n’importe quelle scène.

- Touchez un clip pour le lancer. Il part sur la prochaine ligne de temps pour
  tomber en mesure.
- Le bouton **q :** règle ce qu’il attend. **fin** attend que le clip qui joue
  termine sa boucle, et les autres attendent un nombre de mesures.
- Touchez l’en-tête d’une scène pour passer à cette scène. Ses clips partent
  et toutes les autres pistes s’arrêtent, sur la même ligne. Un clip qui joue
  déjà continue.
- Touchez un clip qui joue pour l’arrêter à la fin de sa boucle. Touchez
  arrêter deux fois pour tout arrêter.
- Chaque piste garde sa propre position, et arrêter les laisse où elles sont.
  L’affichage au-dessus de la barre du bas montre où en est chacune, et à
  droite le temps depuis que vous avez appuyé sur jouer.

### Boucler

Dans le lanceur, une case vide est un looper.

- Touchez une case vide. Elle devient un clip, part sur la prochaine ligne et
  enregistre ce que vous jouez. Son bord pulse en rouge pendant
  l’enregistrement.
- Touchez-la encore pour fermer la boucle sur la barre de mesure la plus
  proche. Sinon, elle se ferme d’elle-même à 16 mesures.
- Une fois fermée, elle continue d’enregistrer par-dessus elle-même à chaque
  tour, avec un bord rouge fixe. Touchez pour arrêter d’y ajouter, et touchez
  encore pour en ajouter.
- Pour que les boucles se ferment à une longueur fixe, choisissez-en une sous
  **durée des boucles enregistrées** dans la fenêtre **q :**.

Le résultat est un clip normal. Touchez-le deux fois pour le modifier.

### Deux morceaux

Mettez un morceau en suivant avec **Morceau suivant…** dans **fichier**, ou
**+ suivant** après la dernière scène, et la grille le montre avec un
séparateur entre les deux morceaux, en arrangeur comme en lanceur. Écran en
hauteur, les deux morceaux sont l’un au-dessus de l’autre et chacun défile
seul; en largeur, ils sont côte à côte. **disposition** sous **deux morceaux** dans les
réglages choisit une seule façon, et la même carte règle ce que devient
l’ancien morceau après un changement.

Comme les platines d’une table de mixage DJ, il y a deux places, A (en haut ou
à gauche) et B (en bas ou à droite), et un morceau garde sa place jusqu’à ce
qu’il soit retiré. Quand un morceau passe au suivant, rien ne bouge : le
titre, le tempo et la ligne allumée passent au nouveau morceau là où il est.
Le morceau suivant va dans la place libre, alors les morceaux alternent.
Quand un morceau est retiré, sa place reste en bande fine
**+ morceau suivant** pendant 4 mesures, puis se ferme et l’autre morceau
remplit l’écran. Dès lors il est A, alors le prochain morceau mis en suivant
arrive en dessous ou à sa droite. Dans une liste, le morceau suivant se charge
directement à la place libérée.

- Chaque morceau a ses noms de pistes, ses en-têtes de scènes et ses clips.
  En lanceur, ils se lancent sur leur propre morceau, et un en-tête de scène
  n’arrête que les autres pistes de son morceau.
- En arrangeur, touchez un en-tête de scène du deuxième morceau pour passer à
  lui à partir de là. Le morceau ouvert finit la scène qu’il joue et le
  deuxième arrive à la scène touchée, direct, après un blanc ou en
  chevauchement selon **Enchaînement…**, à son propre tempo tout de suite.
  Avec un glissement choisi là, **tempo depuis une scène touchée** peut
  glisser jusqu’à lui à la place. Touchez la scène encore avant la fin du
  morceau ouvert pour annuler, ou une autre de ses scènes pour partir de là.
- Lancer quoi que ce soit sur le deuxième morceau le démarre en mesure avec
  le premier, sans arrêter le morceau ouvert.
- **q :** est le même pour les deux, alors leurs lancements tombent sur la
  même ligne. Stop arrête les deux.
- Le séparateur montre le nom, le tempo et la tonalité du deuxième morceau.
  Touchez-le pour **Passer le tempo**, qui donne le tempo au deuxième
  morceau, **Sauver les changements**, **Retirer** et **Enregistrer le set**.
  À la verticale, la bande entre les morceaux nomme le morceau en dessous,
  qui peut être le morceau ouvert.
- Le morceau touché en dernier a une ligne de son côté du séparateur.
  Annuler, sauver, renommer, les fenêtres de piste, de scène et de clip,
  figer, boucler, armer une bande, enregistrer, exporter et le MIDI par canal
  agissent sur ce morceau. L’éditeur de clip est celui du morceau ouvert.
- Pour figer ou exporter un morceau, l’autre doit être arrêté.
- Quand les deux jouent, le vumètre principal montre la sortie des deux, après
  le crossfader.
- Le crossfader, dans la ligne d’état du bas, mélange les deux, A à gauche et
  B à droite, chaque bout portant le nom du morceau à cette place. Un
  enchaînement ne le bouge pas. Glissez sa poignée, et touchez-la deux fois pour la
  centrer. Au milieu, les deux sont à plein niveau. Il est aussi dans le
  mixage, avec un fader par morceau, et sur **direct**, et on peut l’affecter
  à un contrôleur MIDI. Quand un morceau est retiré et que l’autre prend la
  place A, un fader affecté ne fait rien tant que vous ne l’avez pas passé
  là où est le crossfader, pour que le niveau ne saute pas. Quand il ne
  reste qu’un morceau, le crossfader reste tant qu’il baisse ce morceau, et
  disparaît quand vous le ramenez au centre ou au-delà.
- **Lâcher** dans le menu du séparateur termine l’un ou l’autre morceau :
  choisissez **À la prochaine ligne** ou **À la fin de la boucle**. Ses clips
  s’arrêtent là, leurs queues résonnent et il est retiré, avec la question de
  sauver s’il a changé. Si vous lâchez le morceau ouvert, l’autre devient le
  morceau ouvert, avec le tempo et le métronome, et le son ne saute pas. Un
  morceau mis en suivant entre-temps se charge à sa place une fois l’autre parti.

### Les listes

Une liste est une suite de morceaux à jouer l’un dans l’autre. Ouvrez
**Listes…** dans **fichier**, puis **Nouvelle**, et ajoutez des morceaux avec
**+ morceau**.

- Chaque morceau après le premier dit comment il arrive : direct, après un
  blanc ou en chevauchement, comment le tempo passe au sien, et une
  transposition pour ses pistes (les batteries restent comme elles sont).
  Touchez cette ligne pour la changer.
- **↑** et **↓** déplacent un morceau, **✕** le retire de la liste. Les
  morceaux ne sont pas copiés : un morceau renommé l’est aussi dans vos
  listes, et un morceau supprimé est marqué introuvable et sauté quand vient
  son tour.
- **Jouer la liste** ouvre le premier morceau et met le deuxième en suivant.
  Chaque fois qu’un morceau prend le relais, le suivant se met en suivant.
  L’étiquette en haut affiche **3/9 suivant :** et le nom du morceau suivant.
- Pendant qu’elle joue, vous pouvez changer tout ce qui vient après le
  morceau ouvert. Le morceau ouvert est en surbrillance et ceux déjà joués
  sont estompés.
- Si vous mettez un autre morceau en suivant à la main, on vous demande s’il
  prend la place du prochain morceau de la liste (**Sauter**) ou s’il passe
  avant lui (**Jouer … après**).
- **Arrêter la liste**, dans la liste ou dans le menu de l’étiquette, quitte
  la liste. Ouvrir un autre morceau aussi. Ce qui est en suivant y reste.

## Le zoom

Glissez à deux doigts pour vous déplacer dans la grille et pincez pour
agrandir ou réduire les cases. Un doigt ouvre et lance toujours les clips.

Sur une tablette ou une grande fenêtre, les cases grandissent pour remplir
l’écran, jusqu’à trois fois leur taille, tant que vous ne pincez pas.

## Les réglages d’un clip

Maintenez un clip pour ses réglages : sa longueur en mesures, muet et la
grille sur laquelle il s’aligne.

**Copier, couper, coller et vider** sont en haut. Vous pouvez maintenir
n’importe quelle case pour les avoir, même une vide, pour coller un clip dans
une autre scène ou piste. Coller demande d’abord s’il y a un clip là.
Vider et couper ne demandent pas : vider l’indique sous l’en-tête avec un
annuler, et la flèche d’annulation de l’écran du morceau reprend l’un ou l’autre.

Une copie a les notes, l’automatisation et les réglages, longueur comprise.
Elle n’a pas l’audio figé, donc un clip collé joue sa machine jusqu’à ce que
vous le figiez de nouveau. Les enregistrements d’une piste audio suivent, eux.

## Ce qu’une case montre

Le nombre de mesures est dans le coin, avec **1** pour un clip joué une fois et
**M** pour un clip muet. Une case d’une piste audio montre sa forme d’onde et
combien de ses quatre couloirs ont un enregistrement. Elle devient **ambre**
si l’un d’eux a été enregistré à un autre tempo que celui de la scène.

## Figer

Figer rend un clip en audio et joue cet audio au lieu de la machine, ce qui
libère du processeur pour le reste. Vous pouvez figer un clip, une scène
entière ou une piste entière à partir des menus.

Les effets d’insertion de la piste sont figés aussi, donc un clip figé ne
coûte presque rien à jouer. Le mixage fonctionne toujours : fader, panoramique,
envois et muet.

La queue (réverbération, délai, relâchement long) est rendue aussi, jusqu’à
huit secondes, et elle résonne sur la boucle suivante et après l’arrêt du clip
comme le ferait la machine en direct.

Si une scène fait une rampe vers un nouveau tempo, ses clips figés sont étirés
dans le temps le long de la rampe sans changer de hauteur.

La transposition d’une liste déplace aussi les clips figés, jusqu’à une octave
vers le haut ou le bas, sans changer leur rythme. Au-delà d’une octave, le clip
joue sa machine.

Changer la machine, un des effets, le tempo ou les notes et couloirs du clip
rend un figé périmé : le clip reçoit une marque et joue sa machine. Défigez-le
ou figez-le de nouveau, ou annulez la modification et le figé rejoue.

## Quand le téléphone ne suit pas

Si le moteur commence à prendre du retard, les pistes qui coûtent le plus
s’allument en rouge, tout comme l’indicateur de charge dans l’en-tête. Rien ne
s’arrête.

Une piste ne s’allume que si le moteur est en retard et que cette piste pèse
lourd dans la charge. La figer règle d’habitude le problème.
