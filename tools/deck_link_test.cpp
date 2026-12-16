// The set's Link start and stop across a song-end change, against a second
// Link peer in the same process: the session stays playing through a gap
// from deck 0 into deck 1, a stop from the peer stops both decks, and a
// start from it starts deck 1, the open one. Link takes its tempo from the
// open song's deck. Renders in real time, since Link runs on the wall
// clock. Without multicast it says so and passes.
#define DECK_TEST_NO_MAIN
#include "deck_test.cpp"

#include <ableton/Link.hpp>
#include <platform/link/LinkTimebase.h>

#include <chrono>
#include <thread>

namespace {

using Clock = std::chrono::steady_clock;

/** Renders [blocks] blocks paced at the sample rate, calling [each] after every one. */
template <typename F> void renderFor(Engine &e, int32_t blocks, Clock::time_point &next, F each) {
    float scratch[kBlockFrames * 2];
    const auto block = std::chrono::nanoseconds(1000000000LL * kBlockFrames / kSampleRate);
    for (int32_t b = 0; b < blocks; ++b) {
        std::this_thread::sleep_until(next);
        next += block;
        e.renderBlock(nullptr, scratch);
        if (each()) return;
    }
}

int32_t blocksIn(double seconds) { return static_cast<int32_t>(seconds * kSampleRate / kBlockFrames); }

} // namespace

int main() {
    _mm_setcsr(_mm_getcsr() | 0x8040);

    LinkTimebase ours;
    ableton::Link peer(120.0);
    peer.enableStartStopSync(true);
    ours.setEnabled(true);
    peer.enable(true);
    const auto deadline = Clock::now() + std::chrono::seconds(12);
    while (Clock::now() < deadline && (ours.peers() == 0 || peer.numPeers() == 0)) {
        std::this_thread::sleep_for(std::chrono::milliseconds(100));
    }
    if (ours.peers() == 0 || peer.numPeers() == 0) {
        std::printf("  .... no Link peer found (no multicast here); nothing checked\nPASS deck link\n");
        return 0;
    }

    auto engine = std::make_unique<Engine>();
    Engine &e = *engine;
    e.wakeFloorUs = 0;
    std::vector<std::shared_ptr<const Clip>> keep;
    mountSong(e, 0); e.landMounts(); mountSnapshot(e, 0, keep);
    mountSong(e, 1); e.landMounts(); mountSnapshot(e, 1, keep);
    e.landMounts();
    e.decks[1].songTempo.store(100.0f);
    ours.setFallbackLatency(0);
    ours.setBlockFrames(kBlockFrames, kSampleRate);
    ours.tempoFromApp(120.0);
    e.timebase.store(&ours, std::memory_order_release);
    e.transport.setSyncSource(seq::Transport::SyncLink);
    e.syncStartStop.store(true);
    e.panicFlag.store(true, std::memory_order_release);
    auto next = Clock::now();
    renderFor(e, 8, next, [] { return false; });

    // A one bar gap from deck 0 into deck 1.
    e.setFollow(1, 0, kBar, 0);
    e.decks[0].transport.requestPlay(0);
    bool peerPlaying = false, droppedOut = false;
    int64_t origin = -1;
    renderFor(e, blocksIn(20.0), next, [&] {
        const bool p = peer.captureAppSessionState().isPlaying();
        if (peerPlaying && !p) droppedOut = true;
        peerPlaying = peerPlaying || p;
        if (origin < 0 && e.deckPlaying(1)) origin = e.clock.blockStart();
        return origin >= 0 && e.clock.blockStart() > origin + kBar;
    });
    std::printf("  link: deck 1 from %lld, open deck %d\n", (long long)origin, e.openDeck);
    check(peerPlaying && origin >= 0 && e.openDeck == 1, "the peer hears the set start, and deck 1 takes over");
    check(!droppedOut && peer.captureAppSessionState().isPlaying(), "the session plays on through the gap");

    // A tempo the user sets on the open song, now on deck 1, reaches the
    // session; one on the other deck's song doesn't.
    e.setSongTempo(1, 110.0f);
    renderFor(e, blocksIn(1.0), next, [&] { return std::fabs(peer.captureAppSessionState().tempo() - 110.0) < 0.01; });
    const double afterOpen = peer.captureAppSessionState().tempo();
    e.setSongTempo(0, 90.0f);
    renderFor(e, blocksIn(0.5), next, [] { return false; });
    const double afterOther = peer.captureAppSessionState().tempo();
    std::printf("  link tempo: %.2f after deck 1's, %.2f after deck 0's\n", afterOpen, afterOther);
    check(std::fabs(afterOpen - 110.0) < 0.01 && std::fabs(afterOther - 110.0) < 0.01,
          "Link gets the tempo from the open song on deck 1, not from the other deck");

    // The peer stops the session: the set stops, both decks.
    {
        auto s = peer.captureAppSessionState();
        s.setIsPlaying(false, peer.clock().micros());
        peer.commitAppSessionState(s);
    }
    renderFor(e, blocksIn(2.0), next, [&] { return !e.deckPlaying(0) && !e.deckPlaying(1); });
    check(!e.deckPlaying(0) && !e.deckPlaying(1), "a stop from the peer stops both decks");

    // And starts it again: the open deck, now deck 1, plays.
    renderFor(e, blocksIn(0.2), next, [] { return false; });
    {
        auto s = peer.captureAppSessionState();
        s.setIsPlaying(true, peer.clock().micros());
        peer.commitAppSessionState(s);
    }
    renderFor(e, blocksIn(4.0), next, [&] { return e.deckPlaying(1); });
    check(e.deckPlaying(1) && !e.deckPlaying(0) && e.openDeck == 1, "a start from the peer starts the open deck");

    e.timebase.store(nullptr, std::memory_order_release);
    ours.setEnabled(false);
    peer.enable(false);
    std::printf("%s\n", failures == 0 ? "PASS deck link" : "FAIL deck link");
    return failures == 0 ? 0 : 1;
}
