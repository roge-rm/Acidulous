# Importing and exporting
**Export…** in the file menu renders the song faster than real time, through the
same engine that plays it, tails included.

You can export the whole song, the current scene or stems. The window opens on
what you chose last time. If the song is playing, it stops first.

## Formats

- **WAV** and **AIFF** - 16 or 24 bit, or 32-bit float.
- **FLAC** - lossless and smaller.
- **MP3** and **AAC** - at the bitrate you choose.
- **MIDI** - the notes without the sound, with each track's transpose and fixed
  velocity applied, and its pedal, mod wheel and pressure lanes. Drum tracks go
  on channel 10 as General MIDI drums, so other programs hear the right sounds.
- **Song bundle** - the song and the samples it uses, in one file you can share.
  With **frozen audio** on, the frozen clips' audio goes in too, for players
  that can't run the machines.

## Stems

Stems writes each track to its own file in one pass, along with the full mix.
Each mixer group is a stem too, and a track routed into a group is part of the
group's stem instead of having its own, so the stems add up to the mix.

## Loudness

**loudness** is either **as mixed** or **-14 LUFS**. With -14 the song is
rendered twice, once to measure it and again with the gain that brings it to
-14 LUFS, which is about where streaming services play things. The gain is held
back if it would push the true peak over -1 dBTP, so a very dynamic song may end
up a little under -14. Stems get the same gain, so they still add up to the mix.

The master strip in the mixer shows the same measurement while you play:
integrated LUFS, and under it the short-term reading (**S**) and the true peak
(**TP**). TP turns red above -1 dBTP. It resets every time you press play, or
when you tap it.

## Recording the set

**Record the set** in **Sets…** or in the menu between two songs, or **rec** under the song strips in the
mixer, records what you hear to one WAV file: the set's output, after the
crossfader and the set's limiter. It keeps going through song changes, drops,
stops and starts until you choose **Stop recording the set** or tap the button
again, which shows the time so far. An export or a freeze while it records
isn't in it.

The file goes in the app's recordings folder, named for when it started, like
**set 2026-12-15 21.04.wav**, at the depth set in Settings. When it stops, a
window names the file and **Share** sends it on.

## Exports are repeatable

Exporting the same song twice gives identical files, since every machine is
reset before the render starts.

## Importing

**Import…** in the file menu takes a file from anywhere on the phone, and what
happens depends on what it is:

- **A MIDI file** opens a window showing each part in the file with a machine
  picked for it. Tap a machine to change it, or pick **skip** to leave the part
  out. Drums on channel 10 go to Hexbeat, with each drum moved to the matching
  sound. Parts that say what instrument they are get a fitting machine, like an
  organ going to Manual and brass to Brazen.
- The file is cut into scenes of 4, 8 or 16 bars. A stretch that's the same as
  the one before becomes a repeat, so a loop comes in as one scene played
  several times. The tempo and time signature come from the file, and where the
  tempo changes, the scenes after it get a tempo of their own.
- Pedals, the mod wheel and pressure come in as lanes, and pitch bend as bends
  on the notes.
- Words in the file, including a karaoke file's, go on the notes they start
  with, and that part goes to Diction to sing them.
- It opens as a new song and is saved straight away.
- **A song bundle** (a .zip made by Export) opens as a song, with its samples.
  If you already have a sample with the same name, yours is kept and the
  bundle's comes in under a new name. Frozen clips are frozen again after it
  opens.
- **A sound** (WAV, AIFF, FLAC or MP3) goes into the sound library, up to ten
  minutes of it.
- **A tuning** (a Scala .scl file) joins the tuning list, under key in the tempo
  window and in each track's settings.

An imported song never replaces one you've saved. If the name is taken, it gets
a number after it.

## Sharing

When an export finishes, **Share** sends it straight on through the phone's
share sheet: email, Drive, a chat or another app. Stems go as all their files
together.

**share** beside **song file** in the export window sends the open song as a
bundle, samples included, for someone else to open in Acidulous.

The other way works too. Open a MIDI file, a bundle, a shared voice or a sound
with Acidulous, or share one to it, and it goes wherever **Import…** would have
put it; a voice goes to the voice page in **Sound**.
<!-- desktop: On a computer, double-click a `.acpreset` file to open it in Acidulous, and open a song zip with **Open With › Acidulous**. If Acidulous is already open, the file goes to that window. -->
