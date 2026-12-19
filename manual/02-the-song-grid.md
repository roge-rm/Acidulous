# The song grid
The grid can be used as an arranger or as a clip launcher, switch between
them by pressing the button in the top left corner of the song grid.

## As an arranger

This is the default. The song plays scene by scene from left to right. Each
scene plays all its clips, repeats as many times as its header says, and then
the next scene starts.

- Tap a scene's header to start there. With **⟳** that scene repeats, and with
  **⇥ end** the song plays on from it to the end and stops.
- Hold a scene's header for its menu: settings, rename, insert scene after,
  duplicate, delete and move left or right (not at the ends).
- Tap the loop button at the left of the bottom bar to loop the whole song or
  just the current scene. Hold it to choose **⟳** to loop forever or **⇥ end**
  to play through once and stop.
- After a stop, play starts again from the top of the song.
- The readout above the bottom bar shows the playing scene, which of its
  repeats it's on (**×1/2** is the first of two) and the bar and beat. The
  time on its right shows where you are in the song and how long it is. Tap
  it to show the time left instead, or the time since you pressed play, and
  tap again to go back.
- If something keeps sounding, hold play to silence every note, echo and
  tail. **Ctrl+.** or **Alt+P** on a keyboard and **Panic** in About, at the end of Help, do the same.
- Playing stops by itself when a call comes in, another app starts playing or
  headphones are unplugged.
- If Acidulous ever closes unexpectedly, it says so next time it opens and
  offers to share a report. Reports stay on the phone unless you share one,
  and the last one is also in About.

### A scene's tempo

In a scene's settings, **tempo** can follow the song or be the scene's own,
either jumping in when the scene starts or gliding in over its first bar. Its bpm
and the ramp's **to** are typed or stepped like the song's tempo.

**Ramp at end** changes the tempo to the bpm set by **to** over the last bars
set by **over**, so you can slow down into the next scene or speed up across a
whole one. It happens on the scene's last time through, and the next scene
starts at its own tempo. A scene with a ramp shows ↘ or ↗ in its header, and a
MIDI export writes it as a tempo change on every beat.

## Tracks

Hold a track's name for its menu: change machine, settings, rename, freeze,
duplicate and delete. Tap the name, or pick **Settings…**, for the track's
settings:

- **name** and **colour**. Otherwise a track's colour comes from where it sits.
- **transpose** - moves every note up or down as it plays, from the clip and
  from your fingers. The clip keeps what was written, so setting it back to 0
  puts the part back. Not on drum machines.
- **tuning** - the song's, or the track's own. See
  [Tunings](05-effects-and-mixing.md).
- **velocity** - **as played**, or every note at one velocity.
- **swing** - the song's, or the track's own amount.
- **midi out** and **channel** - **off**, **both** (the machine and the
  hardware) or **only** (just the hardware).
- **output** - the master or one of the mixer's groups. On the mixer strip it's a menu.

The output is also on the track's mixer strip, and a **midi** tag there shows the channel when MIDI out is on.

## As a launcher

Tap the corner button and the grid becomes a clip launcher, where each track
plays its own clip from any scene.

- Tap a clip to launch it. It starts on the next beat line so it lands in
  time.
- The **q:** button sets what it waits for. **end** waits for the playing clip
  to finish its loop, and the others wait for a number of bars.
- Tap a scene's header to move to that scene. Its clips start and every other
  track stops, all on the same line. A clip that's already playing carries on.
- Tap a playing clip to stop it at the end of its loop. Tap stop twice to stop
  everything.
- Each track keeps its own position, and stop leaves them where they are. The
  readout above the bottom bar shows where each one is, and on the right the
  time since you pressed play.

### Looping

In the launcher, an empty cell is a looper.

- Tap an empty cell. It becomes a clip, starts on the next line and records
  what you play into it. Its edge pulses red while it records.
- Tap it again to close the loop on the nearest bar line. If you don't, it
  closes itself at 16 bars.
- Once closed it keeps recording on top of itself each time round, with a
  steady red edge. Tap to stop adding to it, and tap again to add more.
- To have loops close at a set length, pick one under **loops record for** in
  the **q:** window.

What you end up with is a normal clip. Double tap it to edit it.

### Two songs

Queue a song with **Queue song…** in **file**, or **+ queue** past the last
scene, and the grid shows it with a divider between the two songs, as an
arranger and as a launcher. With the screen upright the two songs are one
above the other and each scrolls on its own; sideways they're side by side.
**layout** under **two songs** in Settings picks one way for good,
and the same card sets what happens to the old song after a change.

Like the decks on a DJ mixer, there are two places, A (top or left) and B
(bottom or right), and a song stays in its place until it unloads. When one
song changes to the next nothing moves: the title, tempo and the lit line
move to the new song where it is. The next song you queue goes into the free
place, so songs take turns. When a song unloads, its place stays as a thin
**+ queue a song** band for 4 bars, then closes and the other song fills the
screen. From then on it's A, so the next song you queue comes in below or to
the right of it. In a set the next song loads straight into the freed place.

- Each song has its own track names, scene headers and clips. In the
  launcher they launch on their own song, and a scene header only stops its
  own song's other tracks.
- In the arranger, tap one of the second song's scene headers to change to it
  from there. The open song ends with the scene it's playing and the second
  song comes in at the scene you tapped, straight, after a gap or overlapping
  as set in **Change…**, at its own tempo straight away. With a glide set
  there, **tempo from a tapped scene** can glide to it instead. Tap the scene
  again before the open song ends to call it off, or another of its scenes
  to start there instead.
- Launching anything on the second song starts it in time with the first,
  without ending the open song.
- **q:** is the same for both, so their launches land on the same line. Stop
  stops both.
- The divider shows the second song's name, tempo and key. Tap it for **Hand
  over tempo**, which has the second song set the tempo, **Save changes**,
  **Unload** and **Record the set**. Upright, the band between the songs names
  the song below it, which can be the open one.
- The song you touched last has a line along its side of the divider. Undo,
  save, rename, the track, scene and clip windows, freezing, looping, arming a
  tape, recording, export and MIDI by channel act on that song. The clip
  editor is the open song's.
- Freezing or exporting one song needs the other one stopped.
- While both play, the master meter shows the set's output, after the
  crossfader.
- The crossfader, in the status line at the bottom, mixes the two, A at its left end and B
  at its right, each end named for the song in that place. A change doesn't
  move it. Drag its handle, and double tap the handle to centre it. In the
  middle both are at full level. It's also on the mixer, with a fader per
  song, and on **live**, and it can be mapped to a MIDI controller. When a song
  unloads and the other takes place A, a mapped fader does nothing until you
  move it past where the crossfader is, so the level doesn't jump. With one
  song left, the crossfader stays while it turns that song down, and goes once
  you move it to the centre or past it.
- **Drop** in the divider's menu ends either song: pick **On the next line**
  or **At the end of the loop**. Its clips stop there, their tails ring out
  and it unloads, asking to save if it changed. If you drop the open song, the
  other one becomes the open song with the tempo and the metronome, and the
  sound doesn't jump. A song you queued meanwhile loads into its place once it's gone.

### Sets

A set is a list of songs to play one into the next. Open **Sets…** in
**file**, then **New**, and add songs with **+ song**.

- Each song after the first says how it comes in: straight, after a gap or
  overlapping, how the tempo moves to it, and a transpose for its tracks
  (drums stay as they are). Tap that line to change it.
- **↑** and **↓** move a song, **✕** takes it out of the set. The songs
  themselves aren't copied: a song you rename is renamed in your sets too,
  and one you delete shows as missing and is skipped when its turn comes.
- **Play set** opens the first song and queues the second. Each time a song
  takes over, the next one queues. The tag at the top reads **3/9 next:**
  and the next song's name.
- While it plays you can change anything after the open song. The open song
  is lit and the ones played are dimmed.
- Queue another song by hand and you're asked whether it takes the place of
  the set's next song (**Skip**) or plays before it (**Play … after it**).
- **Stop set** in the set, or in the tag's menu, leaves the set. Opening
  another song does too. What's queued stays queued.

## Zooming

Drag with two fingers to move around the grid and pinch to make the cells
bigger or smaller. One finger still opens and launches clips.

On a tablet or a big window the cells grow to fill the screen, up to three
times their size, until you pinch.

## Clip settings

Hold a clip for its settings: its length in bars, mute and the grid it snaps
to.

**Copy, cut, paste and clear** are at the top. You can hold any cell for them,
even an empty one, so you can paste a clip into another scene or track. Paste
asks first when there's a clip there. Clear and cut don't: clear says so under
the header with an undo, and the undo arrow on the song screen takes either back.

A copy has the notes, automation and settings, including its length. It
doesn't have frozen audio, so a pasted clip plays its machine until you freeze
it again. Recordings on an audio track do come along.

## What a cell shows

The number of bars is in the corner, with **1** for a one-shot and **M** for a
muted clip. A cell on an audio track shows its waveform and how many of its four
lanes have a recording. It turns **amber** if one was recorded at a different
tempo from the scene's.

## Freezing

Freezing renders a clip to audio and plays that instead of the machine, which
frees up CPU for everything else. You can freeze one clip, a whole scene or a
whole track from the menus.

The track's insert effects are frozen in too, so a frozen clip costs almost
nothing to play. The mixer still works: fader, pan, sends and mute.

The tail (reverb, delay, long release) is rendered too, up to eight seconds, so
it rings over the next loop and after the clip stops like the live machine
would.

If a scene ramps to a new tempo, frozen clips in it are time-stretched through
the ramp without changing pitch.

A set's transpose moves frozen clips too, up to an octave either way, without
changing their timing. Past an octave the clip plays its machine.

Changing the machine, either effect, the tempo or the clip's notes and lanes
makes a freeze out of date: the clip gets a mark and plays its machine. Thaw it
or freeze it again, or undo the edit and the freeze plays again.

## When the phone can't keep up

If the engine starts falling behind, the tracks costing the most glow red, and
so does the load meter in the header. Nothing stops.

A track only glows when the engine is running late and that track is a big
part of the load. Freezing it usually fixes it.
