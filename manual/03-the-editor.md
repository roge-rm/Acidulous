# The editor
A clip opens with the note grid at the top, the machine's controls in the
middle, and the keyboard or pads at the bottom.

## The grid

For a melodic machine it's a piano roll, with pitch up the side and time
across.

- Tap an empty square to add a note, and tap a note to delete it. A new note
  gets the length and velocity of the last note you added, moved, resized or
  set the velocity of, or one grid step and velocity 90 before there is one.
  That goes for the roll only; the drum grid and step row also start at 90.
- Drag a note to move it, or drag its right edge to change its length. The
  edge reaches 16 dp into the note and 12 dp past its end, so short notes can
  be resized too. A drag that starts on another note moves that note instead.
- Drag with **two fingers** to scroll and pinch to zoom. A sideways pinch
  settles on whole bars when you let go. One finger always draws.
- The **scl** corner changes how the song's scale is shown: all notes, scale
  notes highlighted, only the scale notes or **used**, only the pitches the clip
  has notes on (a pitch stays until you leave that view).

For a drum machine it's a step grid with one row per sound.

- Tap to add a hit, tap a hit to take it away, and hold a hit to accent it.
- In draw mode, drag along a row to add hits. If the step you start on has a
  hit, the drag takes hits away instead. A drag is one undo step.
- The **accent** button in the bottom bar makes new hits accented, and a tap on
  a plain hit accents it. A tap on an accented hit takes it away.
- Tap a sound's name to hear it. It lights up, and so does its pad, and the
  other way round: tap a pad and its name lights up in the grid. The pads keep
  their own order.

## The title

Tap the title at the top of the editor for a list of the song's tracks, and
under it this track's clips by scene. Pick one to open it. An empty clip opens
empty, as on the song grid, and nothing is made until you edit it. **Ctrl+[**
and **Ctrl+]** open the previous and next scene, and **Shift+[** and
**Shift+]** the previous and next track. **song** at the left goes back to the
song.

## Select mode

The pencil button in the bottom bar switches to the dashed square, select mode,
which is drawn in the accent colour. With lock steps on, the button shows the
diamond instead, since choosing steps uses select mode.
Drag on empty space to draw a box round notes, and tap a note to add it to or
take it off the selection. Drag a selected note to move them all.

With notes selected, a small bar shows next to them, above the notes or below
if there's no room. It starts with how many are selected. It follows the notes when you scroll or zoom, and hides
while you drag.

- **Delete** removes them all.
- **Copy** keeps them, with their timing, length, velocity and any expression
  they carry. The copies stay when you open another clip.
- **Duplicate** puts a copy just after the selection, one grid step past its
  end.
- **Paste** shows whenever something is copied. Tap empty space, or a note, in
  select mode and the bar offers paste: the first copied note goes on the step
  and row you tapped, and the others keep their spacing in time and pitch from
  it. Notes that would fall off the pitch range are left out, and so are ones
  past the end of the clip (or they are shortened). A pasted note replaces any
  note of the same pitch it overlaps. Without a tap it puts them where they
  were, or at the keyboard cursor's step and pitch if you are editing by keys.
  On a drum grid the rows are the sounds.

Duplicate and paste leave the new notes selected, so you can drag them
straight away. Each one is a single undo step. On a keyboard, **Ctrl+C**,
**Ctrl+X** (cut), **Ctrl+V** and **Ctrl+D**, and Delete or Backspace removes
the selection. On a drum machine's step grid, select mode
drags a box round hits and taps add or take off a hit, and the same bar shows
next to them. Lock steps chooses whole columns of steps instead.

## Generating

The die button at the top of the editor writes notes for you. The clip changes
as you turn the knobs, so you can listen while the song plays. **OK** keeps the
notes and **Cancel** puts the clip back, and undo takes back the whole thing in
one step.

- **rhythm** spreads a number of hits as evenly as it can over a number of
  steps, and **turn** moves the pattern round. A pattern shorter than the bar
  drifts against it.
- **line** writes a line in the track's scale or the song's key, or a minor
  pentatonic if there's neither. **leaps** is how often it jumps instead of
  moving to a nearby note.
- **mutate** changes some of the notes already there: some move a step in the
  scale, some go, a few new ones appear and velocities shift. **amount** is how
  much.

On a drum machine, rhythm and **scatter** work on one sound and leave the
others alone, and mutate moves drums in time instead of pitch.

**roll** is a button that gives a new set of random choices. The same settings and roll always
give the same notes.

## Locking a step

A lock gives one step its own value for a knob, like tuning the snare on step 7
higher than all the others.

- Tap the diamond (◆) at the top of the editor. It lights, and the grid gets a
  pink edge.
- Tap the steps to lock: hits in the drum grid, steps in Reflux's step row or
  notes in the roll. Tap again to let one go.
- Turn any knob on the panel below, the machine's or an effect's. The chosen
  steps get that value and the knob stays put for the rest of the clip.
- Hold a knob to take the lock off the chosen steps.
- Tap the diamond again to go back to drawing notes.

A lock lasts one grid step, or the note's length in the roll. Locked steps have
a pink diamond in the corner, and a knob with locks on it shows ◆ on its dial.

Turn the knob later without a step chosen and every unlocked step follows it.
A knob that already has a drawn lane can't be locked, and shows ∿ instead.

## Recording

Press record, then play, and what you play goes into the clip on the clip's
grid. How a take works is set in Settings, **record**: a count-in, whether it
quantises, whether it adds to the notes there or replaces them, whether it
starts with play or on the first note you play, and whether it keeps going
round or stops after one pass.

Each take is one step of undo, from when recording and playback are both
running until either stops.

The keyboard plays softer low on a key and harder high on it. Tap the velocity
button in the bottom bar to go round its three modes: ◢ from where you strike,
■ full velocity on every note, and ↥ pressure. With ↥, notes play from where you
strike, and sliding a held finger up on a key or a grid pad adds pressure to that
note, and sliding back down lowers it. It's recorded with the note, and the
finger stays on its note instead of sliding on to the next. The drum pads have
their own button with just ◢ and ■.

With a scale on, the keys show only its notes, or every note with the scale's
notes lit when you switch the **all** chip on. The chip is on phones too. While
the keys follow the scale the octave box is tinted and names the first key, like
D4, instead of C4.

Hold **all** to swap the keys for a grid of pads, and again to swap back. It's
set for each track. The pads fill the width, the strip grows to fit two rows,
and with a scale on only its notes are there. Holding the octave then opens the
grid window (see Settings, second screen).

Drag the row of controls just above the keys up or down to make the keyboard
taller or shorter.

## Quantising

**⊞** in the header (or **Q**) opens the quantise window. It works on the
selected notes, or the whole clip if none are selected, and you hear the changes
as you make them. **OK** keeps them as one step of undo and **Cancel** puts
everything back.

- **grid** - the clip's own grid, or another.
- **amount** - how far each note moves towards the grid. Less than all the way
  tightens a part and keeps its feel.
- **move** - just the starts, or the ends too.
- **as played** - puts notes back exactly where they were played. Recorded
  notes always remember this, however often they're quantised.
- **groove** - quantises to another clip's timing instead of a straight grid,
  like a drummer's lazy backbeat. The song's swing is added when it plays, so
  quantise to a straight grid for swing.
- **humanise** - each press adds small random changes to timing, loudness and
  length. Press again for a different result, or **none** to take them away.
  The knob sets how much.

## Per-note settings

Below the grid is a lane you can open. Pick what it shows, then drag in it to
set that value on each note. With notes selected in the roll, the lane only
changes those notes and dims the rest.

- **note volume** - the note's velocity.
- **probability** - how often it plays. 50 means half the time.
- **trig condition** - when it's allowed to play. `1:4` plays on the first of
  every four loops. `pre` plays only if the last conditional note played, and
  `!pr` only if it didn't. `fil` plays only while fill is held, and `!fi` only
  while it isn't.
- **ratchet** - how many times the note repeats in its step.
- **micro timing** - nudges the note off the grid, up to half a sixteenth either
  way.
- **words** - on a Diction, Tongue or Draw track, or a track with a Mouth
  whose **words** is up, what each note sings or says. Tap a note to type
  them. See [Diction](04-the-machines/diction.md),
  [Tongue](04-the-machines/tongue.md) and [Mouth](05-effects-and-mixing/mouth.md).

The randomness uses a fixed seed, so the same variation comes back every time.

## Knobs

The machine's panel sits between the grid and the keyboard. Its controls are in
sections, and the tabs along its top show one section at a time. Inserts,
modifiers and sends open the same kind of panel in a window.

Drag a knob up or down, about 200 dp for the whole range. Hold **Shift**, or
put a second finger down, to turn it a quarter as fast. Faders and sliders move
from where they are, not to where you touch, and show their value while you
drag.

Hold a knob to reset it to its default. Faders and sliders work the same way,
including in the mixer: a track's fader goes to 0 dB, pan to the centre and
sends to nothing, and the master fader, the limit drive and the mod depth go
back to what a new song has.

While mapping mode is on, holding a control clears its mapping instead.

## Automation

The strip under the per-note lane records and draws a parameter over time. Turn
a knob while recording and the movement is written there, or pick a parameter
and draw it in by hand.

A knob with a lane in the open clip has a **∿** on its dial, and the lane moves
it while the clip plays.

When you press play, every automated knob goes back to where it's set in the
song first, so the song starts the same every time, and so does an export. In
the launcher it doesn't, and a clip you launch carries on from wherever the
last one left things.

## Folding things away

The lanes, the machine panel and the keyboard each fold away with the small
arrow at their edge, to give the grid more room. Opening **fx** or the mixer
folds the keyboard, and closing it brings the keyboard back unless you had it
folded already or changed it yourself.

## On a square screen

On a phone about as wide as it is tall, the grid takes the top of the screen
and the keyboard or the machine panel takes the bottom, one at a time.
**keys** at the start of the bottom bar (**pads** on a drum machine) swaps
between them, and **fx** and the mixer bring the panel up.

Windows fit the screen there too, without scrolling. The few that wouldn't fit
are split into pages. The arp is in three (**time · feel**, **pattern**,
**chance · run**), and the tempo window's key and the Sound window's input each
have a tab of their own.
