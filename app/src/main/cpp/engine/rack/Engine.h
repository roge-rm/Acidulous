#pragma once
#include <cstdint>
#include "MasterBus.h"
#include "Rack.h"
#include "TrackPool.h"
#include <algorithm>
#include <atomic>
#include <chrono>
#include <string>
#include <vector>
#include <engine/core/Audition.h>
#include <engine/core/Capture.h>
#include <engine/core/Expression.h>
#include <engine/core/InputBus.h>
#include <engine/core/Handover.h>
#include <engine/core/Messages.h>
#include <engine/core/RoomSweep.h>
#include <engine/core/RtQueue.h>
#include <engine/core/HostTimebase.h>
#include <engine/core/Timebase.h>
#include <engine/core/Tuner.h>
#include <sequencer/RecordQueue.h>
#include <sequencer/SceneScheduler.h>
#include <sequencer/TickClock.h>
#include <sequencer/CaptureMarks.h>
#include <sequencer/Transport.h>

// The engine: everything the audio thread owns, and the queues the rest of
// the app uses to talk to it. renderBlock() is the audio thread's entry point.
namespace acidulous {

class Engine : public Rack::ModifiedNoteSink {
  public:
    Engine();
    ~Engine();

    void start(); // starts the retire worker. The host runs the audio stream
    void stop();

    // --- Audio thread: exactly kBlockFrames interleaved stereo frames ------------
    // in is one block of interleaved stereo from the input stream, or null
    // when no input is open. It's published on the input bus for the whole
    // block, monitored if asked, and captured if a recording is armed.
    void renderBlock(const float *inInterleaved, float *outInterleaved);
    /**
     * Applies every mount queued so far, without a block. For an offline
     * render with the stream stopped, so it sees the song and machines it
     * was asked about rather than whatever the last block left.
     */
    void landMounts();

    // --- Any thread ------------------------------------------------------------------
    bool mount(const Mount &m) { return mounts.push(m); }
    bool pushMidi(const MidiMessage &m) { return midiIn.push(m); }
    bool pushClock(const MidiInEvent &e) { return clockIn.push(e); }
    bool pushParam(const ParamMessage &m) { return paramsIn.push(m); }
    /**
     * Hold while reading a machine, effect or mounted object from outside the
     * audio thread, so it isn't deleted mid-read if it's being replaced.
     */
    [[nodiscard]] Retirer::ReadGuard readLive() { return Retirer::ReadGuard(retirer); }

    seq::TickClock clock;
    seq::RecordQueue recordQueue;
    /** Notes and clock going to hardware. Drained by the MIDI sender. */
    MidiOutQueue midiOut;
    /** Realtime bytes from an external clock, stamped with when they arrived. */
    MidiClockQueue clockIn;
    seq::ClockFollower follower;

    /**
     * A network timebase (Link) or null. Set by the host before Link is
     * switched on and cleared after. The audio thread only reads it, and only
     * uses it when the transport says Link controls the tempo.
     */
    std::atomic<Timebase *> timebase{nullptr};
    /**
     * The host's beat (EngineHost::alignBeat), followed like Link when the
     * transport's source is SyncHost. Written by the host thread, read here.
     */
    HostTimebase hostTimebase;
    /**
     * framesRendered, published for the host to stamp its beats with. Offline
     * renders move it on too, as they run the same engine.
     */
    std::atomic<int64_t> framesOut{0};
    /** Whether a peer starting or stopping starts and stops us too. */
    std::atomic<bool> syncStartStop{true};

    // --- Decks ----------------------------------------------------------------
    /**
     * One song's share of the engine: its racks, master, scene scheduler (with
     * its launcher and snapshot) and transport. The clock and tempo are the
     * engine's, and the scheduler of the playing deck that leads sets it.
     *
     * A deck's transport holds what belongs to its song: play and stop, loop
     * song and scene, stop at end, the queued scene, clip mode and its
     * launches, and the position. Deck 0's transport is also the set's: the
     * count-in, recording, sync, Link and MIDI clock in and out are read from
     * it only.
     *
     * Audio thread only, apart from the transport's and the atomics' own
     * any-thread calls.
     */
    struct Deck {
        Rack *racks = nullptr; // kRackCount of Engine::racks, from deck * kRackCount
        MasterBus master;
        seq::SceneScheduler scheduler;
        seq::Transport transport;
        /** What the inserts' mods see this block (see Engine::modTransport). */
        ModTransport modTransport;
        /** Which notes the swing moves: Swing::kSixteenths or kEighths. The song's feel, so per deck. */
        std::atomic<int64_t> swingPair{seq::Swing::kSixteenths};
        /**
         * The song's own tuning, for the inserts not on a track (groups, master,
         * sends, input). Written into the table the audio thread isn't
         * reading, then switched with one store, as Rack::setTuning.
         */
        void setSongTuning(const float *ratios) {
            if (ratios == nullptr) {
                songTuningIndex.store(-1, std::memory_order_release);
                return;
            }
            const int next = songTuningIndex.load(std::memory_order_acquire) == 0 ? 1 : 0;
            for (int i = 0; i < 128; ++i) songTuningTables[next][i] = ratios[i];
            songTuningIndex.store(next, std::memory_order_release);
        }
        const float *songTuning() const {
            const int t = songTuningIndex.load(std::memory_order_acquire);
            return t < 0 ? nullptr : songTuningTables[t];
        }
        float songTuningTables[2][128]{};
        std::atomic<int> songTuningIndex{-1};
        /** Playing, for every deck but the open one (that one uses Engine::playing, which has the count-in and Link). */
        bool playing = false;
        /**
         * Blocks the deck's output has been near silent with no machine on
         * it. At kQuietBlocks it stops rendering. Starts there, so a deck
         * nothing was loaded on costs nothing.
         */
        int32_t quietBlocks = 0;
        /** Rendered this block: the open deck, or a machine is on it, or its tails are still ringing. */
        bool live = false;
        /** The deck's master output this block, before the set mix, for exports of its song alone. */
        float out[kBlockFrames * 2] = {};
        /** The song's fader on the set mix, before the crossfader: gain and mute. Any thread. */
        std::atomic<float> faderGain{1.0f};
        std::atomic<bool> faderMute{false};
        /** Audio thread: the fader's gain at the end of the last block, ramped to the target over each block. */
        float faderNow = 1.0f;
        /** The deck's peak after its fader, since the last read. Any thread. */
        std::atomic<float> faderPeak{0.0f};
        /** The song tempo the app asked for, for decks past 0 (deck 0's is the clock's request). Any thread. */
        std::atomic<float> songTempo{120.0f};
        /** What starts this deck when another's song ends, packed by packFollow. 0 is nothing. Any thread. */
        std::atomic<int64_t> follow{0};
        /** The scene a jump starts this deck at, or -1 for a change at the song's end. Stored before [follow]. */
        std::atomic<int32_t> followJump{-1};
        /** Audio thread: the clock tick this deck starts at, once its leader's end is known, or -1. */
        int64_t followAt = -1;
        int64_t followGlide = 0;
        /** Audio thread: the leader's end tick and its last bar's length, for the click through a gap. */
        int64_t followEnd = -1;
        int64_t followBar = 0;
        /** Audio thread: the deck it last followed. */
        int32_t followLeader = -1;
        /** kFollowStarted and kLeaderEnded for the change into this deck. Written by the audio thread. */
        std::atomic<int32_t> followState{0};
        /** Blocks its master has been near silent, playing or not. */
        int32_t silentBlocks = 0;
        /** Stopped and silent for kQuietBlocks: its tails are done. Written by the audio thread. */
        std::atomic<bool> quiet{true};
    };
    /** followState bits: the deck started by following, and the song it followed ended. */
    static constexpr int32_t kFollowStarted = 1;
    static constexpr int32_t kLeaderEnded = 2;
    /**
     * Deck [d] starts when deck [leader]'s song ends, [offset] ticks after
     * it (a gap) or before it (an overlap), and the tempo glides to its own
     * over [glide] ticks from there, 0 to jump. [leader] -1 disarms. Arming
     * clears the last change's state. With [jumpScene] 0 or more it's a
     * jump: the leader's song ends with the scene it's playing, [d] starts
     * at scene [jumpScene], its tempo gliding over [glide] as for any change.
     * Armed again with another scene once the leader has ended, a jump keeps
     * its start and only moves its scene and glide. Any thread.
     */
    void setFollow(int32_t d, int32_t leader, int64_t offset, int64_t glide, int32_t jumpScene = -1);
    /** Disarms every follow that hasn't started its deck. A change that has is done and stays. Any thread. */
    void cancelFollows() {
        for (Deck &deck : decks) deck.follow.store(0, std::memory_order_relaxed);
        followCancel.store(true, std::memory_order_release);
    }
    /**
     * The deck whose scheduler leads the tempo while it plays. Any thread;
     * applied at the next block. With [glide] ticks the tempo glides from
     * where it is to that deck's over them, 0 jumps.
     */
    void setLeadDeck(int32_t d, int64_t glide = 0) {
        if (d < 0 || d >= kDeckCount) return;
        leadWanted.store(d | (std::clamp<int64_t>(glide, 0, int64_t{1} << 40) << 2), std::memory_order_relaxed);
    }
    /**
     * The app's open song is now on deck [d]: the set's transport goes with
     * it. The tempo lead doesn't (setLeadDeck). Any thread; applied at the
     * next block.
     */
    void setOpenDeck(int32_t d) {
        if (d >= 0 && d < kDeckCount) openWanted.store(d, std::memory_order_relaxed);
    }
    std::atomic<bool> followCancel{false};
    /** The deck in the low two bits and the glide's ticks above them, -1 for none. */
    std::atomic<int64_t> leadWanted{-1};
    /** setOpenDeck's deck, -1 for none. */
    std::atomic<int32_t> openWanted{-1};
    /** Audio thread: the deck that leads the tempo while it plays. */
    int32_t leadDeck = 0;
    /**
     * Audio thread: the open song's deck. The set's transport is its: play
     * and stop with the count-in and Link's wait, MIDI clock start and stop
     * in and out, the metronome and recording. Moves to openTarget
     * (moveOpenDeck), which a change's start and setOpenDeck set.
     */
    int32_t openDeck = 0;
    int32_t openTarget = 0;
    /** openDeck for other threads, as of the last block. */
    std::atomic<int32_t> openDeckNow{0};
    /** Makes openTarget the open deck, unless a start is under way (count-in, Link's wait). */
    void moveOpenDeck();
    /**
     * Deck [d]'s song tempo from the app. The open deck's goes to Link too,
     * when the set follows it. Any thread.
     */
    void setSongTempo(int32_t d, float bpm);
    /**
     * The song-end changes, put aside for an offline render (export,
     * loudness) that drives the engine itself, and put back after it, so
     * no change starts in the render and none is left started. Called with
     * the engine off the device, on the thread that renders.
     */
    struct HeldChanges {
        int64_t follow[kDeckCount] = {};
        int32_t followJump[kDeckCount] = {};
        int32_t followState[kDeckCount] = {};
        int32_t followLeader[kDeckCount] = {};
        int64_t leadWanted = -1;
        int32_t openWanted = -1;
        int32_t openTarget = 0;
        bool cancel = false;
    };
    HeldChanges holdChanges();
    void restoreChanges(const HeldChanges &held);
    /** A deck plays, or a change is waiting out its gap. Audio thread. */
    bool setRunning() const;
    /** MIDI stop went out this block, from a stop request. */
    bool stopSent = false;
    /** Stops every deck, for a stop from outside (MIDI clock, Link); a change not yet started is called off but stays armed. */
    void requestSetStop();
    /** For tests: clicks the metronome has sounded, and the clock tick of the last one on a bar line. */
    int64_t clicksSounded = 0;
    int64_t lastBarClick = -1;
    /** Audio thread: the tick each deck started at by following this block, or -1. */
    int64_t followFrom[kDeckCount] = {};
    /** Starts decks whose leader's song ends in this block, after the transport and before the schedulers. */
    void followDecks();
    void followStart(int32_t d, int64_t at, int64_t glide, int32_t scene = 0);
    /** Deck [d], already playing, becomes the open deck and leads, gliding to its tempo over [glide] ticks. */
    void takeOver(int32_t d, int64_t glide);
    /** Deck [leader]'s song just ended: a deck following it hears so. */
    void markLeaderEnded(int32_t leader);
    /** Counts deck [d]'s silent blocks from its master's peak this block. */
    void trackSilence(int32_t d, float peak);
    static int64_t packFollow(int32_t leader, int64_t offset, int64_t glide);
    static void unpackFollow(int64_t packed, int32_t &leader, int64_t &offset, int64_t &glide);
    /** A second of silence before an empty deck stops rendering its master's tails. */
    static constexpr int32_t kQuietBlocks = kSampleRate / kBlockFrames;
    /** Every deck's racks, deck * kRackCount + track. */
    Rack racks[kEngineRacks];
    Deck decks[kDeckCount];
    /**
     * Deck 0's, which is everything the app used before there were decks.
     * The set's settings stay on deck 0's transport whichever deck is open:
     * record arm and modes, count-in bars, sync source and MIDI clock out.
     */
    MasterBus &master = decks[0].master;
    seq::SceneScheduler &scheduler = decks[0].scheduler;
    seq::Transport &transport = decks[0].transport;
    /**
     * The set's crossfader, 0 all deck 0 to 1 all deck 1. Equal power, flat
     * at the top: 0.5 has both at unity, so deck 0 alone is as loud as it
     * ever was. Any thread.
     */
    std::atomic<float> crossfader{0.5f};
    /** The two decks' gains for a crossfader position. */
    static void crossfadeGains(float x, float &gain0, float &gain1);
    /**
     * The deck whose master's performance effects run on the set's output,
     * after the crossfader and before the set limiter, or -1 for each in its
     * own master as usual. Any thread.
     */
    std::atomic<int32_t> setPerformDeck{-1};
    /** Deck [d]'s output after its fader, scaled by [cross], added to [mix]. Audio thread. */
    void mixDeck(int32_t d, const float *in, float *mix, float cross, bool first);
    /**
     * Keeps the decks' sum under full scale. Only while two decks render,
     * so one song alone on either deck is never touched. Audio thread.
     */
    dsp::Limiter<kBlockFrames> setLimiter;
    float setLimitL[kBlockFrames] = {}, setLimitR[kBlockFrames] = {};
    bool setLimiting = false;
    bool deckPlaying(int32_t d) const { return d == openDeck ? playing : decks[d].playing; }
    /** The set's output peak since the last read, after the crossfader and set limiter. Any thread. */
    float readSetPeak() { return setPeakHold.exchange(0.0f, std::memory_order_relaxed); }
    std::atomic<float> setPeakHold{0.0f};
    /**
     * Records what's heard: the set's output after the set limiter, every
     * block the device plays, through song changes and stops. Not fed by
     * offline renders.
     */
    Capture setRecorder;

    // --- Freeze ---------------------------------------------------------------
    /** What freezeRender made: the clip and its ring-out, and how it was timed. */
    struct FreezeRender {
        std::vector<float> left, right;
        int64_t clipFrames = 0;
        int64_t ticks = 0;
        float bpm = 0.0f;
    };
    /**
     * Renders engine rack [rack]'s clip in scene [sceneId] of its deck by
     * hand: that deck's scheduler loops the scene from a clean start, then
     * the rack rings out for up to [tailSeconds]. The rack's output after
     * its inserts, before its channel strip. Returns "" or the reason.
     *
     * The caller has taken the engine off the device. Every deck must be
     * stopped, since this drives the clock and ends with a panic. Not the
     * audio thread.
     */
    std::string freezeRender(int32_t rack, int64_t sceneId, float tailSeconds, FreezeRender &out);

    // --- MPE ----------------------------------------------------------------
    /**
     * The MPE zone. [kind] is 0 off, 1 lower (master channel 1, members from
     * 2 up), 2 upper (master 16, members from 15 down).
     *
     * One zone for the engine rather than per rack, because it's a property of
     * the controller, and notes follow whichever track is open.
     */
    void setMpeZone(int32_t kind, int32_t members, float bendSemis) {
        mpeKind = kind < 0 ? 0 : (kind > 2 ? 2 : kind);
        mpeMembers = members < 1 ? 1 : (members > 15 ? 15 : members);
        mpeBendSemis = bendSemis < 1.0f ? 1.0f : (bendSemis > 96.0f ? 96.0f : bendSemis);
        // Held notes are kept, since a zone switched on mid-chord (auto, from
        // the second finger) needs to know where the first one is.
        for (auto &ch : lastExprSent) for (float &v : ch) v = -1.0f;
    }
    bool mpeMember(uint8_t channel) const {
        if (mpeKind == 0 || channel > 15) return false;
        if (mpeKind == 1) return channel >= 1 && channel <= mpeMembers;
        return channel <= 14 && channel >= 15 - mpeMembers;
    }
    /** Which member channels are holding a note, one bit per channel. */
    int32_t mpeHeldMask() const {
        int32_t mask = 0;
        for (int32_t c = 0; c < 16; ++c) if (mpeChannelNote[c] >= 0) mask |= 1 << c;
        return mask;
    }
    Retirer retirer;

    /**
     * Where a block's time went, roughly. Five phases rather than per rack,
     * since that's enough to tell which part of the engine is slow.
     */
    enum class Phase : int32_t { Input, Sequencer, Racks, Master, Capture, Count };
    static constexpr size_t kPhases = static_cast<size_t>(Phase::Count);

    float loadPercent() const { return load.load(std::memory_order_relaxed); }

    /**
     * The worst block since the last read, in microseconds. Reading clears it,
     * like the output meter. load above is heavily smoothed and hides spikes,
     * so this is for finding dropouts.
     */
    int32_t worstBlockUs() { return blockPeak.exchange(0, std::memory_order_relaxed); }

    /**
     * How often a block is interrupted rather than slow, 0 to 100. The peaks
     * are only taken from uninterrupted blocks. High here means the fix is
     * priority and scheduling. Low here with a high worst block means the fix
     * is the DSP.
     *
     * Below: the worst single rack in microseconds (cleared by reading), and
     * whether it was playing frozen audio when it set that peak. Read
     * worstRackWasFrozen before worstRackUs, which clears.
     */
    float interruptedPercent() const { return interruptedPct.load(std::memory_order_relaxed); }

    bool worstRackWasFrozen(int32_t rack) const {
        return rack >= 0 && rack < kEngineRacks && rackPeakFrozen[rack].load(std::memory_order_relaxed);
    }

    int32_t worstRackUs(int32_t rack) {
        return rack >= 0 && rack < kEngineRacks ? rackPeak[rack].exchange(0, std::memory_order_relaxed) : 0;
    }

    /**
     * What a rack costs as a percentile rather than its worst moment.
     *
     * Peaks over a song vary a lot between runs (3% to 26% per track on the
     * same phone and build), so real improvements get lost in the noise. A
     * high percentile needs 1% of blocks to agree before it moves, so one
     * interrupt or scene change can't set it. Each rack keeps a histogram with
     * eight buckets per octave (about 9% each).
     *
     * Only counts blocks where the rack did something, so a track playing in
     * one scene reports what it costs while playing.
     *
     * Not cleared by reading. Use resetRackCosts to reset.
     */
    int32_t rackPercentileUs(int32_t rack, int32_t perMille = 990) const;
    /**
     * The key signal an effect on engine rack [self] of [deck] hears from
     * the song's track [source]: null for its own input (no source, or
     * itself), silence for an empty rack, and otherwise that rack's
     * pre-fader tap: this block's if [source] renders before [self] (see
     * renderOrder), last block's if not. [self] is -1 for a send, which hears
     * this block's.
     */
    const float *keyFor(int32_t deck, int32_t source, int32_t self) const;
    /**
     * What an insert's keyed mod follows: the song's track [source] on
     * [deck], its tap as last block left it, never this block's.
     * [beforeRacks] for the input chain, which runs before the copy into
     * keyPrev.
     */
    const float *modKeyFor(int32_t deck, int32_t source, bool beforeRacks = false) const;
    /**
     * Deck 0's transport as the inserts' mods see it this block: the clock
     * tick to song tick offset (SceneScheduler::songTickOffset) and whether
     * play started this block. Each deck has its own in Deck::modTransport.
     */
    ModTransport &modTransport = decks[0].modTransport;
    /** Each rack's clip start as a song tick this block, for its inserts' swing. */
    int64_t clipStartTick[kEngineRacks] = {};
    /** Play started since the input chain last ran, which is before the transport each block. */
    bool inputModStart = false;
    /**
     * One rack's share of a block, a job on its own: the events held for it,
     * its keys, its render, and what it cost. Every rack it listens to has
     * rendered by then, except across a loop, where it hears the last block.
     */
    void renderRack(int32_t r, int32_t *usOut, bool *frozenOut);
    /** Each rack's place in its deck's order this block (renderOrder), for keyFor. */
    int32_t renderPlace[kEngineRacks]{};
    /**
     * Starts [workers] threads that render tracks beside the audio thread, or
     * none for every track on the audio thread. Not while blocks are being
     * rendered.
     */
    void setWorkers(int32_t workers, void (*onStart)(int32_t) = nullptr) { pool.start(workers, onStart); }
    int32_t workers() const { return pool.workers(); }
    /** How many of the workers take tracks; the rest sleep. Any thread. */
    void setActiveWorkers(int32_t n) { pool.setActive(n); }
    int32_t activeWorkers() const { return pool.activeWorkers(); }
    /** The longest the audio thread waited for a worker's track since the last read, in microseconds. Reading clears it. */
    int32_t readWorkerWaitPeakUs() { return workerWaitPeakUs.exchange(0, std::memory_order_relaxed); }
    std::atomic<int32_t> workerWaitPeakUs{0};
    /** The workers that render tracks beside the audio thread (see TrackPool). */
    TrackPool pool;
    // This block's jobs: the rack each renders, and what it cost and whether it
    // played frozen, written by whichever thread rendered it.
    int32_t jobRack[kEngineRacks]{};
    int32_t blockRackUs[kEngineRacks]{};
    bool blockRackFrozen[kEngineRacks]{};
    /** Last block's cost of each rack, to start the heaviest first. */
    int32_t lastRackUs[kEngineRacks]{};
    /**
     * Below this many microseconds of tracks last block, every track renders
     * on the audio thread and the workers sleep. 0 always wakes them.
     */
    int32_t wakeFloorUs = 200;
    static void rackJob(void *engine, int32_t job);
    /**
     * The order a deck's racks render this block, as engine racks, with every
     * sidechain source before its listeners. Groups are in the master, after
     * every rack, so they don't need a place.
     */
    void sidechainOrder(int32_t deck, int32_t *order) const;
    /** Where each rack's output goes this block (see Rack::routedTo). */
    void settleRouting();
    /** Runs a deck's master on its racks into [out], with its sends', inserts' and groups' keys and transport. */
    void renderMaster(int32_t deck, float *out, float fade);
    /** Starts deck [d] (not the open one) from [scene], on the running clock, or from its top if no other deck plays. */
    void startDeck(int32_t d, int32_t scene);
    /** Stops deck [d] (not the open one): notes off, its launcher cleared, back to the top in song mode. */
    void stopDeck(int32_t d);
    /** Which playing deck's scheduler sets the tempo: deck 0, unless it's stopped and another plays. */
    void updateTempoLead();

    void resetRackCosts();

    /**
     * What this rack has cost lately, in microseconds. Not cleared by reading.
     * It decays a fixed amount per block on the audio thread, so the grid and
     * the settings page can both read it without flickering.
     */
    int32_t rackCostUs(int32_t rack) const {
        return rack >= 0 && rack < kEngineRacks ? rackRecent[rack].load(std::memory_order_relaxed) : 0;
    }

    /** The same for the five phases of a block. Cleared by reading. */
    int32_t worstPhaseUs(Phase p) {
        const auto i = static_cast<size_t>(p);
        return i < kPhases ? phasePeak[i].exchange(0, std::memory_order_relaxed) : 0;
    }

    // Input, monitoring and recording. Set on the UI thread and read on the
    // audio thread. Plain atomics since they're single values.
    std::atomic<float> inputGain{1.0f};
    /**
     * The tuner, which listens to the input before anything else.
     *
     * Before the gain and input chain on purpose, since a gate or amp there
     * could cut off a quiet string or bury the fundamental. Off until the
     * record window asks for it, and then push returns straight away.
     */
    audio::Tuner tuner;
    /**
     * Which notes the swing moves: Swing::kSixteenths or kEighths.
     *
     * Song-wide because it's the song's feel. The amount is per track on the
     * channel strip.
     */
    std::atomic<int64_t> &swingPair = decks[0].swingPair;
    std::atomic<float> monitorLevel{0.0f};
    /**
     * The input chain: effects on the incoming audio before anything else sees
     * it, including the recorder, the monitor, and every machine that reads the
     * input bus.
     *
     * Before InputBus::publish so the effects are recorded into the take
     * without the capture knowing anything about them.
     */
    Effect *inputFx[kInputSlots] = {nullptr, nullptr};

    /** Deck 0's song tuning (see Deck::setSongTuning). */
    void setSongTuning(const float *ratios) { decks[0].setSongTuning(ratios); }
    /** The open deck's song tuning, which the input chain plays in. Audio thread. */
    const float *songTuning() const { return decks[openDeck].songTuning(); }

    Capture capture;
    /**
     * Where the song was during the capture (see CaptureMarks).
     *
     * Needs a rack, since in clip mode every rack is somewhere different.
     * kNoRack means nothing is armed and nothing is stamped.
     */
    static constexpr int32_t kNoRack = -1;
    seq::CaptureMarks marks;
    std::atomic<int32_t> armedRack{kNoRack};
    /** Playing one file to hear what it is (see engine/core/Audition.h). */
    Audition audition;
    /** Capturing a room: a sweep out, the input in (see engine/core/RoomSweep.h). */
    RoomSweep roomSweep;

    /**
     * Stop everything now. Set from any thread and acted on at the next block
     * boundary, the only safe moment to reset machines the audio thread uses.
     */
    std::atomic<bool> panicFlag{false};
    // Frames left of a count-in, and the frames per tick it was measured at,
    // so the screen can show it in ticks.
    double countInFrames = 0.0;
    double countInPerTick = 0.0;
    // Frames of the count-in left at the start of this block, for machines.
    double countInAtStart = 0.0;

    /**
     * Armed, running, and past the count-in.
     *
     * setRecording() is just playing and armed. During a count-in the
     * transport is playing but the scheduler hasn't started, so notes would be
     * recorded at the wrong position.
     */
    bool recordingNow() const { return setRecording() && countInFrames <= 0.0; }
    /** Played notes on deck [d]'s racks are recorded: the open deck's while recording, another's while it plays and record is armed. */
    bool recordsDeck(int32_t d) const {
        return d == openDeck ? recordingNow() : transport.isRecordArmed() && decks[d].playing && countInFrames <= 0.0;
    }
    /** The open deck's transport is playing (counting in too) and record is armed. */
    bool setRecording() const {
        return decks[openDeck].transport.isPlaying() && transport.isRecordArmed();
    }
    /**
     * The last moments of the count-in, where a note is early rather than
     * unwanted.
     *
     * People counted in tend to play slightly before the beat, and the take
     * should start with that note. Otherwise the first chord of every live
     * take is lost.
     *
     * A thirty-second note before the downbeat, so it scales with tempo.
     */
    bool countInPreRoll() const {
        return setRecording() && countInFrames > 0.0 && countInFrames <= preRollFrames;
    }
    /**
     * An early note, held until the scheduler has started.
     *
     * During the count-in the scheduler isn't running, so there's no scene to
     * file it under. Kept here for at most a thirty-second note, then pushed
     * with tick 0 once the scene is known.
     */
    struct EarlyNote {
        int32_t rack = 0;
        uint8_t status = 0, d1 = 0, d2 = 0;
    };
    static constexpr int32_t kMaxEarlyNotes = 16;
    static constexpr int32_t kPreRollTicks = kPPQN / 8; // a thirty-second
    EarlyNote earlyNotes[kMaxEarlyNotes];
    int32_t earlyCount = 0;
    double preRollFrames = 0.0;
    /** The song was started by a note while armed (Transport::startsOnNote); the notes in earlyNotes go at its start. */
    bool noteStart = false;
    /** Recording: since when, and with Transport::recordsOnce the tick it stops at (-1 not known yet). */
    bool wasRecording = false;
    int64_t recordFrom = 0, passEnd = -1;
    /** Notes when recording starts, and stops it after one pass if asked to. */
    void endPassIfDone();
    float inputScratch[kBlockFrames * 2] = {};
    /** The input chain, on the block about to be published. */
    void runInputChain();
    void onModifiedNote(int32_t rack, uint8_t status, uint8_t d1, uint8_t d2) override;
    /** Audio thread: a played note on deck [d]'s engine rack, into the recording. */
    void recordNote(int32_t d, int32_t engineRack, uint8_t status, uint8_t d1, uint8_t d2);

  private:
    void applyMounts();
    void applyMount(const Mount &m);
    /** The effect in a slot, by its unit (and engine rack for a track insert, deck for a song's), or null. */
    Effect *effectAt(int32_t rack, Unit unit, int32_t deck);
    static constexpr int32_t kMaxMountsPerBlock = 8;
    void drainMidi();
    /** A member channel's expression, recorded against the note it belongs to. */
    void recordExpression(int32_t rack, uint8_t channel, uint8_t note, uint8_t status, uint8_t d1, uint8_t d2);
    /** The last value each member channel recorded, per curve. -1 for none yet. */
    float lastExprSent[16][3] = {};

    // Which note each member channel is holding, or -1. MPE puts one note on
    // a channel at a time, so this is exact. It's how a bend on channel 4
    // finds the finger that made it.
    int32_t mpeChannelNote[16] = {-1, -1, -1, -1, -1, -1, -1, -1,
                                  -1, -1, -1, -1, -1, -1, -1, -1};
    int32_t mpeKind = 0;
    int32_t mpeMembers = 15;
    float mpeBendSemis = 48.0f;
    void drainParams();
    /** Apply a rack parameter: move it, and record it if it's a gesture while recording. */
    void applyRackParam(const ParamMessage &p);
    /** What's waiting for a bar line on each rack (see ParamMessage::quantise). */
    struct PendingParam {
        bool waiting = false;
        ParamMessage message;
        int64_t due = 0; // in clock ticks
    };
    PendingParam pendingParams[kEngineRacks];

    static constexpr int32_t kMountQueueSize = 64;
    SharedQueue<Mount, kMountQueueSize> mounts;
    SharedQueue<MidiMessage, 256> midiIn;
    SharedQueue<ParamMessage, 512> paramsIn;

    void emitClock(int64_t blockStartTick, int64_t blockEndTick);
    void drainClockIn();
    void followExternal();
    void followTimebase();
    /** MIDI start (from deck [d]'s position) or stop. */
    void emitTransport(bool nowPlaying, int32_t d);

    bool playing = false;
    bool startPending = false;
    /** Play was pressed and we're waiting for the session's downbeat. */
    bool linkWaiting = false;
    /** Whether anyone else was in the session at the last capture. */
    bool linkInSession = false;
    /** What we last told the session we were doing, to detect changes. */
    bool linkToldPlaying = false;
    /** What the session was last seen doing, and whether we've looked yet. */
    bool linkSawPlaying = false;
    bool linkSeen = false;
    /** The sync source last block, to start fresh when it changes. */
    int32_t lastSyncSource = -1;
    /** Rendering to a file: the host's beat is ignored this block. */
    bool hostAside = false;
    /**
     * After a render the host's last beat was stamped against frames that ran
     * faster than real time, so it isn't followed until a new one comes, or
     * a second passes. [hostHeldStamp] is HostTimebase::stamp() at the end of
     * the render, [hostHeldFrames] the frames since.
     */
    bool hostHeld = false;
    /**
     * Stopped and following the host: whether the free-running tick has been
     * jumped onto the host's phase yet. Cleared whenever that phase is lost or
     * the transport plays, so the next stopped block jumps again.
     */
    bool hostPhaseSet = false;
    uint32_t hostHeldStamp = 0;
    int64_t hostHeldFrames = 0;
    /** Frames the engine has produced since the stream started. Same timeline
     *  the audio stream presents on, so a MIDI event's frame can be turned
     *  into a clock time. */
    int64_t framesRendered = 0;
    /** Frames played since the song started (after any count-in); kept after a stop. */
    int64_t playedFrames = 0;
    bool timing = false;
    int64_t lastClockTick = -1;
    std::atomic<float> load{0.0f};
    std::atomic<int32_t> blockPeak{0};
    std::atomic<int32_t> phasePeak[kPhases]{};
    /**
     * Wall time beyond CPU time that still counts as an uninterrupted block.
     * Not 0, because the clock reads, cache misses and small interrupts cost a
     * little. 50 us is 4% of a block at 48k, well below a deschedule and well
     * above the noise.
     */
    static constexpr int32_t kPreemptedUs = 50;
    std::atomic<float> interruptedPct{0.0f};
    std::atomic<int32_t> rackPeak[kEngineRacks]{};
    /**
     * Eight buckets per octave, up to about 4 ms. The index is the leading
     * bit's position plus the three bits under it, so it's a clz and two
     * shifts with no log on the audio thread.
     */
    static constexpr int32_t kCostBuckets = 96;
    std::atomic<int32_t> rackHist[kEngineRacks][kCostBuckets]{};

    /** Which bucket a cost falls in, and the cost a bucket stands for. */
    static int32_t bucketOf(int32_t us) {
        if (us <= 0) return 0;
        const auto v = static_cast<uint32_t>(us);
        const int32_t oct = 31 - __builtin_clz(v);
        const int32_t sub = oct >= 3 ? static_cast<int32_t>((v >> (oct - 3)) & 7u)
                                     : static_cast<int32_t>((v << (3 - oct)) & 7u);
        const int32_t idx = oct * 8 + sub;
        return idx < kCostBuckets ? idx : kCostBuckets - 1;
    }
    static int32_t usOf(int32_t bucket) {
        const int32_t oct = bucket / 8, sub = bucket % 8;
        // The top of the bucket, so a reading is never lower than what was seen.
        const int32_t top = 8 + sub + 1;
        return oct >= 3 ? (top << (oct - 3)) : (top >> (3 - oct));
    }
    std::atomic<bool> rackPeakFrozen[kEngineRacks]{};
    std::atomic<int32_t> rackRecent[kEngineRacks]{};

    /**
     * A peak that decays by itself: max(now, previous * k). 249/250 a block
     * falls to a third in about half a second, slow enough to see and fast
     * enough to follow a scene change.
     */
    static void keepDecaying(std::atomic<int32_t> &slot, int32_t us) {
        const int32_t was = slot.load(std::memory_order_relaxed);
        const int32_t faded = static_cast<int32_t>(static_cast<int64_t>(was) * 249 / 250);
        slot.store(us > faded ? us : faded, std::memory_order_relaxed);
    }

    /** Raise a peak-hold to [us] if it's higher. Relaxed, since nothing depends on its order. */
    static void keepPeak(std::atomic<int32_t> &slot, int32_t us) {
        int32_t seen = slot.load(std::memory_order_relaxed);
        while (us > seen && !slot.compare_exchange_weak(seen, us, std::memory_order_relaxed)) {
        }
    }
};

} // namespace acidulous
