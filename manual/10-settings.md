# Settings
<!-- desktop: On a Mac, **Settings…** and **About…** are in the Acidulous menu too, and **Cmd+,** opens Settings. The **Edit** menu has undo, redo and the note copy and paste, and **Window** has minimise, zoom and full screen. -->

## display

- **theme** - dark, light, high contrast or follow the phone. High contrast is
  white on black, with brighter colours and outlines round every control.
- **language** - the app's language, chosen from a list: the phone's own,
  English, or French as written in Canada or in France (the same words; France
  puts a narrow space before ; ! and ?). Not in a browser, which uses its own.
- **size** - makes everything bigger, in four steps.
- **second screen size** - the same for the second screen. Only there while the device has a second screen.
<!-- desktop: - **screen scale** - how big the whole window is drawn. **system** takes the computer's own setting. -->
- **stay awake** - on keeps the screen on while the song plays.
- **second screen** - on by default. Only there while the device has a second screen. See below.
- **updates** - on looks for a new version once a day, by asking GitHub for the
  latest release, and shows a line at the top of the song screen when there is
  one. GitHub sees the app's version and your internet address, as with any web
  page. Not there when F-Droid installed the app, since F-Droid tells you
  itself, or in the browser.
- **crossfader** - **shown on** picks where the crossfader goes while a second screen is open: the main screen's status line, a strip along the bottom of every page of the second screen, or both. Only there while a second screen is open; without one it's in the status line. **auto-hide** on shows it only while two songs play, a change is queued or running, the one song left is turned down, or for 3 seconds after a controller moves it. Off by default.
- **two songs** - **layout** is how a second song sits beside the open one: auto, side by side or stacked. Auto stacks them with the screen upright. **unload the old song** is when the old song goes after a change: when it ends, by hand from the divider's menu, or 4 to 32 bars after it ends. Kept, it's silent with its clips stopped and comes back only from a scene you tap or a clip you launch, never at the open song's end, and a song you queue takes its place. **playing song in place A** on moves the playing song to place A once the old one stops sounding, with the crossfader turned round so nothing sounds different. **focus to the new song** is when undo, keys and the windows move to the new song: when it starts, when the old one stops, or when you touch it. While the old song plays out you can still edit it, record into it, or unload it now from the divider's menu. **last song's end** is what the open song does at its end with nothing queued, in a set or after a change: as its repeat button says, stop, loop its last scene, or switch to the launcher in the last beat of its last scene, so that scene's clips play on. A scene you loop by hand stays looped. Each one's first choice is the default.
- **keyboard** - **keys…** opens the list of shortcuts, where you can change
  them and choose how letters play notes. See [A keyboard](11-keyboard.md).

## audio

<!-- desktop: - **output** - which output to play through, or the system default. On Windows an interface's own driver is listed too, marked **low latency**. It's the quickest way to the interface, and while it plays the recorder's inputs are that interface's inputs, two at a time. -->
- **buffer** - tight, balanced or safe. Tight has the lowest latency but may
  crackle on a slower phone, and safe gives the phone more time. If the sound
  still breaks up, the buffer grows by itself, then comes back down to the
  smallest size the device can hold, and remembers it for next time.
- **voices** - how many notes a track can hold at once. The oldest note is
  dropped first.
- **cores** - how many cores the tracks are made on at once. **auto** uses all
  of the phone's fast cores but one, which it leaves for the screen. **1** makes
  every track on the same core. A light song stays on one core either way.
- **quality** - what to give up when the phone can't keep up. **lean**:
  - runs the **amp** and **distortion** without oversampling (about half the
    amp's cost)
  - halves the **reverb**'s size (about half its cost)
  - halves the partials in **Resonance** patches that use more than twelve
  - halves **Trinity**'s unison stacks (never below two), and lets at most six
    released notes ring at once, fading older tails out quickly. Held notes
    aren't affected
  - halves the number of grains in **Pollen**

  **auto** switches to lean by itself when the phone is struggling. Notes you're
  holding keep the quality they started with, and only tails you've already let
  go of can be cut short.

  Exports and freezing always use full quality.

## record

- **sound** - opens the recording window on **record** or **library**. See
  Recording and samples.
- **depth** - the bit depth for recordings and exports.
- **count-in** - bars of clicks before recording starts.
- **quantise** - moves what you play onto the clip's grid. **off** leaves notes
  exactly where you played them, and **amount** moves them only part of the
  way.
- **take** - **add** puts what you play in with the notes already there.
  **replace** takes out the notes the playhead passes from your first note on,
  so what's left is what you played. Either way the take is one step of undo.
- **start** - **on play** records from when you press play. **first note** waits:
  arm, then play a note and the song starts with it, with no count-in.
- **passes** - **loop** keeps recording round and round until you stop it.
  **once** stops recording after one pass of the clip and leaves it playing.

## songs

What a new song starts with: tempo, time signature, the first track's machine,
and whether it starts with a scale set. Pick **None** for the machine and a new
song starts with no tracks at all.

### files folder

Songs, set lists, patches, samples and recordings are kept in one folder. By
default it's the app's own, which other apps can't see. On Linux that's
`~/.local/share/acidulous`, on Windows `%APPDATA%\Acidulous\data`, on a Mac
`~/Library/Application Support/Acidulous/data`.

**change…** picks another folder, so the files can sit in a synced folder
(Syncthing, Dropbox, a NAS) or on a card. **default** goes back to the app's
own. On Android the first **change…** opens the system screen for all files
access, where you turn it on for Acidulous and come back. Folders on a cloud
service that isn't a real folder on the device can't be used.

If the new folder has none of the app's files, yours are moved there from the app's own folder, or copied from a folder you chose, which other devices may share and which is never emptied. If it
already has some, you choose **copy mine in**, which copies yours over (a file
with the same name and different contents is kept as a second copy, and your
songs, sets and patches follow it) or **use what's there**, which leaves yours
in the old folder. The song you have open stays open.

To share between devices, point each one at the same synced folder. The open
song, the queue and the running set are kept on each device and don't sync. If
you open the same song on two devices, the last one to save wins. If the folder
isn't there when the app starts, it uses its own folder for that run and says
so.

## second screen

On a device with a second built-in screen, like the Retroid Pocket Duo, the app opens on both. The top screen is the app as usual, and the bottom one follows it. Turn **second screen** off in Settings to use the top one alone.

With an editor or a track on top, the bottom screen has tabs along its top edge: **keys** (**pads** on a drum machine), which is the playing strip with the octave, the chord, scale and arp chips and the wheels, and **panel**, which is that machine's panel. With the song screen on top, the tabs are **hold**, **pad**, **live**, **fx** and **mix**, and **deck B** while two songs are loaded. The bottom screen remembers its tab for each kind of top screen. With two songs loaded, the **fx**, **mix** and perform tabs show the song you touched last, with ⇄ and its name in the top left corner: tap either for the other song, which then becomes the touched song everywhere. With a track on top, its patch bar moves to the top of the bottom screen: the patch name, save and browse on the left, and the arrows and the mark that folds the top screen's panel on the right, by the tabs.

On **keys** the **piano | grid** chip, set for each track, picks between a piano, two rows an octave apart to start with, and a grid of pads. Under the editor, hold **all** for the same choice. The grid's rows are a fourth apart, with the root at the bottom left. While a scale is running, the **in key | all** chip, the same for every track, picks between only the scale's notes and every note with the others dimmed. On the isomorphic grid the pads stay put, and **in key** leaves the pads out of key blank.

Hold **grid** to open the grid window, or the octave under the editor while it shows pads. **columns** and **rows** set how many pads there are, **layout** how a scale in key is laid out. **isomorphic** is a semitone a column, and **row** is how many semitones a row goes up. **scale** has only the scale's notes, and **row** is how many scale notes a row goes up. **piano rows** puts the scale's notes in the lower row and the notes between them above. **reset** puts it back to 6 by 4, isomorphic. The editor's pads always use **scale**, with as many columns as fit.

Hold **piano** to open the piano window. Under the editor, tap **piano** beside the octave when the row is wide enough, or hold the octave between ‹ and ›. **keys** beside it turns on playing notes from the computer keyboard, the same as tapping the octave. **rows** is how many keyboards are stacked, up to four (the editor always has one). **length** is how many octaves each one shows, and **auto** fits as many as are comfortable. **labels** names the C keys, every key or none. Under **rows** each row has a knob for how many octaves it sits above or below the octave you've set, **row 1** at the bottom. **reset** puts it back to two rows an octave apart, auto length and C named. Hold ‹ or › and tap a row to move just that row an octave; a tap on ‹ or › on its own moves all the rows together.

Whatever the bottom screen shows leaves the top one: with **keys** (or **pads**) below, the top editor has no playing strip, so the roll gets that height. With **panel** below, the top keeps the strip and drops the panel, so the roll gets the room, the width or the height. The panel below fills the screen with its knobs at one size, and scrolls sideways when the cards don't fit.

On **mix**, every strip has pan and both sends as knobs, and the master shows its two sends. When the tracks don't fit across, the mixer goes to normal size. With two songs loaded, the song strips, the crossfader and **rec** come first. On **fx**, the chips **sends**, **master** and the track's name pick what is shown: the two sends, the master's inserts or that track's inserts. Tap the track's chip again for the next track. On a small bottom screen they show one at a time, and the numbers at the right pick which. **hold**, **pad** and **live**, left of **fx**, open the perform pages here. They're the same pages as on the top screen, so what you hold on one shows on the other.

**deck B** is the song in place B, its whole grid: the scenes, the clips and the track names, with the same taps and holds as on the top screen, and touching it makes that song the focused one. While it's showing, the top screen has only song A's block, full size, with the crossfader kept, and the **mix** tab has the crossfader here. When B unloads, the **+ queue a song** band shows here for its 4 bars, then the tab goes and the top screen goes back to its usual layout with song A. A song you queue while the tab is open comes in here.

The keys and a controller follow the screen you touched last, and play the same track on either. To move them without touching, press **L3** (the left stick) or **Ctrl+Tab** (**Alt+O**). While you type in a box on the bottom screen, the keys stay there until you're done.

## TalkBack

TalkBack is turned on in the phone's own settings. With it on, every control
says what it is and what it's set to. On a knob or a fader, swipe up or down to
change it. Anything you'd hold to open, like a clip's settings, is in TalkBack's
actions menu.

The piano roll says how many notes a clip has and the lowest and highest, but
not each note. To add notes, record them from the keys.

With TalkBack on, the song grid shows as many scenes as fit and doesn't scroll
sideways. **Previous scenes** and **Next scenes** above it move a page at a
time. When the last page is full, add a scene from a scene's own menu.
