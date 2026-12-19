// The engine's two decks. A busy song (as in song_fingerprint) rendered on
// deck 0, then on deck 1 alone, then on both at once, through the mount queue
// as the app loads a song. Deck 1 alone must be the same to the bit as deck
// 0, and both together exactly the sum of the two. Then song-end changes,
// and the set's transport (metronome, MIDI clock, count-in, recording)
// following the open deck after one.
//
//   deck_test [seconds]
#include <engine/core/Constants.h>
#include <engine/core/Settings.h>
#include <engine/effect/EffectRegistry.h>
#include <engine/machine/MachineRegistry.h>
#include <engine/rack/Engine.h>
#include <sequencer/Song.h>

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <algorithm>
#include <memory>
#include <string>
#include <chrono>
#include <thread>
#include <unistd.h>
#include <vector>
#include <xmmintrin.h>

using namespace acidulous;
using namespace acidulous::seq;

// Counts allocations made on this thread while counting is on, for the
// launch test: the audio thread mustn't allocate.
namespace {
thread_local bool tCounting = false;
thread_local int64_t tAllocs = 0;
} // namespace

void *operator new(std::size_t n) {
    if (tCounting) ++tAllocs;
    if (void *p = std::malloc(n > 0 ? n : 1)) return p;
    throw std::bad_alloc();
}
void operator delete(void *p) noexcept { std::free(p); }
void operator delete(void *p, std::size_t) noexcept { std::free(p); }

namespace {

constexpr int32_t kBar = 4 * kPPQN;
constexpr int32_t kTracks = 8;
int failures = 0;

void check(bool ok, const char *what) {
    std::printf("  %s %s\n", ok ? "ok  " : "FAIL", what);
    if (!ok) ++failures;
}

void set(ParamSet &p, const char *name, float value) {
    const int32_t i = p.indexOf(name);
    if (i < 0) { std::fprintf(stderr, "no parameter %s\n", name); std::exit(1); }
    p.jump(i, p.def(i).unmap(value));
}

template <typename T> void prepare(T *u) {
    u->prepare(kSampleRate);
    u->reset();
    u->params().jumpAll();
}

void push(Engine &e, Mount m) {
    if (!e.mount(m)) { std::fprintf(stderr, "mount queue full\n"); std::exit(1); }
}

/** The song's machines, inserts and a master insert, queued for [deck] the way the host mounts them. */
void mountSong(Engine &e, int32_t deck) {
    static const char *kMachines[] = {"Genesis", "Hexbeat", "Reflux", "Ratio", "Trinity", "Filament", "Hammer", "Timber"};
    const int32_t base = deck * kRackCount;
    for (int32_t r = 0; r < kTracks; ++r) {
        Machine *m = MachineRegistry::create(kMachines[r]);
        prepare(m);
        Mount mount;
        mount.kind = Mount::Kind::Machine;
        mount.rack = base + r;
        mount.object = m;
        push(e, mount);
    }
    // Track 2's compressor ducked by the drums on track 0, within the deck.
    Effect *c = EffectRegistry::create("Compressor");
    prepare(c);
    set(c->params(), "sidechain", 1.0f);
    Mount fx;
    fx.kind = Mount::Kind::Effect;
    fx.rack = base + 2;
    fx.slot = 0;
    fx.object = c;
    push(e, fx);
    // A delay on the deck's master, so its master and tails are the deck's own.
    Effect *d = EffectRegistry::create("Delay");
    prepare(d);
    Mount ins;
    ins.kind = Mount::Kind::MasterInsert;
    ins.slot = 0;
    ins.deck = deck;
    ins.object = d;
    push(e, ins);
}

/** The song: two scenes of two bars, notes on every track and a lane on each clip. */
SongSnapshot *buildSnapshot(std::vector<std::shared_ptr<const Clip>> &keep) {
    auto *snap = new SongSnapshot();
    for (int64_t id : {1, 2}) {
        SceneInfo s;
        s.id = id;
        s.bars = 2;
        s.repeat = 1;
        s.ticksPerBar = kBar;
        snap->scenes.push_back(s);
    }
    snap->scenes[1].bpmOverride = 132.0f; // the tempo follows whichever deck leads
    snap->rackCount = kTracks;
    snap->clips.resize(static_cast<size_t>(kTracks) * snap->scenes.size());
    for (int32_t r = 0; r < kTracks; ++r) {
        for (int32_t sc = 0; sc < 2; ++sc) {
            auto c = std::make_shared<Clip>();
            c->rev = r * 10 + sc + 1;
            c->bars = 2;
            c->ticksPerBar = kBar;
            const int32_t base = (r < 2 ? 36 : 40 + (r * 5) % 24) + sc * 3;
            const int32_t step = r < 2 ? kBar / 16 : (r % 3 == 0 ? kBar / 2 : kBar / 8);
            const int32_t length = r % 3 == 0 ? kBar : step / 2;
            for (int32_t t = 0; t < 2 * kBar; t += step) {
                ClipNote n{};
                n.tick = t;
                n.length = length;
                n.pitch = static_cast<uint8_t>(base + (t / step) % 5);
                n.velocity = static_cast<uint8_t>(70 + ((t / step) * 13 + r * 7) % 50);
                c->notes.push_back(n);
            }
            Lane lane;
            lane.unit = Unit::Channel;
            lane.index = 0;
            lane.points = {{0, 0.9f}, {kBar, 0.5f}, {2 * kBar - 1, 0.85f}};
            c->lanes.push_back(lane);
            keep.push_back(c);
            snap->clips[static_cast<size_t>(r) * snap->scenes.size() + static_cast<size_t>(sc)] = c;
        }
    }
    return snap;
}

void mountSnapshot(Engine &e, int32_t deck, std::vector<std::shared_ptr<const Clip>> &keep) {
    Mount m;
    m.kind = Mount::Kind::Song;
    m.deck = deck;
    m.object = buildSnapshot(keep);
    push(e, m);
}

/** Renders [blocks] with the song loaded on deck 0, deck 1 or both, each playing from the top. */
/** The set mix for a render: song faders, and the performance effects held on a deck's master. */
struct Mix {
    float gain[2] = {1.0f, 1.0f};
    bool mute[2] = {false, false};
    /** Engine::setPerformDeck. */
    int32_t performDeck = -1;
    /** The deck whose master's performance effects hold a low kill and the pad's filter, or -1. */
    int32_t heldOn = -1;
};

/** Holds a low kill and the pad's filter on [p]. No echo, whose time follows the tempo. */
void holdPerform(ParamSet &p) {
    set(p, "killlow", 1.0f);
    set(p, "x", 0.3f);
}

/**
 * Both decks in clip mode, launching scenes and single clips on both every
 * beat for 16 beats: what the audio thread allocates while it does (nothing
 * is right), and the worst block against the worst of a stretch as long
 * with no launches.
 */
struct LaunchCost {
    int64_t allocs = 0;
    double steadyWorstUs = 0, launchWorstUs = 0;
};

LaunchCost launchCost() {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    for (int32_t d : {0, 1}) {
        e.decks[d].transport.setLauncher(true);
        e.decks[d].transport.setLaunchQuantise(kPPQN);
        e.decks[d].transport.launchScene(1);
        e.decks[d].transport.requestPlay(0);
    }
    // Two bars in, so every voice and tail has been used once.
    while (e.clock.blockEnd() < 2 * kBar) e.renderBlock(nullptr, scratch);
    auto timed = [&]() {
        const auto t0 = std::chrono::steady_clock::now();
        e.renderBlock(nullptr, scratch);
        return std::chrono::duration<double, std::micro>(std::chrono::steady_clock::now() - t0).count();
    };
    LaunchCost r;
    const int64_t steadyEnd = e.clock.blockEnd() + 16 * kPPQN;
    while (e.clock.blockEnd() < steadyEnd) r.steadyWorstUs = std::max(r.steadyWorstUs, timed());
    tCounting = true;
    for (int32_t beat = 0; beat < 16; ++beat) {
        const int64_t scene = beat % 2 == 0 ? 2 : 1;
        for (int32_t d : {0, 1}) {
            if (beat % 4 == 3) {
                for (int32_t t = 0; t < kTracks; t += 2) e.decks[d].transport.launchClip(t, scene);
            } else {
                e.decks[d].transport.launchScene(scene);
            }
        }
        const int64_t next = (e.clock.blockEnd() / kPPQN + 1) * kPPQN;
        while (e.clock.blockEnd() < next + kPPQN / 2) r.launchWorstUs = std::max(r.launchWorstUs, timed());
    }
    tCounting = false;
    r.allocs = tAllocs;
    for (Rack &rack : e.racks) {
        for (int32_t s = 0; s < kEffectSlots; ++s) delete rack.swapEffect(s, nullptr);
        delete rack.swapMachine(nullptr);
    }
    for (Engine::Deck &deck : e.decks) {
        for (int32_t s = 0; s < kMasterInsertSlots; ++s) delete deck.master.swapInsert(s, nullptr);
        delete deck.scheduler.swapSnapshot(nullptr);
    }
    return r;
}

std::vector<float> render(bool deck0, bool deck1, int32_t blocks, bool *deck1Quiet = nullptr, const Mix &mix = Mix()) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    if (deck0) { mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep); }
    if (deck1) { mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep); }
    e.landMounts();
    float scratch[kBlockFrames * 2];
    for (int32_t d = 0; d < 2; ++d) {
        e.decks[d].faderGain.store(mix.gain[d]);
        e.decks[d].faderMute.store(mix.mute[d]);
    }
    e.setPerformDeck.store(mix.performDeck);
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    // After the panic, which lets go of anything held.
    if (mix.heldOn >= 0) holdPerform(e.decks[mix.heldOn].master.perform.params());
    if (deck0) e.decks[0].transport.requestPlay(0);
    if (deck1) e.decks[1].transport.requestPlay(0);
    std::vector<float> out;
    out.reserve(static_cast<size_t>(blocks) * kBlockFrames * 2);
    for (int32_t b = 0; b < blocks; ++b) {
        e.renderBlock(nullptr, scratch);
        out.insert(out.end(), scratch, scratch + kBlockFrames * 2);
    }
    if (deck1Quiet != nullptr) *deck1Quiet = !e.decks[1].live;
    for (Rack &rack : e.racks) {
        for (int32_t s = 0; s < kEffectSlots; ++s) delete rack.swapEffect(s, nullptr);
        delete rack.swapMachine(nullptr);
    }
    for (Engine::Deck &deck : e.decks) {
        for (int32_t s = 0; s < kMasterInsertSlots; ++s) delete deck.master.swapInsert(s, nullptr);
        delete deck.scheduler.swapSnapshot(nullptr);
    }
    return out;
}

struct ChangeResult {
    int64_t end = -1;          // the tick deck 0's song ended on
    int64_t origin = -1;       // deck 1's first scene's origin
    int64_t firstNoteBlockStart = -1, firstNoteBlockEnd = -1;
    bool deck0EndedBeforeNote = false;
    float bpmAtGlideEnd = 0.0f, bpmHalfWay = 0.0f, bpmAfterStart = 0.0f;
    int32_t state = 0;
    bool lead1 = false;
};

/**
 * Deck 0 plays the song (4 bars) with loop song on; deck 1 follows it with
 * [offset] ticks and a glide of [glide] ticks to its own 100 bpm.
 */
ChangeResult change(int64_t offset, int64_t glide, int32_t from = 0, int32_t to = 1) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    if (to == 0) e.clock.requestSongTempo(100.0f);
    else e.decks[to].songTempo.store(100.0f);
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    e.setFollow(to, from, offset, glide);
    e.decks[from].transport.requestPlay(0);
    ChangeResult r;
    const uint32_t before = e.racks[to * kRackCount].clipPlayer.notesOn();
    int64_t glideEnd = -1;
    for (int32_t b = 0; b < 20000; ++b) {
        const bool deck0Was = e.deckPlaying(from);
        e.renderBlock(nullptr, scratch);
        if (deck0Was && !e.deckPlaying(from) && r.end < 0) r.end = e.clock.blockEnd();
        if (r.origin < 0 && e.deckPlaying(to)) {
            r.origin = -e.decks[to].scheduler.songTickOffset();
            glideEnd = r.origin + glide;
        }
        if (r.firstNoteBlockStart < 0 && e.racks[to * kRackCount].clipPlayer.notesOn() != before) {
            r.firstNoteBlockStart = e.clock.blockStart();
            r.firstNoteBlockEnd = e.clock.blockEnd();
            r.deck0EndedBeforeNote = !e.deckPlaying(from) || offset < 0;
        }
        if (r.origin >= 0 && r.bpmAfterStart == 0.0f && e.clock.blockStart() > r.origin) r.bpmAfterStart = e.clock.bpm();
        if (glide > 0 && glideEnd >= 0) {
            if (r.bpmHalfWay == 0.0f && e.clock.blockStart() >= r.origin + glide / 2) r.bpmHalfWay = e.clock.bpm();
            if (r.bpmAtGlideEnd == 0.0f && e.clock.blockStart() >= glideEnd) r.bpmAtGlideEnd = e.clock.bpm();
        }
        if (r.firstNoteBlockStart >= 0 && r.end >= 0 && (glide == 0 || r.bpmAtGlideEnd != 0.0f) &&
            r.bpmAfterStart != 0.0f) break;
    }
    r.state = e.decks[to].followState.load();
    r.lead1 = e.decks[to].scheduler.leadsTempo();
    for (Rack &rack : e.racks) {
        for (int32_t s = 0; s < kEffectSlots; ++s) delete rack.swapEffect(s, nullptr);
        delete rack.swapMachine(nullptr);
    }
    for (Engine::Deck &deck : e.decks) {
        for (int32_t s = 0; s < kMasterInsertSlots; ++s) delete deck.master.swapInsert(s, nullptr);
        delete deck.scheduler.swapSnapshot(nullptr);
    }
    return r;
}

/** Frees what an engine of these tests mounted. */
void unmountAll(Engine &e) {
    for (Rack &rack : e.racks) {
        for (int32_t s = 0; s < kEffectSlots; ++s) delete rack.swapEffect(s, nullptr);
        delete rack.swapMachine(nullptr);
    }
    for (Engine::Deck &deck : e.decks) {
        for (int32_t s = 0; s < kMasterInsertSlots; ++s) delete deck.master.swapInsert(s, nullptr);
        delete deck.scheduler.swapSnapshot(nullptr);
    }
}

struct JumpResult {
    int64_t end = -1;       // the block deck 0 stopped in ends here
    int64_t origin = -1;    // deck 1's starting scene's origin
    int64_t scene = 0;      // the id of the scene deck 1 started at
    float bpmBefore = 0.0f, bpmAfterStart = 0.0f, bpmHalfWay = 0.0f, bpmAtGlideEnd = 0.0f;
    int32_t state = 0;
};

/**
 * A jump: deck 0 holds its first scene (loop scene on, so its song never
 * ends by itself) and [armAt] ticks in, deck 1 is armed to jump in at its
 * second scene (id 2, 132 bpm) with [offset] and a tempo glide of [glide].
 * With [holdScene] off deck 0 plays on through its scenes, looping its song.
 * With [render] the arming is put aside as for an export, disarmed during
 * it as the app may, and put back. With [gapScene] 0 or more it's armed
 * again for that scene once deck 0 has ended, in the gap.
 */
JumpResult jumpChange(int64_t offset, int64_t armAt, int64_t glide = 0, bool holdScene = true, bool render = false,
                      int32_t gapScene = -1) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    e.decks[1].songTempo.store(100.0f);
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    e.decks[0].transport.setLoopScene(holdScene);
    e.decks[0].transport.setLoopSong(true);
    e.decks[0].transport.requestPlay(0);
    JumpResult r;
    bool armed = false;
    for (int32_t b = 0; b < 20000; ++b) {
        if (!armed && e.clock.blockStart() >= armAt && e.deckPlaying(0)) {
            e.setFollow(1, 0, offset, glide, 1);
            if (render) {
                const Engine::HeldChanges held = e.holdChanges();
                e.setFollow(1, -1, 0, 0);
                e.restoreChanges(held);
            }
            armed = true;
            r.bpmBefore = e.clock.bpm();
        }
        if (gapScene >= 0 && r.end >= 0 && !e.deckPlaying(1)) {
            e.setFollow(1, 0, offset, glide, gapScene);
            gapScene = -1;
        }
        const bool deck0Was = e.deckPlaying(0);
        e.renderBlock(nullptr, scratch);
        if (deck0Was && !e.deckPlaying(0) && r.end < 0) r.end = e.clock.blockEnd();
        if (r.origin < 0 && e.deckPlaying(1)) {
            r.scene = e.decks[1].scheduler.currentSceneId();
            SceneScheduler &s1 = e.decks[1].scheduler;
            r.origin = s1.songTickAtStartOf(Transport::kCurrentScene) - s1.songTickOffset();
        }
        if (r.origin >= 0 && r.bpmAfterStart == 0.0f && e.clock.blockStart() > r.origin) r.bpmAfterStart = e.clock.bpm();
        if (r.origin >= 0 && r.bpmHalfWay == 0.0f && e.clock.blockStart() >= r.origin + glide / 2) r.bpmHalfWay = e.clock.bpm();
        if (r.origin >= 0 && r.bpmAtGlideEnd == 0.0f && e.clock.blockStart() >= r.origin + glide) r.bpmAtGlideEnd = e.clock.bpm();
        if (r.end >= 0 && r.bpmAfterStart != 0.0f && r.bpmAtGlideEnd != 0.0f) break;
    }
    r.state = e.decks[1].followState.load();
    unmountAll(e);
    return r;
}


/**
 * The app's way into a song started by hand: deck 1 plays beside deck 0,
 * becomes the open deck with its second scene queued, and deck 0, its song
 * looped, is set to stop at the end of its scene.
 */
struct TakeOver {
    int64_t end = -1;
    int64_t nextScene = 0;
    bool deck1Plays = false;
};

TakeOver takeOver() {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    e.decks[0].transport.setLoopSong(true);
    e.decks[0].transport.requestPlay(0);
    e.decks[1].transport.requestPlay(0);
    TakeOver r;
    bool swapped = false;
    for (int32_t b = 0; b < 20000; ++b) {
        if (!swapped && e.clock.blockStart() >= kPPQN && e.deckPlaying(0) && e.deckPlaying(1)) {
            e.setOpenDeck(1);
            e.setLeadDeck(1);
            e.decks[1].transport.queueScene(1);
            e.decks[0].transport.setStopAtEnd(true);
            swapped = true;
        }
        const bool deck0Was = e.deckPlaying(0);
        e.renderBlock(nullptr, scratch);
        if (deck0Was && !e.deckPlaying(0) && r.end < 0) r.end = e.clock.blockEnd();
        if (e.clock.blockStart() > 2 * kBar + kPPQN) {
            r.nextScene = e.decks[1].scheduler.currentSceneId();
            break;
        }
    }
    r.deck1Plays = e.deckPlaying(1) && e.openDeck == 1;
    unmountAll(e);
    return r;
}

struct StopResult {
    bool started = false, stopped = false, kept = false, restarted = false;
};

/**
 * An overlap under way, then the set stops: by the app ([midiClock] false)
 * before its poll saw the change, or by MIDI clock in after the app's swap.
 * A change that has started is done: deck 1 stays open and leading, and a
 * start plays it.
 */
StopResult stopKeepsChange(bool midiClock) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    e.setFollow(1, 0, -2 * kBar, 0);
    e.decks[0].transport.requestPlay(0);
    StopResult r;
    for (int32_t b = 0; b < 20000 && !r.started; ++b) {
        e.renderBlock(nullptr, scratch);
        r.started = e.deckPlaying(1) && e.deckPlaying(0);
    }
    if (midiClock) {
        // The app's swap, then the clock stops while deck 0 still plays out.
        e.setOpenDeck(1);
        e.setLeadDeck(1);
        e.renderBlock(nullptr, scratch);
        e.transport.setExternalSync(true);
        e.pushClock({e.framesOut.load(), 0xfc, 0, 0});
    } else {
        e.cancelFollows();
        e.decks[0].transport.requestStop();
        e.decks[1].transport.requestStop();
    }
    for (int32_t b = 0; b < 3; ++b) e.renderBlock(nullptr, scratch);
    r.stopped = !e.deckPlaying(0) && !e.deckPlaying(1);
    r.kept = (e.decks[1].followState.load() & Engine::kFollowStarted) != 0 && e.openDeck == 1 &&
             e.leadDeck == 1 && (midiClock || e.decks[1].scheduler.leadsTempo());
    if (midiClock) {
        e.pushClock({e.framesOut.load(), 0xfa, 0, 0});
    } else {
        // The app completes the change at its next poll, then plays.
        e.setOpenDeck(1);
        e.setLeadDeck(1);
        e.renderBlock(nullptr, scratch);
        e.decks[1].transport.requestPlay(0);
    }
    for (int32_t b = 0; b < 3; ++b) e.renderBlock(nullptr, scratch);
    r.restarted = e.deckPlaying(1) && !e.deckPlaying(0) && e.openDeck == 1;
    unmountAll(e);
    return r;
}

/**
 * Song mode with the queued song already playing, started by hand in clip
 * mode: armed, it carries on where it is and takes over at deck 0's end,
 * which comes though deck 0's song loops.
 */
struct ArmedPlaying {
    int64_t originBefore = -1, originAfter = -2, end = -1;
    bool deck1Plays = false, open1 = false, lead1 = false, started = false;
};

ArmedPlaying armedWhilePlaying() {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    e.decks[0].transport.setLoopSong(true);
    e.decks[0].transport.requestPlay(0);
    ArmedPlaying r;
    bool armed = false;
    for (int32_t b = 0; b < 40000; ++b) {
        if (!e.deckPlaying(1) && e.clock.blockStart() >= kBar) e.decks[1].transport.requestPlay(0);
        if (!armed && e.deckPlaying(1) && e.clock.blockStart() >= kBar + kPPQN) {
            r.originBefore = -e.decks[1].scheduler.songTickOffset();
            e.setFollow(1, 0, 0, 0);
            armed = true;
        }
        const bool deck0Was = e.deckPlaying(0);
        e.renderBlock(nullptr, scratch);
        if (armed && deck0Was && !e.deckPlaying(0) && r.end < 0) r.end = e.clock.blockEnd();
        if (r.end >= 0 && e.clock.blockStart() > r.end + kPPQN) break;
    }
    r.originAfter = -e.decks[1].scheduler.songTickOffset();
    r.deck1Plays = e.deckPlaying(1);
    r.open1 = e.openDeck == 1;
    r.lead1 = e.leadDeck == 1;
    r.started = (e.decks[1].followState.load() & Engine::kFollowStarted) != 0;
    unmountAll(e);
    return r;
}

/**
 * Clip mode, both songs launched by hand, then song mode: deck 1 takes over at
 * deck 0's end. Deck 0 stops and a song is queued on it again, then a tapped
 * scene changes into it at the end of deck 1's scene, from that scene.
 */
struct HandRequeue {
    bool tookOver = false, oldStopped = false, idle = false, launchesIdle = false, waited = false;
    int64_t sceneEnd = -1, started = -1, startScene = -1;
    int32_t open = -1;
};

HandRequeue handTakeOverRequeue() {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    for (int32_t d : {0, 1}) {
        e.decks[d].transport.setLauncher(true);
        e.decks[d].transport.setLaunchQuantise(kPPQN);
    }
    e.decks[0].transport.launchScene(1);
    e.decks[0].transport.requestPlay(0);
    for (int32_t b = 0; b < 4; ++b) e.renderBlock(nullptr, scratch);
    // The second song's second scene, by hand.
    e.decks[1].transport.launchScene(2);
    e.decks[1].transport.requestPlay(0);
    while (e.clock.blockEnd() < kBar + kBar / 2) e.renderBlock(nullptr, scratch);
    // Song mode: both hand back to their scenes, and the app arms the change.
    for (int32_t d : {0, 1}) e.decks[d].transport.setLauncher(false);
    while (e.clock.blockEnd() < 2 * kBar + kBar / 2) e.renderBlock(nullptr, scratch);
    e.setFollow(1, 0, 0, 0);
    HandRequeue r;
    for (int32_t b = 0; b < 40000 && (e.decks[1].followState.load() & Engine::kFollowStarted) == 0; ++b) {
        e.renderBlock(nullptr, scratch);
    }
    r.tookOver = (e.decks[1].followState.load() & Engine::kFollowStarted) != 0 && e.openDeck == 1;
    // The app's complete, then the old song unloads once it has stopped.
    e.setOpenDeck(1);
    e.setLeadDeck(1);
    for (int32_t b = 0; b < 4000 && e.deckPlaying(0); ++b) e.renderBlock(nullptr, scratch);
    r.oldStopped = !e.deckPlaying(0);
    e.setFollow(1, -1, 0, 0);
    e.decks[0].transport.requestStop();
    for (int32_t b = 0; b < 4; ++b) e.renderBlock(nullptr, scratch);
    // A song queued on the freed deck, armed after deck 1's.
    mountSnapshot(e, 0, keep);
    e.setFollow(0, 1, 0, 0);
    for (int32_t b = 0; b < 4; ++b) e.renderBlock(nullptr, scratch);
    r.idle = !e.deckPlaying(0) && !e.decks[0].transport.isPlayingForUi() && e.decks[1].transport.isPlayingForUi() &&
             e.deckPlaying(1) && e.decks[0].followState.load() == 0;
    r.launchesIdle = true;
    const int64_t none = Transport::packLaunch(Transport::kNoScene, Transport::kNoScene, 0);
    for (int32_t t = 0; t < kTracks; ++t) r.launchesIdle = r.launchesIdle && e.decks[0].transport.launchState(t) == none;
    // A tap on its first scene: it comes in there at the end of deck 1's scene.
    e.setFollow(0, 1, 0, 0, 0);
    for (int32_t b = 0; b < 40000; ++b) {
        const int64_t end = e.decks[1].scheduler.sceneEndTick();
        if (end >= 0 && e.deckPlaying(1)) r.sceneEnd = end;
        e.renderBlock(nullptr, scratch);
        if ((e.decks[0].followState.load() & Engine::kFollowStarted) != 0) {
            r.started = e.clock.blockEnd();
            r.startScene = e.decks[0].scheduler.currentSceneId();
            break;
        }
    }
    r.waited = r.sceneEnd >= 0 && r.started >= r.sceneEnd && r.started <= r.sceneEnd + kPPQN / 4;
    r.open = e.openDeck;
    unmountAll(e);
    return r;
}

struct HandGlide {
    float before = 0.0f, halfWay = 0.0f, atEnd = 0.0f, afterJump = 0.0f;
    bool lead1 = false;
    bool open0 = false;
    bool recorded1 = false;
};

/**
 * Both decks playing, deck 0 leading at its song tempo and deck 1's song at
 * 100 bpm. A hand over by hand to deck 1 glides over [glide] ticks, 0 jumps.
 */
HandGlide handGlide(int64_t glide) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    e.clock.requestSongTempo(120.0f);
    e.decks[1].songTempo.store(100.0f);
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    e.decks[0].transport.requestPlay(0);
    for (int32_t b = 0; b < 4; ++b) e.renderBlock(nullptr, scratch);
    e.decks[1].transport.requestPlay(0);
    for (int32_t b = 0; b < 4; ++b) e.renderBlock(nullptr, scratch);
    HandGlide r;
    r.before = e.clock.bpm();
    // Both playing and armed: a note played on deck 1's third track is recorded against its engine rack.
    e.transport.setRecordArmed(true);
    seq::RecordedEvent ev;
    while (e.recordQueue.pop(ev)) {}
    e.onModifiedNote(kRackCount + 2, 0x90, 126, 3);
    while (e.recordQueue.pop(ev)) {
        if (ev.p1 == 126 && ev.p2 == 3) r.recorded1 = ev.rack == kRackCount + 2 && ev.tickInIteration == e.decks[1].scheduler.rackTick(2);
    }
    e.transport.setRecordArmed(false);
    e.setLeadDeck(1, glide);
    e.renderBlock(nullptr, scratch);
    const int64_t from = e.clock.blockStart();
    if (glide == 0) r.afterJump = e.clock.bpm();
    for (int32_t b = 0; b < 20000 && glide > 0; ++b) {
        e.renderBlock(nullptr, scratch);
        if (r.halfWay == 0.0f && e.clock.blockStart() >= from + glide / 2) r.halfWay = e.clock.bpm();
        if (e.clock.blockStart() >= from + glide + kPPQN / 4) { r.atEnd = e.clock.bpm(); break; }
    }
    r.lead1 = e.decks[1].scheduler.leadsTempo() && !e.decks[0].scheduler.leadsTempo();
    // The tempo only: the set's transport stays with deck 0.
    const int64_t clicks = e.clicksSounded;
    e.decks[0].master.params().jump(MasterBus::ClickOn, 1.0f);
    for (int32_t b = 0; b < 2000; ++b) e.renderBlock(nullptr, scratch);
    r.open0 = e.openDeck == 0 && e.openDeckNow.load() == 0 && e.leadDeck == 1 && e.clicksSounded > clicks;
    for (Rack &rack : e.racks) {
        for (int32_t s = 0; s < kEffectSlots; ++s) delete rack.swapEffect(s, nullptr);
        delete rack.swapMachine(nullptr);
    }
    for (Engine::Deck &deck : e.decks) {
        for (int32_t s = 0; s < kMasterInsertSlots; ++s) delete deck.master.swapInsert(s, nullptr);
        delete deck.scheduler.swapSnapshot(nullptr);
    }
    return r;
}

/** MIDI out from the transport, drained each block: start, continue and stop counts and the widest gap between clock pulses. */
struct MidiSeen {
    int32_t starts = 0, continues = 0, stops = 0;
    int64_t lastPulse = -1, widestGap = 0;
    void drain(Engine &e) {
        MidiOutEvent ev;
        while (e.midiOut.pop(ev)) {
            if (ev.rack != 0xff) continue;
            if (ev.status == 0xfa) ++starts;
            if (ev.status == 0xfb) ++continues;
            if (ev.status == 0xfc) ++stops;
            if (ev.status == 0xf8) {
                if (lastPulse >= 0) widestGap = std::max(widestGap, ev.frame - lastPulse);
                lastPulse = ev.frame;
            }
        }
    }
};

/**
 * The set's transport after a change into deck 1, two beats after deck 0's
 * end so the two songs' bar lines differ: the metronome counts deck 1's
 * bars, MIDI clock out runs through without a stop or start, clock in and
 * a stop reach both decks, a count-in plays on deck 1 and recording takes
 * its tracks.
 */
bool setTransport(int64_t songEnd) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    e.decks[1].songTempo.store(100.0f);
    e.transport.setClockOut(true);
    // The click on deck 0's master, as the app sets it on the open song's, on the bar.
    e.decks[0].master.params().jump(MasterBus::ClickOn, 1.0f);
    e.decks[0].master.params().jump(MasterBus::ClickDiv, 0.0f);
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    const int64_t gap = 2 * kPPQN;
    e.setFollow(1, 0, gap, 0);
    e.decks[0].transport.requestPlay(0);
    MidiSeen midi;
    std::vector<int64_t> bars;
    int64_t clicks = 0, origin = -1;
    for (int32_t b = 0; b < 40000; ++b) {
        e.renderBlock(nullptr, scratch);
        midi.drain(e);
        if (e.clicksSounded != clicks) { clicks = e.clicksSounded; bars.push_back(e.lastBarClick); }
        if (origin < 0 && e.deckPlaying(1)) origin = -e.decks[1].scheduler.songTickOffset();
        if (origin >= 0 && e.clock.blockStart() > origin + 3 * kBar + kBar / 2) break;
    }
    bool deck0Bars = !bars.empty(), deck1Bars = true;
    int32_t after = 0;
    for (int64_t t : bars) {
        // Through the gap the click goes on with deck 0's bars.
        if (t < origin) deck0Bars = deck0Bars && t % kBar == 0 && (t < songEnd || (t - songEnd) % kBar == 0);
        else { deck1Bars = deck1Bars && (t - origin) % kBar == 0; ++after; }
    }
    std::printf("  set: deck 1 from %lld, %zu bar clicks, %d after; MIDI %d start %d stop, widest pulse gap %lld frames\n",
                (long long)origin, bars.size(), after, midi.starts, midi.stops, (long long)midi.widestGap);
    check(origin == songEnd + gap && e.openDeck == 1, "a change makes deck 1 the open deck");
    check(deck0Bars && deck1Bars && after >= 4 && bars.back() >= origin + 3 * kBar,
          "the metronome counts deck 0's bars, then deck 1's from its first tick");
    check(midi.starts == 1 && midi.stops == 0 && midi.continues == 0 && midi.widestGap > 0 && midi.widestGap <= 1300,
          "MIDI clock out runs through the change without a stop or start");

    // MIDI clock in: stop stops the set, start starts the open deck.
    e.transport.setExternalSync(true);
    e.pushClock({e.framesOut.load(), 0xfc, 0, 0});
    for (int32_t b = 0; b < 3; ++b) { e.renderBlock(nullptr, scratch); midi.drain(e); }
    const bool clockStopped = !e.deckPlaying(0) && !e.deckPlaying(1) && midi.stops == 1;
    e.pushClock({e.framesOut.load(), 0xfa, 0, 0});
    for (int32_t b = 0; b < 3; ++b) { e.renderBlock(nullptr, scratch); midi.drain(e); }
    const bool clockStarted = e.deckPlaying(1) && !e.deckPlaying(0) && midi.starts == 2;
    check(clockStopped && clockStarted, "MIDI clock in stops the set and starts the open deck");
    e.transport.setExternalSync(false);

    // The app's stop: both decks, one MIDI stop.
    e.cancelFollows();
    e.decks[0].transport.requestStop();
    e.decks[1].transport.requestStop();
    for (int32_t b = 0; b < 3; ++b) { e.renderBlock(nullptr, scratch); midi.drain(e); }
    check(!e.deckPlaying(1) && midi.stops == 2, "a set stop sends MIDI stop once");

    // Record armed with a bar's count-in, played on deck 1.
    e.transport.setRecordArmed(true);
    e.transport.setCountInBars(1);
    const uint32_t notesBefore = e.racks[kRackCount].clipPlayer.notesOn();
    e.decks[1].transport.requestPlay(0);
    e.renderBlock(nullptr, scratch);
    midi.drain(e);
    const bool counting = e.transport.countInRemaining() > 0 && midi.starts == 3;
    bool silentWhileCounting = true;
    int32_t guard = 0;
    while (e.transport.countInRemaining() > 0 && guard++ < 20000) {
        silentWhileCounting = silentWhileCounting && e.racks[kRackCount].clipPlayer.notesOn() == notesBefore;
        e.renderBlock(nullptr, scratch);
    }
    for (int32_t b = 0; b < 400; ++b) e.renderBlock(nullptr, scratch);
    check(counting && silentWhileCounting && e.racks[kRackCount].clipPlayer.notesOn() != notesBefore,
          "a count-in plays on the open deck before its song starts");

    seq::RecordedEvent ev;
    while (e.recordQueue.pop(ev)) {}
    e.onModifiedNote(0, 0x90, 127, 1);              // deck 0's first track: not the open song
    e.onModifiedNote(kRackCount, 0x90, 127, 1);     // deck 1's
    int32_t found = 0;
    bool right = true;
    while (e.recordQueue.pop(ev)) {
        if (ev.p1 != 127 || ev.p2 != 1) continue;
        ++found;
        right = right && ev.rack == kRackCount && ev.tickInIteration == e.decks[1].scheduler.rackTick(0);
    }
    check(found == 1 && right, "recording takes the open deck's tracks, by engine rack");

    for (Rack &rack : e.racks) {
        for (int32_t s = 0; s < kEffectSlots; ++s) delete rack.swapEffect(s, nullptr);
        delete rack.swapMachine(nullptr);
    }
    for (Engine::Deck &deck : e.decks) {
        for (int32_t s = 0; s < kMasterInsertSlots; ++s) delete deck.master.swapInsert(s, nullptr);
        delete deck.scheduler.swapSnapshot(nullptr);
    }
    return failures == 0;
}

float peakOf(const std::vector<float> &v) {
    float p = 0.0f;
    for (float x : v) p = std::fmax(p, std::fabs(x));
    return p;
}

} // namespace

/**
 * The click through a two bar gap: it keeps counting bars from deck 0's
 * end as if its song went on, then deck 1's from its first tick.
 */
bool gapClicks(int64_t songEnd) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    e.decks[0].master.params().jump(MasterBus::ClickOn, 1.0f);
    e.decks[0].master.params().jump(MasterBus::ClickDiv, 0.0f);
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    const int64_t gap = 2 * kBar;
    e.setFollow(1, 0, gap, 0);
    e.decks[0].transport.requestPlay(0);
    std::vector<int64_t> bars;
    int64_t clicks = 0, origin = -1;
    for (int32_t b = 0; b < 60000; ++b) {
        e.renderBlock(nullptr, scratch);
        if (e.clicksSounded != clicks) { clicks = e.clicksSounded; bars.push_back(e.lastBarClick); }
        if (origin < 0 && e.deckPlaying(1)) origin = -e.decks[1].scheduler.songTickOffset();
        if (origin >= 0 && e.clock.blockStart() > origin + kBar + kBar / 2) break;
    }
    int32_t inGap = 0;
    bool onGrid = true;
    for (int64_t t : bars) {
        if (t >= songEnd && t < origin) { ++inGap; onGrid = onGrid && (t - songEnd) % kBar == 0; }
    }
    const bool deck1 = std::find(bars.begin(), bars.end(), origin) != bars.end() &&
                       std::find(bars.begin(), bars.end(), origin + kBar) != bars.end();
    std::printf("  gap: deck 1 from %lld, %d bar clicks in the gap\n", (long long)origin, inGap);
    return origin == songEnd + gap && inGap == 2 && onGrid && deck1;
}

// deck_link_test.cpp includes this file for its helpers, without its main.

struct FreezeResult {
    std::string error;
    Engine::FreezeRender render;
    bool otherStillPlaying = false;
    /** With [armed]: nothing started or moved, and the change is still armed after. */
    bool untouched = false, armedAfter = false;
};

/**
 * Freezes track 2 (its compressor keyed from track 0) in scene 1 of the song
 * on deck [deck]. [both] loads the song on both decks; [openDeck] makes that
 * deck the open one first, as after a change; [otherPlaying] has the other
 * deck playing, which the freeze must refuse.
 */
FreezeResult freezeOn(int32_t deck, bool both, int32_t openDeck = 0, bool otherPlaying = false, bool armed = false) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    for (int32_t d = 0; d < kDeckCount; ++d) {
        if (d != deck && !both) continue;
        mountSong(e, d); e.landMounts(); mountSnapshot(e, d, keep);
    }
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    if (openDeck != 0) {
        e.setOpenDeck(openDeck);
        e.setLeadDeck(openDeck);
        e.renderBlock(nullptr, scratch);
        e.renderBlock(nullptr, scratch);
        if (e.openDeck != openDeck) { unmountAll(e); return FreezeResult{"the open deck didn't move", {}, false}; }
    }
    const int32_t other = 1 - deck;
    if (otherPlaying) {
        e.decks[other].transport.requestPlay(0);
        for (int32_t b = 0; b < 8; ++b) e.renderBlock(nullptr, scratch);
    }
    // The other deck armed to follow this one's end, with a bar's glide, as a queued change waits.
    if (armed) {
        e.setFollow(other, deck, 0, kBar);
        e.renderBlock(nullptr, scratch);
    }
    FreezeResult r;
    r.error = e.freezeRender(deck * kRackCount + 2, 1, 2.0f, r.render);
    if (otherPlaying) {
        e.renderBlock(nullptr, scratch);
        r.otherStillPlaying = e.deckPlaying(other);
    }
    if (armed) {
        for (int32_t b = 0; b < 4; ++b) e.renderBlock(nullptr, scratch);
        r.untouched = e.decks[other].followState.load() == 0 && e.openDeck == openDeck && e.leadDeck == openDeck &&
                      !e.deckPlaying(other);
        r.armedAfter = e.decks[other].follow.load() != 0;
    }
    unmountAll(e);
    return r;
}

/**
 * A freeze of deck 0's track 2 played back frozen, captured at the rack's
 * dry tap, with the set's transpose at [shift] semitones (on both the
 * channel's transpose and frozenshift, as the app pushes it). [fromShifted]
 * freezes with the shift already set, which must render as without it.
 */
struct PitchRun {
    std::string error;
    Engine::FreezeRender render;
    std::vector<float> heard;
    int64_t firstFrozen = -1; // the frame the frozen audio starts at in [heard]
    bool allFinite = true;
};

PitchRun frozenPitch(int32_t shift, bool fromShifted, int32_t blocks) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    Rack &r = e.racks[2];
    auto shiftTo = [&r](int32_t st) {
        r.setParam(Unit::Channel, Rack::Transpose, static_cast<float>(st + 48) / 96.0f, true);
        r.setParam(Unit::Channel, Rack::FrozenShift, static_cast<float>(st + 48) / 96.0f, true);
    };
    if (fromShifted) shiftTo(shift);
    PitchRun out;
    out.error = e.freezeRender(2, 1, 2.0f, out.render);
    if (!out.error.empty()) { unmountAll(e); return out; }
    shiftTo(shift);
    auto clip = std::make_shared<FrozenClip>();
    clip->left = out.render.left;
    clip->right = out.render.right;
    clip->frames = static_cast<int32_t>(out.render.clipFrames);
    clip->bpm = out.render.bpm;
    clip->ticks = static_cast<int32_t>(out.render.ticks);
    clip->tail = static_cast<int32_t>(out.render.left.size()) - clip->frames;
    auto *set = new FrozenSet();
    set->entries.push_back({1, clip});
    Mount m;
    m.kind = Mount::Kind::Frozen;
    m.rack = 2;
    m.object = set;
    push(e, m);
    e.landMounts();
    Transport &t = e.decks[0].transport;
    t.setLoopScene(true);
    t.requestPlay(0);
    r.tapDry = true;
    for (int32_t b = 0; b < blocks; ++b) {
        e.renderBlock(nullptr, scratch);
        if (out.firstFrozen < 0 && r.frozenActive()) out.firstFrozen = static_cast<int64_t>(out.heard.size());
        if (out.firstFrozen >= 0) {
            for (int32_t i = 0; i < kBlockFrames; ++i) {
                out.heard.push_back(r.dryL[i]);
                out.allFinite = out.allFinite && std::isfinite(r.dryL[i]) && std::isfinite(r.dryR[i]);
            }
        }
    }
    r.tapDry = false;
    t.requestStop();
    e.renderBlock(nullptr, scratch);
    delete r.swapFrozen(nullptr);
    unmountAll(e);
    return out;
}

/** Sign changes per frame, a rough pitch measure. */
double crossings(const std::vector<float> &x, size_t from, size_t to) {
    int64_t n = 0;
    for (size_t i = from + 1; i < to && i < x.size(); ++i) n += (x[i - 1] < 0.0f) != (x[i] < 0.0f);
    return static_cast<double>(n) / static_cast<double>(std::max<size_t>(1, std::min(to, x.size()) - from));
}

bool sameRender(const Engine::FreezeRender &a, const Engine::FreezeRender &b) {
    return a.clipFrames == b.clipFrames && a.ticks == b.ticks && a.bpm == b.bpm && a.left.size() == b.left.size() &&
           a.right.size() == b.right.size() && !a.left.empty() &&
           std::memcmp(a.left.data(), b.left.data(), a.left.size() * sizeof(float)) == 0 &&
           std::memcmp(a.right.data(), b.right.data(), a.right.size() * sizeof(float)) == 0;
}

struct DropResult {
    int64_t expected = -1; // the tick the clips should stop on
    int64_t stopped[kTracks] = {};
    bool allStopped = false, stillRolling = false, late = false;
};

/**
 * Deck 1 in clip mode with q: a beat plays scene 1, then is dropped a bar
 * and a quarter in: on the next line, or at the end of the loop.
 */
DropResult drop(int32_t mode) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    Transport &t = e.decks[1].transport;
    t.setLauncher(true);
    t.setLaunchQuantise(kPPQN);
    t.launchScene(1);
    t.requestPlay(0);
    const Launcher &l = e.decks[1].scheduler.launchState();
    while (e.clock.blockEnd() < kBar + kBar / 4) e.renderBlock(nullptr, scratch);
    DropResult r;
    t.requestDrop(mode);
    e.renderBlock(nullptr, scratch);
    // The request is taken at the start of the block just rendered.
    const int64_t at = e.clock.blockStart();
    if (mode == Transport::kDropLine) {
        r.expected = (at + kPPQN - 1) / kPPQN * kPPQN;
    } else {
        const int64_t cycle = l.cycle(0), origin = l.origin(0);
        r.expected = origin + ((at - origin) / cycle + 1) * cycle;
    }
    for (int32_t b = 0; b < 4000 && l.anyPlaying(); ++b) {
        e.renderBlock(nullptr, scratch);
        for (int32_t rack = 0; rack < kTracks; ++rack) {
            if (l.playing(rack)) r.late = r.late || e.clock.blockEnd() > r.expected + 1;
        }
    }
    r.allStopped = !l.anyPlaying() && !l.anyPending();
    for (int32_t rack = 0; rack < kTracks; ++rack) r.stopped[rack] = l.origin(rack);
    r.stillRolling = e.deckPlaying(1);
    unmountAll(e);
    return r;
}

struct DropOpen {
    bool openMoved = false, clickMoved = false, clicksAfter = false, recordedOnNew = false, oldStopped = false;
};

/**
 * Both decks playing in clip mode with the click on deck 0, the open song's.
 * The app drops the open song: its clips stop on the next line, deck 1 takes
 * the lead, then deck 0 stops once its clips have. The metronome and
 * recording go with deck 1.
 */
DropOpen dropOpen() {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    e.decks[0].master.params().jump(MasterBus::ClickOn, 1.0f);
    e.decks[0].master.params().jump(MasterBus::ClickDiv, 0.0f);
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    for (int32_t d : {0, 1}) {
        Transport &t = e.decks[d].transport;
        t.setLauncher(true);
        t.setLaunchQuantise(kPPQN);
        t.launchScene(1);
    }
    e.decks[0].transport.requestPlay(0);
    for (int32_t b = 0; b < 4; ++b) e.renderBlock(nullptr, scratch);
    e.decks[1].transport.requestPlay(0);
    while (e.clock.blockEnd() < kBar + kBar / 4) e.renderBlock(nullptr, scratch);

    DropOpen r;
    e.decks[0].transport.requestDrop(Transport::kDropLine);
    // The app's swap.
    e.setOpenDeck(1);
    e.setLeadDeck(1);
    e.renderBlock(nullptr, scratch);
    r.openMoved = e.openDeck == 1;
    r.clickMoved = e.decks[1].master.params().normalized(MasterBus::ClickOn) > 0.5f;
    const Launcher &l = e.decks[0].scheduler.launchState();
    for (int32_t b = 0; b < 4000 && (l.anyPlaying() || l.anyPending()); ++b) e.renderBlock(nullptr, scratch);
    e.decks[0].transport.requestStop();
    for (int32_t b = 0; b < 4; ++b) e.renderBlock(nullptr, scratch);
    r.oldStopped = !e.deckPlaying(0) && e.deckPlaying(1);
    const int64_t clicks = e.clicksSounded, from = e.clock.blockStart();
    while (e.clock.blockStart() < from + 2 * kBar + kBar / 2) e.renderBlock(nullptr, scratch);
    r.clicksAfter = e.clicksSounded >= clicks + 2;

    e.transport.setRecordArmed(true);
    seq::RecordedEvent ev;
    while (e.recordQueue.pop(ev)) {}
    e.onModifiedNote(0, 0x90, 125, 2);              // the dropped song's first track
    e.onModifiedNote(kRackCount, 0x90, 125, 2);     // the new open song's
    int32_t found = 0;
    bool right = true;
    while (e.recordQueue.pop(ev)) {
        if (ev.p1 != 125 || ev.p2 != 2) continue;
        ++found;
        right = right && ev.rack == kRackCount;
    }
    r.recordedOnNew = found == 1 && right;
    unmountAll(e);
    return r;
}


/** The samples of a float WAV, or empty if it isn't one. */
std::vector<float> readFloatWav(const std::string &path) {
    std::vector<float> out;
    FILE *f = std::fopen(path.c_str(), "rb");
    if (f == nullptr) return out;
    char riff[12];
    if (std::fread(riff, 1, 12, f) != 12 || std::memcmp(riff, "RIFF", 4) != 0) { std::fclose(f); return out; }
    bool isFloat = false;
    char id[4];
    uint32_t size = 0;
    while (std::fread(id, 1, 4, f) == 4 && std::fread(&size, 4, 1, f) == 1) {
        if (std::memcmp(id, "fmt ", 4) == 0) {
            std::vector<uint8_t> fmt(size);
            if (std::fread(fmt.data(), 1, size, f) != size) break;
            uint16_t tag = 0, bits = 0;
            std::memcpy(&tag, fmt.data(), 2);
            std::memcpy(&bits, fmt.data() + 14, 2);
            isFloat = (tag == 3 || tag == 0xFFFE) && bits == 32;
        } else if (std::memcmp(id, "data", 4) == 0) {
            if (!isFloat) break;
            out.resize(size / 4);
            if (std::fread(out.data(), 4, out.size(), f) != out.size()) out.clear();
            break;
        } else {
            std::fseek(f, size + (size & 1), SEEK_CUR);
        }
    }
    std::fclose(f);
    return out;
}

struct SetRecordResult {
    std::vector<float> heard, file;
    bool changed = false, stoppedAndStarted = false, gap = false;
    int64_t frames = 0;
    // What the file's header says while still recording, and what the writer had written then.
    int64_t headerFrames = 0, writtenThen = 0;
};

/** The frames a 32-bit float stereo WAV's header says it holds, read from the file as it is. */
int64_t wavHeaderFrames(const std::string &path) {
    FILE *f = std::fopen(path.c_str(), "rb");
    if (f == nullptr) return -1;
    uint8_t b[4] = {};
    const bool ok = std::fseek(f, 40, SEEK_SET) == 0 && std::fread(b, 1, 4, f) == 4;
    std::fclose(f);
    if (!ok) return -1;
    return static_cast<int64_t>(b[0] | (b[1] << 8) | (b[2] << 16) | (static_cast<uint32_t>(b[3]) << 24)) / 8;
}

/**
 * Records the set while deck 0's song changes straight into deck 1's, then a
 * stop and a start: the file is the set's output as rendered.
 */
SetRecordResult setRecordingAcrossChange() {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    e.decks[1].songTempo.store(100.0f);
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    e.setFollow(1, 0, 0, 0);

    SetRecordResult r;
    const int32_t bitsWere = EngineSettings::get().recordBits.load();
    EngineSettings::get().recordBits.store(32); // floats, so the file can be compared to the bit
    const std::string path = "/tmp/deck_test_set_" + std::to_string(static_cast<long>(getpid())) + ".wav";
    std::string error;
    if (!e.setRecorder.start(path, kSampleRate, Capture::FromMaster, error)) {
        std::printf("  set recording: %s\n", error.c_str());
        EngineSettings::get().recordBits.store(bitsWere);
        unmountAll(e);
        return r;
    }
    auto block = [&] {
        e.renderBlock(nullptr, scratch);
        r.heard.insert(r.heard.end(), scratch, scratch + kBlockFrames * 2);
        // Faster than real time, so let the writer keep up as a device would.
        while (e.setRecorder.pushed() - e.setRecorder.frames() > kSampleRate)
            std::this_thread::sleep_for(std::chrono::milliseconds(1));
    };
    for (int32_t b = 0; b < 64; ++b) block(); // stopped: silence is recorded too
    e.decks[0].transport.requestPlay(0);
    int64_t origin = -1;
    for (int32_t b = 0; b < 40000; ++b) {
        block();
        if (origin < 0 && e.deckPlaying(1)) origin = -e.decks[1].scheduler.songTickOffset();
        if (origin >= 0 && e.clock.blockStart() > origin + kBar) break;
    }
    r.changed = origin >= 0 && e.openDeck == 1;
    e.decks[e.openDeck].transport.requestStop();
    for (int32_t b = 0; b < 200; ++b) block();
    const bool stopped = !e.deckPlaying(e.openDeck);
    e.decks[e.openDeck].transport.requestPlay(0);
    for (int32_t b = 0; b < 400; ++b) block();
    r.stoppedAndStarted = stopped && e.deckPlaying(e.openDeck);
    r.writtenThen = e.setRecorder.frames();
    r.headerFrames = wavHeaderFrames(path);
    e.setRecorder.stop();
    r.gap = e.setRecorder.overflowed();
    r.frames = e.setRecorder.pushed();
    r.file = readFloatWav(path);
    std::remove(path.c_str());
    EngineSettings::get().recordBits.store(bitsWere);
    unmountAll(e);
    return r;
}

struct LatchMove {
    bool keptOnRetarget = false;
    bool movedParams = false;
    float worstA = 1.0f, worstB = 1.0f, peakB = 0.0f;
};

/**
 * A low kill and the pad latched on the set (deck 0's perform effects on the
 * set's output). The target moves to song A, which keeps them held, then to
 * song B, as the app moves them: let go on deck 0, the same held on deck 1.
 * After that each deck sounds as if B had held them all along.
 */
LatchMove moveLatch(int32_t blocks) {
    auto run = [&](bool move, std::vector<float> &outA, std::vector<float> &outB, LatchMove *m) {
        auto engine = std::make_unique<Engine>();
        Engine &e = *engine;
        e.wakeFloorUs = 0;
        std::vector<std::shared_ptr<const Clip>> keep;
        mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
        mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
        e.landMounts();
        float scratch[kBlockFrames * 2];
        e.panicFlag.store(true, std::memory_order_release);
        e.renderBlock(nullptr, scratch);
        if (move) {
            e.setPerformDeck.store(0);
            holdPerform(e.decks[0].master.perform.params());
        } else {
            holdPerform(e.decks[1].master.perform.params());
        }
        e.decks[0].transport.requestPlay(0);
        e.decks[1].transport.requestPlay(0);
        ParamSet &p0 = e.decks[0].master.perform.params();
        ParamSet &p1 = e.decks[1].master.perform.params();
        for (int32_t b = 0; b < blocks; ++b) {
            if (move && b == blocks / 8) e.setPerformDeck.store(-1); // the set to song A: same effects, own master
            if (move && b == blocks / 8 + 16 && m != nullptr)
                m->keptOnRetarget = p0.get(p0.indexOf("killlow")) > 0.5f;
            if (move && b == blocks / 4) {
                // Song A to song B: let go on A, hold the same on B.
                set(p0, "killlow", 0.0f);
                set(p0, "x", 0.5f);
                holdPerform(p1);
            }
            e.renderBlock(nullptr, scratch);
            outA.insert(outA.end(), e.decks[0].out, e.decks[0].out + kBlockFrames * 2);
            outB.insert(outB.end(), e.decks[1].out, e.decks[1].out + kBlockFrames * 2);
        }
        if (move && m != nullptr)
            m->movedParams = p0.get(p0.indexOf("killlow")) < 0.5f && p1.get(p1.indexOf("killlow")) > 0.5f;
        unmountAll(e);
    };
    LatchMove m;
    std::vector<float> refA, refB, a, b;
    run(false, refA, refB, nullptr);
    run(true, a, b, &m);
    // From half way, long after the move, for the filters to settle.
    const size_t from = refA.size() / 2;
    m.worstA = m.worstB = 0.0f;
    for (size_t i = from; i < refA.size() && i < a.size(); ++i) {
        m.worstA = std::fmax(m.worstA, std::fabs(a[i] - refA[i]));
        m.worstB = std::fmax(m.worstB, std::fabs(b[i] - refB[i]));
        m.peakB = std::fmax(m.peakB, std::fabs(refB[i]));
    }
    return m;
}

/**
 * An export of deck 0's song the way EngineHost::renderTargets drives it,
 * with the set stopped: [armed] arms deck 1 to follow with a bar's glide,
 * [hold] puts the changes aside for the render. Returns deck 0's own output.
 * [untouched] says nothing started or moved, [armedAfter] that the change
 * is still armed.
 */
std::vector<float> exportRender(bool armed, bool hold, bool &untouched, bool &armedAfter) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    e.decks[1].songTempo.store(100.0f);
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    if (armed) e.setFollow(1, 0, 0, kBar);
    for (int32_t b = 0; b < 4; ++b) e.renderBlock(nullptr, scratch);

    Engine::HeldChanges held;
    if (hold) held = e.holdChanges();
    Transport &t = e.decks[0].transport;
    t.setLoopSong(false);
    t.requestStop();
    e.renderBlock(nullptr, scratch);
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    t.requestPlay(0);
    std::vector<float> out;
    int32_t tail = 400;
    for (int32_t b = 0; b < 40000 && tail > 0; ++b) {
        e.renderBlock(nullptr, scratch);
        out.insert(out.end(), e.decks[0].out, e.decks[0].out + kBlockFrames * 2);
        if (!e.deckPlaying(0)) --tail;
    }
    t.requestStop();
    e.renderBlock(nullptr, scratch);
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    if (hold) e.restoreChanges(held);
    for (int32_t b = 0; b < 4; ++b) e.renderBlock(nullptr, scratch);
    untouched = e.decks[1].followState.load() == 0 && e.openDeck == 0 && e.leadDeck == 0 && !e.deckPlaying(1);
    armedAfter = e.decks[1].follow.load() != 0;
    unmountAll(e);
    return out;
}

struct Solo {
    std::vector<float> out;
    int64_t clicks = 0;
    float peak = 0.0f;
};

/**
 * One song alone on deck [d], made the open deck as the app does, with the
 * click on and a bar's count-in. Without [machines] the deck has its song
 * but no machine, so only the click sounds.
 */
Solo soloOn(int32_t d, bool machines, int32_t blocks) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    if (machines) { mountSong(e, d); e.landMounts(); }
    mountSnapshot(e, d, keep);
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    e.setOpenDeck(d);
    e.setLeadDeck(d);
    // Past the second the empty deck's tails would take to settle.
    for (int32_t b = 0; b < Engine::kQuietBlocks + 4; ++b) e.renderBlock(nullptr, scratch);
    e.decks[d].master.params().jump(MasterBus::ClickOn, 1.0f);
    e.decks[d].master.params().jump(MasterBus::ClickDiv, 0.0f);
    e.transport.setRecordArmed(true);
    e.transport.setCountInBars(1);
    e.decks[d].transport.requestPlay(0);
    Solo r;
    r.out.reserve(static_cast<size_t>(blocks) * kBlockFrames * 2);
    for (int32_t b = 0; b < blocks; ++b) {
        e.renderBlock(nullptr, scratch);
        r.out.insert(r.out.end(), scratch, scratch + kBlockFrames * 2);
    }
    r.clicks = e.clicksSounded;
    for (float v : r.out) r.peak = std::fmax(r.peak, std::fabs(v));
    seq::RecordedEvent ev;
    while (e.recordQueue.pop(ev)) {}
    unmountAll(e);
    return r;
}

/** An input effect that keeps the pitch of A4 in the tuning the engine gives it. */
class TuningProbe : public Effect {
  public:
    TuningProbe() { initParams(); }
    const char *typeName() const override { return "TuningProbe"; }
    const ParamDef *paramDefs(int32_t &count) const override { count = 0; return nullptr; }
    void prepare(int32_t) override {}
    void reset() override {}
    bool process(float *, float *, int32_t, bool stereoIn) override {
        hz = noteHz(69);
        return stereoIn;
    }
    float hz = 0.0f;
};

/** The input chain plays in the open song's tuning: deck 0's, then deck 1's once it's open. */
bool inputTuningFollowsOpen() {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    float octave[128];
    for (float &r : octave) r = 2.0f;
    e.decks[1].setSongTuning(octave);
    TuningProbe probe;
    e.inputFx[0] = &probe;
    float in[kBlockFrames * 2] = {}, scratch[kBlockFrames * 2];
    e.renderBlock(in, scratch);
    const float before = probe.hz;
    e.setOpenDeck(1);
    e.renderBlock(in, scratch);
    e.renderBlock(in, scratch);
    const float after = probe.hz;
    e.inputFx[0] = nullptr;
    std::printf("  input tuning: A4 %.1f Hz on deck 0, %.1f Hz with deck 1 open\n", before, after);
    return std::fabs(before - 440.0f) < 1e-3f && std::fabs(after - 880.0f) < 1e-3f;
}

#ifndef DECK_TEST_NO_MAIN
/**
 * A song on [deck] with the last scene set to loop at its end and loop song
 * off. [what]: 0 the flag off, 1 on, 2 on with scene 0 queued in the last
 * scene, 3 on with a stop at the end there, 4 on with the other deck's song
 * queued to follow.
 */
struct LoopLast {
    int64_t end = -1;
    bool backToFirst = false;
    int32_t scene = -1;
    bool otherPlays = false;
};

LoopLast loopLast(int32_t deck, int32_t what) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
    const int32_t other = 1 - deck;
    Transport &t = e.decks[deck].transport;
    SceneScheduler &s = e.decks[deck].scheduler;
    t.setLoopSong(false);
    t.setLoopLast(what != 0);
    t.requestPlay(0);
    if (what == 4) e.setFollow(other, deck, 0, 0);
    LoopLast r;
    bool inLast = false;
    for (int32_t b = 0; b < 20000 && e.clock.blockStart() < 12 * kBar; ++b) {
        const bool was = e.deckPlaying(deck);
        e.renderBlock(nullptr, scratch);
        if (was && !e.deckPlaying(deck) && r.end < 0) r.end = e.clock.blockEnd();
        if (!e.deckPlaying(deck)) continue;
        if (!inLast && s.currentScene() == 1) {
            inLast = true;
            if (what == 2) t.queueScene(0);
            if (what == 3) t.setStopAtEnd(true);
        }
        if (inLast && s.currentScene() == 0) r.backToFirst = true;
    }
    r.scene = e.deckPlaying(deck) ? s.currentScene() : -1;
    r.otherPlays = e.deckPlaying(other);
    unmountAll(e);
    return r;
}

int main(int argc, char **argv) {
    _mm_setcsr(_mm_getcsr() | 0x8040);
    const float seconds = argc > 1 ? static_cast<float>(std::atof(argv[1])) : 6.0f;
    const auto blocks = static_cast<int32_t>(seconds * kSampleRate / kBlockFrames);

    bool emptyQuiet = false;
    const std::vector<float> a = render(true, false, blocks, &emptyQuiet);
    const std::vector<float> b = render(false, true, blocks);
    const std::vector<float> both = render(true, true, blocks);

    std::printf("  deck 0 peak %.4f, deck 1 peak %.4f, both %.4f\n", peakOf(a), peakOf(b), peakOf(both));
    check(peakOf(a) > 0.01f, "the song makes a sound on deck 0");
    check(emptyQuiet, "an empty deck 1 isn't rendered");
    check(a.size() == b.size() && std::memcmp(a.data(), b.data(), a.size() * sizeof(float)) == 0,
          "deck 1 alone is deck 0 to the bit");
    // The sum to the bit until a block of it would pass full scale, where the
    // set limiter takes over: the same signal, never louder, under 1.
    bool summed = both.size() == a.size();
    bool limited = summed;
    bool over = false;
    size_t firstBad = 0;
    const size_t blockSamples = kBlockFrames * 2;
    for (size_t at = 0; summed && at < a.size(); at += blockSamples) {
        float sumPeak = 0.0f;
        for (size_t i = at; i < at + blockSamples; ++i) sumPeak = std::fmax(sumPeak, std::fabs(a[i] + b[i]));
        if (sumPeak > 1.0f) over = true;
        for (size_t i = at; i < at + blockSamples; ++i) {
            const float sum = a[i] + b[i];
            if (!over && both[i] != sum) { summed = false; firstBad = i; break; }
            if (std::fabs(both[i]) > 1.0f + 1e-6f || std::fabs(both[i]) > std::fabs(sum) + 1e-6f ||
                both[i] * sum < 0.0f) {
                limited = false;
            }
        }
    }
    if (!summed) std::printf("  first difference at sample %zu: %g vs %g\n", firstBad, both[firstBad], a[firstBad] + b[firstBad]);
    check(summed, "both decks are the sum of each alone until it passes full scale");
    check(limited, "the set limiter keeps the sum under full scale");

    // The crossfader: both at unity in the centre, one deck alone at an end,
    // equal power between.
    float g0, g1;
    Engine::crossfadeGains(0.5f, g0, g1);
    check(g0 == 1.0f && g1 == 1.0f, "centre crossfader has both at unity");
    Engine::crossfadeGains(0.0f, g0, g1);
    check(g0 == 1.0f && g1 == 0.0f, "crossfader at 0 is deck 0 alone");
    Engine::crossfadeGains(1.0f, g0, g1);
    check(g1 == 1.0f && std::fabs(g0) < 1e-6f, "crossfader at 1 is deck 1 alone");
    Engine::crossfadeGains(0.75f, g0, g1);
    check(std::fabs(g0 - 1.41421356f * std::cos(0.75f * 1.5707963f)) < 1e-5f && g1 == 1.0f,
          "crossfader past the centre fades deck 0 by cos");

    // Song faders: before the crossfader, and at unity the samples pass as they are.
    {
        Mix m;
        m.mute[0] = true;
        m.gain[1] = 0.5f;
        const std::vector<float> faded = render(true, true, blocks, nullptr, m);
        bool half = faded.size() == b.size();
        for (size_t i = 0; half && i < b.size(); ++i) half = faded[i] == b[i] * 0.5f;
        check(half, "song A muted and song B at half is B alone at half, to the bit");
        Mix unity;
        unity.gain[0] = unity.gain[1] = 1.0f;
        const std::vector<float> same = render(true, true, blocks, nullptr, unity);
        check(same == both, "song faders at unity leave the set mix as it was");
    }

    // The performance effects on the set's output: deck 0's held, run after
    // the faders and crossfader. With deck 1 muted that's deck 0's song
    // through the effects, as a Perform of its own on deck 0 alone hears it.
    {
        Mix m;
        m.mute[1] = true;
        m.performDeck = 0;
        m.heldOn = 0;
        const std::vector<float> set = render(true, true, blocks, nullptr, m);
        Perform ref;
        holdPerform(ref.params());
        float l[kBlockFrames], r[kBlockFrames];
        float worst = 0.0f, refPeak = 0.0f;
        bool sizes = set.size() == a.size();
        for (size_t at = 0; sizes && at < a.size(); at += blockSamples) {
            for (int32_t i = 0; i < kBlockFrames; ++i) { l[i] = a[at + i * 2]; r[i] = a[at + i * 2 + 1]; }
            ref.setTransport(true, 0.0);
            ref.process(l, r, kBlockFrames, 120.0f);
            for (int32_t i = 0; i < kBlockFrames; ++i) {
                refPeak = std::fmax(refPeak, std::fmax(std::fabs(l[i]), std::fabs(r[i])));
                worst = std::fmax(worst, std::fmax(std::fabs(set[at + i * 2] - l[i]), std::fabs(set[at + i * 2 + 1] - r[i])));
            }
        }
        std::printf("  set perform: worst difference %g, peak %.4f\n", worst, refPeak);
        check(sizes && refPeak < 1.0f && worst < 1e-6f, "the set's perform effects run on the set's output");
        check(set != a, "and they change the sound");

        // On one song only: deck 1's own master, the other song untouched.
        Mix one;
        one.heldOn = 1;
        const std::vector<float> b1 = render(false, true, blocks, nullptr, one);
        const std::vector<float> both1 = render(true, true, blocks, nullptr, one);
        bool summed1 = both1.size() == a.size() && b1 != b;
        for (size_t at = 0; summed1 && at < a.size(); at += blockSamples) {
            float sumPeak = 0.0f;
            for (size_t i = at; i < at + blockSamples; ++i) sumPeak = std::fmax(sumPeak, std::fabs(a[i] + b1[i]));
            if (sumPeak > 1.0f) break;
            for (size_t i = at; summed1 && i < at + blockSamples; ++i) summed1 = both1[i] == a[i] + b1[i];
        }
        check(summed1, "on one song they change only that song's part of the set");

        // One song: setPerformDeck off, the effects in its master as before.
        Mix alone;
        alone.heldOn = 0;
        const std::vector<float> a0 = render(true, false, blocks, nullptr, alone);
        Mix aloneSet = alone;
        aloneSet.performDeck = 1; // a deck with nothing on it: ignored
        const std::vector<float> a1 = render(true, false, blocks, nullptr, aloneSet);
        check(a0 != a && a0 == a1, "one song: the effects stay in its master, a set target on an empty deck does nothing");
    }

    // Song-end changes. The song is two scenes of two bars, 4 bars from tick 0.
    const int64_t songEnd = 4 * kBar;
    {
        const ChangeResult r = change(0, 0);
        std::printf("  straight: origin %lld, first note in [%lld, %lld)\n", (long long)r.origin,
                    (long long)r.firstNoteBlockStart, (long long)r.firstNoteBlockEnd);
        check(r.origin == songEnd, "a straight change starts deck 1 on the tick deck 0's song ends");
        check(r.firstNoteBlockStart <= songEnd && songEnd < r.firstNoteBlockEnd,
              "deck 1's first note plays in the block deck 0's song ends in");
        check(r.end >= 0 && r.deck0EndedBeforeNote, "deck 0 stops at its end rather than looping");
        check(r.state == (Engine::kFollowStarted | Engine::kLeaderEnded) && r.lead1, "the change is done and deck 1 leads the tempo");
    }
    {
        // After a swap the playing song is on deck 1 and the next on deck 0.
        const ChangeResult r = change(0, 0, 1, 0);
        check(r.origin == songEnd && r.firstNoteBlockStart <= songEnd && songEnd < r.firstNoteBlockEnd &&
                  r.state == (Engine::kFollowStarted | Engine::kLeaderEnded) && r.lead1,
              "deck 0 follows deck 1 the same way");
    }
    {
        const ChangeResult r = change(2 * kPPQN, 0);
        check(r.origin == songEnd + 2 * kPPQN && r.firstNoteBlockStart <= r.origin && r.origin < r.firstNoteBlockEnd,
              "a two beat gap starts deck 1 two beats after the end, on the beat");
        const ChangeResult bars = change(kBar, 0);
        check(bars.origin == songEnd + kBar, "a one bar gap starts deck 1 a bar after the end");
    }
    {
        const ChangeResult r = change(-kBar, 0);
        check(r.origin == songEnd - kBar && r.firstNoteBlockStart <= r.origin && r.origin < r.firstNoteBlockEnd,
              "a one bar overlap starts deck 1 a bar before the end");
        check(r.state == (Engine::kFollowStarted | Engine::kLeaderEnded), "deck 0 still ends after the overlap");
    }
    {
        // Deck 0 ends its second scene at 132 bpm; deck 1 glides to 100 over a bar.
        const ChangeResult r = change(0, kBar);
        std::printf("  glide: half way %.2f bpm, at a bar %.2f bpm\n", r.bpmHalfWay, r.bpmAtGlideEnd);
        check(r.bpmHalfWay > 100.5f && r.bpmHalfWay < 131.5f, "the hand over glides through the tempos between");
        check(std::fabs(r.bpmAtGlideEnd - 100.0f) < 1e-3f, "the hand over reaches the new tempo after a bar");
        const ChangeResult jump = change(0, 0);
        check(std::fabs(jump.bpmAfterStart - 100.0f) < 1e-3f, "a jump hand over is at the new tempo straight away");
    }

    {
        // Jumps: deck 0 holds scene 1 (0 to 2 bars) and deck 1 comes in at its scene 2.
        const int64_t sceneEnd = 2 * kBar;
        const JumpResult r = jumpChange(0, kPPQN);
        std::printf("  jump: origin %lld, deck 0 ended by %lld, scene %lld, %.2f then %.2f bpm\n", (long long)r.origin,
                    (long long)r.end, (long long)r.scene, r.bpmBefore, r.bpmAfterStart);
        check(r.origin == sceneEnd && r.scene == 2, "a jump starts deck 1 at the tapped scene as deck 0's playing scene ends");
        check(r.end >= sceneEnd && r.end < sceneEnd + kPPQN &&
                  r.state == (Engine::kFollowStarted | Engine::kLeaderEnded),
              "deck 0 ends with its scene though it's looped");
        check(std::fabs(r.bpmBefore - 120.0f) < 1e-3f && std::fabs(r.bpmAfterStart - 132.0f) < 1e-3f,
              "a jump without a glide takes the tapped scene's tempo at once");
        const JumpResult glide = jumpChange(0, kPPQN, kBar);
        std::printf("  jump glide: %.2f bpm half way, %.2f after a bar\n", glide.bpmHalfWay, glide.bpmAtGlideEnd);
        check(glide.scene == 2 && glide.bpmHalfWay > 120.5f && glide.bpmHalfWay < 131.5f &&
                  std::fabs(glide.bpmAtGlideEnd - 132.0f) < 1e-3f,
              "a jump set to glide glides from the old tempo to the tapped scene's over the glide");
        const JumpResult gap = jumpChange(kBar, kPPQN);
        check(gap.origin == sceneEnd + kBar && gap.scene == 2, "a jump with a one bar gap starts deck 1 a bar after the scene ends");
        const JumpResult over = jumpChange(-kBar, kPPQN);
        check(over.origin == sceneEnd - kBar && over.scene == 2 && over.end >= sceneEnd && over.end < sceneEnd + kPPQN,
              "a jump with a one bar overlap starts deck 1 a bar before the scene ends, deck 0 ending with it");
        const JumpResult late = jumpChange(-4 * kBar, kPPQN);
        check(late.origin == kBar && late.scene == 2, "an overlap longer than what's left starts on deck 0's next bar line");
        // Armed just after deck 0's first scene ended, as a tap near its end can be: it ends with the second.
        const JumpResult next = jumpChange(-kBar, sceneEnd + kPPQN / 4, 0, false);
        std::printf("  jump armed in the next scene: origin %lld, deck 0 ended by %lld\n", (long long)next.origin, (long long)next.end);
        check(next.origin == 2 * sceneEnd - kBar && next.scene == 2 && next.end >= 2 * sceneEnd && next.end < 2 * sceneEnd + kPPQN,
              "a jump armed after a scene ended ends deck 0 with the scene it plays then, its overlap counted from there");
        const JumpResult held = jumpChange(kBar, kPPQN, 0, true, true);
        check(held.origin == sceneEnd + kBar && held.scene == 2 && held.end >= sceneEnd && held.end < sceneEnd + kPPQN,
              "a jump put aside for a render and disarmed during it comes back as the same jump");
        const JumpResult moved = jumpChange(kBar, kPPQN, 0, true, false, 0);
        check(moved.origin == sceneEnd + kBar && moved.scene == 1 && moved.state == (Engine::kFollowStarted | Engine::kLeaderEnded),
              "a jump moved to another scene in its gap starts there, when it would have");
    }
    {
        const TakeOver t = takeOver();
        std::printf("  take over: deck 0 ended by %lld, deck 1 in scene %lld\n", (long long)t.end, (long long)t.nextScene);
        check(t.end >= 2 * kBar && t.end < 2 * kBar + kPPQN && t.deck1Plays && t.nextScene == 2,
              "a song started by hand taken over: the old one stops with its scene though its song loops, the new one plays its queued scene");
    }
    {
        const ArmedPlaying p = armedWhilePlaying();
        std::printf("  armed while playing: deck 0 ended by %lld, deck 1 origin %lld then %lld, plays %d open %d lead %d started %d\n", (long long)p.end,
                    (long long)p.originBefore, (long long)p.originAfter, p.deck1Plays, p.open1, p.lead1, p.started);
        check(p.end > 0 && p.deck1Plays && p.open1 && p.lead1 && p.started && p.originBefore == p.originAfter,
              "a change armed with the queued song already playing: deck 0 ends though it loops, deck 1 carries on and takes over");
    }
    {
        const LaunchCost c = launchCost();
        std::printf("  launches on both decks: worst block %.0f us, %.0f us without launches; %lld allocations\n",
                    c.launchWorstUs, c.steadyWorstUs, static_cast<long long>(c.allocs));
        check(c.allocs == 0, "launching scenes and clips on both decks allocates nothing on the audio thread");
    }
    {
        const HandRequeue h = handTakeOverRequeue();
        std::printf("  hand take over, requeue: took over %d old stopped %d idle %d launches idle %d, scene end %lld started %lld in scene %lld, open %d\n",
                    h.tookOver, h.oldStopped, h.idle, h.launchesIdle, (long long)h.sceneEnd, (long long)h.started,
                    (long long)h.startScene, h.open);
        check(h.tookOver && h.oldStopped && h.idle && h.launchesIdle && h.waited && h.startScene == 1 && h.open == 0,
              "after a hand-launched take over, a song queued on the freed deck starts from its tapped scene at the end of the playing one");
    }
    {
        const StopResult app = stopKeepsChange(false);
        check(app.started && app.stopped && app.kept && app.restarted,
              "a stop during an overlap keeps the change: deck 1 stays open and leading, and plays on the next start");
        const StopResult clock = stopKeepsChange(true);
        check(clock.started && clock.stopped && clock.kept && clock.restarted,
              "a MIDI clock stop during an overlap after the swap keeps deck 1 open, and its start plays deck 1");
    }
    {
        // A bar, so deck 1 is still in its first scene (its second sets 132 bpm).
        const HandGlide g = handGlide(kBar);
        std::printf("  hand glide: %.2f bpm, half way %.2f, after a bar %.2f\n", g.before, g.halfWay, g.atEnd);
        check(std::fabs(g.before - 120.0f) < 1e-3f, "both playing, deck 0 sets the tempo");
        check(g.halfWay > 100.5f && g.halfWay < 119.5f, "a hand over by hand glides through the tempos between");
        check(std::fabs(g.atEnd - 100.0f) < 1e-3f && g.lead1, "it reaches deck 1's tempo after a bar and deck 1 leads");
        check(g.recorded1, "a note played on the other deck while both play is recorded on its engine rack");
        const HandGlide jump = handGlide(0);
        check(std::fabs(jump.afterJump - 100.0f) < 1e-3f && jump.lead1, "a hand over by hand without a glide jumps");
        check(g.open0 && jump.open0, "a hand over moves the tempo lead only: deck 0 stays open, its click with it");
    }

    setTransport(songEnd);
    check(gapClicks(songEnd), "the click keeps the bars going through a gap, then counts deck 1's");

    {
        const FreezeResult a = freezeOn(0, false), b = freezeOn(1, false), c = freezeOn(1, true, 1);
        std::printf("  freeze: %s / %s / %s, %lld frames + %lld tail at %.1f bpm\n", a.error.c_str(), b.error.c_str(),
                    c.error.c_str(), static_cast<long long>(a.render.clipFrames),
                    static_cast<long long>(a.render.left.size()) - static_cast<long long>(a.render.clipFrames), a.render.bpm);
        float peak = 0.0f;
        for (float v : a.render.left) peak = std::fmax(peak, std::fabs(v));
        check(a.error.empty() && peak > 0.001f, "a freeze on deck 0 renders the clip");
        check(b.error.empty() && sameRender(a.render, b.render), "the same freeze on deck 1 matches deck 0's to the bit");
        check(c.error.empty() && sameRender(a.render, c.render), "and with both songs loaded and deck 1 open, as after a change");
        const FreezeResult busy = freezeOn(1, true, 0, true);
        check(!busy.error.empty() && busy.render.left.empty() && busy.otherStillPlaying,
              "a freeze while the other song plays is refused and leaves it playing");
        const FreezeResult armed = freezeOn(0, true, 0, false, true);
        check(armed.error.empty() && sameRender(a.render, armed.render), "a freeze with a change armed renders as with none");
        check(armed.untouched && armed.armedAfter, "and leaves the change armed and not started, the open and lead decks as they were");
    }
    {
        // Two passes of the two-bar clip at 120 bpm, and some.
        const int32_t pitchBlocks = 2 * 4 * kSampleRate / kBlockFrames + 400;
        const PitchRun flat = frozenPitch(0, false, pitchBlocks);
        const size_t frames = static_cast<size_t>(flat.render.clipFrames);
        bool same = flat.error.empty() && flat.firstFrozen >= 0 && flat.heard.size() >= frames;
        for (size_t i = 0; same && i < frames; ++i) same = flat.heard[i] == flat.render.left[i];
        check(same, "a frozen clip at transpose 0 plays its freeze to the bit");
        const PitchRun up = frozenPitch(12, false, pitchBlocks), down = frozenPitch(-12, false, pitchBlocks);
        const PitchRun fromUp = frozenPitch(12, true, pitchBlocks);
        check(fromUp.error.empty() && sameRender(flat.render, fromUp.render),
              "freezing under a set's transpose renders without it");
        const size_t from = 4096, to = std::min({flat.heard.size(), up.heard.size(), down.heard.size()});
        const double z0 = crossings(flat.heard, from, to), zu = crossings(up.heard, from, to), zd = crossings(down.heard, from, to);
        float peakUp = 0.0f;
        for (float v : up.heard) peakUp = std::fmax(peakUp, std::fabs(v));
        std::printf("  frozen pitch: crossings per frame %.4f flat, %.4f up an octave, %.4f down\n", z0, zu, zd);
        check(up.allFinite && down.allFinite && peakUp > 0.001f && up.firstFrozen == flat.firstFrozen,
              "a frozen clip under a set's transpose still plays frozen");
        check(zu > 1.6 * z0 && zu < 2.5 * z0 && zd > 0.4 * z0 && zd < 0.65 * z0,
              "an octave up or down moves the frozen audio's pitch by about an octave");
    }
    for (const int32_t mode : {Transport::kDropLine, Transport::kDropLoop}) {
        const DropResult r = drop(mode);
        bool all = r.allStopped && !r.late;
        for (int64_t at : r.stopped) all = all && at == r.expected;
        std::printf("  drop %s: expected %lld, track 0 stopped on %lld\n", mode == Transport::kDropLine ? "line" : "loop",
                    static_cast<long long>(r.expected), static_cast<long long>(r.stopped[0]));
        check(all && r.stillRolling, mode == Transport::kDropLine ? "a drop on the next line stops every clip on that line"
                                                                  : "a drop at the end of the loop stops every clip at its loop's end");
    }

    {
        const DropOpen r = dropOpen();
        check(r.openMoved && r.clickMoved, "dropping the open song makes the other deck open, the click with it");
        check(r.oldStopped && r.clicksAfter, "the click goes on with the new open song once the dropped one stops");
        check(r.recordedOnNew, "after a drop of the open song recording takes the new open song's tracks");
    }

    {
        const SetRecordResult r = setRecordingAcrossChange();
        std::printf("  set recording: %lld frames, %zu in the file, %zu heard\n", static_cast<long long>(r.frames),
                    r.file.size() / 2, r.heard.size() / 2);
        check(r.changed && r.stoppedAndStarted, "the recorded set changes song, stops and starts again");
        check(!r.gap && !r.file.empty() && r.file.size() == r.heard.size() &&
                  std::memcmp(r.file.data(), r.heard.data(), r.file.size() * sizeof(float)) == 0,
              "set recording across a song change is the set's output to the sample");
        std::printf("  set header while recording: %lld frames of %lld written\n", static_cast<long long>(r.headerFrames),
                    static_cast<long long>(r.writtenThen));
        check(r.headerFrames > 0 && r.headerFrames <= r.writtenThen && r.writtenThen - r.headerFrames <= 4 * kSampleRate,
              "a set recording's header is kept up to date while it records");
    }
    {
        const LatchMove m = moveLatch(blocks);
        std::printf("  latch move: worst difference A %g, B %g, B peak %.4f\n", m.worstA, m.worstB, m.peakB);
        check(m.keptOnRetarget, "moving the target from the set to the song keeps latched effects held");
        check(m.movedParams && m.worstA < 1e-4f && m.worstB < 1e-4f && m.peakB > 0.01f,
              "latched effects moved to the other song sound there and leave the first");
    }

    {
        bool untouched = false, armedAfter = false, refUntouched = false, refArmed = false, bugUntouched = true, bugArmed = false;
        const std::vector<float> ref = exportRender(false, false, refUntouched, refArmed);
        const std::vector<float> held = exportRender(true, true, untouched, armedAfter);
        const std::vector<float> loose = exportRender(true, false, bugUntouched, bugArmed);
        std::printf("  export: %zu frames, without holding the change: %s\n", ref.size() / 2,
                    loose == ref && bugUntouched ? "same" : "the change fires");
        check(!ref.empty() && held == ref, "an export with a change armed renders as with none");
        check(untouched && armedAfter, "and leaves the change armed and not started, the open and lead decks as they were");
    }
    {
        const Solo s0 = soloOn(0, true, blocks), s1 = soloOn(1, true, blocks);
        std::printf("  solo: deck 0 peak %.4f %lld clicks, deck 1 peak %.4f %lld clicks\n", s0.peak,
                    static_cast<long long>(s0.clicks), s1.peak, static_cast<long long>(s1.clicks));
        check(s0.clicks > 0 && s0.clicks == s1.clicks && s0.out.size() == s1.out.size() &&
                  std::memcmp(s0.out.data(), s1.out.data(), s0.out.size() * sizeof(float)) == 0,
              "one song alone on deck 1, open, is deck 0 to the bit, click and count-in too");
        const Solo e0 = soloOn(0, false, blocks), e1 = soloOn(1, false, blocks);
        check(e1.clicks > 0 && e1.peak > 0.01f && e0.clicks == e1.clicks && e0.out == e1.out,
              "an open deck 1 with no machine still sounds its click, as deck 0 does");
    }
    check(inputTuningFollowsOpen(), "the input chain plays in the open song's tuning");

    for (int32_t d = 0; d < 2; ++d) {
        const LoopLast off = loopLast(d, 0), on = loopLast(d, 1), queued = loopLast(d, 2), stop = loopLast(d, 3),
                       song = loopLast(d, 4);
        std::printf("  loop last scene on deck %d: off ends at %lld, on in scene %d, queued %s, stop ends at %lld\n", d,
                    static_cast<long long>(off.end), on.scene, queued.backToFirst ? "plays scene 0" : "doesn't",
                    static_cast<long long>(stop.end));
        check(off.end >= 0 && off.end < 6 * kBar, "with loop last scene off the song ends");
        check(on.end < 0 && on.scene == 1 && !on.backToFirst, "with it on the last scene plays on");
        check(queued.end < 0 && queued.backToFirst, "a scene queued in the last scene still plays");
        check(stop.end >= 0 && stop.end < 6 * kBar, "a stop at the end still stops");
        check(song.end >= 0 && song.end < 6 * kBar && song.otherPlays, "a song queued to follow still takes over");
    }

    std::printf("%s\n", failures == 0 ? "PASS deck" : "FAIL deck");
    return failures == 0 ? 0 : 1;
}
#endif
