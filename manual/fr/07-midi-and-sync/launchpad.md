# Launchpad Pro
> Le Novation Launchpad Pro [MK3] comme contrôleur : les notes, la grille du morceau, les pas, le mixage, les accords et les effets de jeu.

Branchez un Launchpad Pro [MK3] en USB et Acidulous prend en charge tous les
pads et boutons, allumés aux couleurs de vos pistes. **launchpad** dans l’onglet
appareils de la fenêtre MIDI le rend, et fermer l’appli aussi.

![Le Launchpad Pro sur Note](../../images/launchpad-note.png)

![Le Launchpad Pro sur Session](../../images/launchpad-session.png)

Les boutons du haut choisissent ce qu’est la grille :

- **Note** - un clavier de piano comme celui à l’écran, avec les touches
  blanches sur une rangée et les noires sur la rangée du dessus, quatre octaves
  vers le haut de la grille. Les notes de la gamme (celle de la piste, ou la
  tonalité du morceau) sont allumées de la couleur de la piste, la tonique plus
  brillante, et les autres sont pâles mais jouent quand même. Quand la piste a
  son propre modificateur **Scale** actif, seules les notes de la gamme sont
  là, une octave par rangée à partir de la tonique, ce qui donne huit octaves.
  Sur une boîte à rythmes, ce sont les pads de la machine, placés comme à
  l’écran. Haut et bas changent l’octave.
- **Session** - la grille du morceau, placée comme à l’écran avec les pistes
  vers le bas et les scènes de gauche à droite. Un clip pulse pendant qu’il
  joue et clignote pendant qu’il attend. Touchez un clip pour le lancer en mode
  clip, ou pour jouer à partir de cette scène en mode morceau.
- **Sequencer** - le clip de la piste ouverte dans la scène courante, huit pas
  à la fois. Touchez un pad pour ajouter ou enlever une note. Gauche et droite
  avancent d’un pas à la fois, et haut et bas parcourent les notes. Les rangées
  d’une boîte à rythmes descendent à partir de la grosse caisse, comme sa
  grille à l’écran.
- **Custom** - le mixage, placé comme la grille du morceau, avec une rangée par
  piste et son volume de gauche à droite. **Volume**, **Pan** et **Sends** sur
  la rangée du bas choisissent ce que sont les curseurs, et **Device** fait des
  rangées les huit premiers boutons de la machine jouée.
- **Chord** - des accords dans la tonalité, une colonne par note de la gamme et
  une rangée par sorte d’accord.
- **Projects** - les effets de performance : répétition et gate en haut,
  inversion, arrêt de bande, la montée, les trois coupures et un pad XY.
  Maintenez pour jouer.

Les boutons du pourtour fonctionnent sur toutes les pages :

- **Play** et **Record** font ce qu’ils disent. **Shift** et **Play** arrête
  tout.
- **Shift** et **Clear** annule, et **Shift** et **Duplicate** rétablit.
- Maintenez **Clear** et touchez un clip pour le vider. Maintenez **Duplicate**
  et touchez un clip pour le copier dans la scène suivante si elle est vide, ou
  touchez un bouton de scène pour dupliquer la scène.
- Les boutons à droite sont les pistes, de haut en bas comme les rangées de la
  grille. Touchez-en un pour choisir la piste que joue le Launchpad. Maintenez
  **Mute** ou **Solo** et touchez-en un pour la rendre muette ou la mettre en
  solo.
- La rangée sous la grille, ce sont les scènes, de gauche à droite. Touchez-en
  une pour la jouer, comme quand vous touchez l’en-tête d’une scène.
- Sur **Session** et **Custom**, haut et bas parcourent les pistes et gauche et
  droite les scènes, une à la fois. Sur les autres pages, maintenez **Shift**
  pour faire de même. Une flèche est allumée quand il y a plus de ce côté.
- **Quantise** quantifie le clip ouvert selon le dernier réglage de la fenêtre
  de quantification.
- **Stop Clip** arrête les clips, ou le morceau.

## Deux morceaux

Avec un deuxième morceau chargé en mode clips (voir
[Deux morceaux](../02-the-song-grid.md)), **Session** le montre
comme la grille : les scènes du morceau ouvert, une colonne de séparation grise,
puis les scènes du deuxième morceau, et droite continue au-delà du séparateur.
Une rangée, c’est cette piste dans les deux morceaux. Les boutons de scène du
deuxième morceau sont violets, pour savoir à qui est un pad quand le séparateur
n’est plus visible.

Un pad lance le clip dans son propre morceau, et un bouton de scène joue la
scène dans son propre morceau seulement. Le dernier morceau touché prend le
focus, comme à l’écran, et les boutons de droite sont ses pistes. Quand le
focus passe à un morceau dont aucune scène n’est en vue, depuis l’écran ou
quand un deuxième morceau arrive, **Session** se déplace vers lui.

**Fixed Length** saute au bloc de l’autre morceau, à la même scène s’il en a une,
et y déplace le focus. Appuyez de nouveau pour revenir. Il est allumé de la
couleur du morceau où il mène, et éteint avec un seul morceau.

Le Launchpad n’a pas de curseur libre pour le crossfader. Assignez-le depuis un
autre contrôleur (voir [Affecter un contrôleur](../07-midi-and-sync.md)).

Ses pads envoient la vélocité et la pression, et les deux sont enregistrées
comme pour n’importe quel clavier.

Réglez **pages launchpad** dans l’onglet appareils sur **notes seules** pour le
garder sur **Note**, et jouer en direct pendant que vous changez de scène et de
clip à l’écran. Les autres boutons de page ne font alors rien.
