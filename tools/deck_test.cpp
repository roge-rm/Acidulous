// The engine's two decks. A busy song (as in song_fingerprint) rendered on
// deck 0, then on deck 1 alone, then on both at once, through the mount queue
// as the app loads a song. Deck 1 alone must be the same to the bit as deck
// 0, and both together exactly the sum of the two.
//
//   deck_test [seconds]
#include <engine/core/Constants.h>
#include <engine/effect/EffectRegistry.h>
#include <engine/machine/MachineRegistry.h>
#include <engine/rack/Engine.h>
#include <sequencer/Song.h>

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <vector>
#include <xmmintrin.h>

using namespace acidulous;
using namespace acidulous::seq;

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
std::vector<float> render(bool deck0, bool deck1, int32_t blocks, bool *deck1Quiet = nullptr) {
    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    if (deck0) { mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep); }
    if (deck1) { mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep); }
    e.landMounts();
    float scratch[kBlockFrames * 2];
    e.panicFlag.store(true, std::memory_order_release);
    e.renderBlock(nullptr, scratch);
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

float peakOf(const std::vector<float> &v) {
    float p = 0.0f;
    for (float x : v) p = std::fmax(p, std::fabs(x));
    return p;
}

} // namespace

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

    std::printf("%s\n", failures == 0 ? "PASS deck" : "FAIL deck");
    return failures == 0 ? 0 : 1;
}
