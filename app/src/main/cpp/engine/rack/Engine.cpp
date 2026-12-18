#include "Engine.h"
#include <sequencer/ClockFollower.h>
#include <sequencer/LinkFollower.h>
#include <sequencer/Song.h>
#include <engine/core/Settings.h>
#include <cmath>
#include <cstring>
#include <ctime>

namespace acidulous {

Engine::Engine() {
    clock.setSampleRate(kSampleRate);
    for (int32_t d = 0; d < kDeckCount; ++d) {
        Deck &deck = decks[d];
        deck.racks = racks + d * kRackCount;
        deck.scheduler.bind(deck.racks, kRackCount, &clock, &deck.transport);
        // Deck 0's song tempo is the clock's request; the others have their own.
        if (d > 0) deck.scheduler.setTempoSource(&deck.songTempo);
        // Deck 0 leads the tempo until another deck plays alone.
        deck.scheduler.setTempoLead(d == 0);
        deck.live = d == 0;
        deck.quietBlocks = kQuietBlocks;
        for (int32_t r = 0; r < kRackCount; ++r) deck.racks[r].performSink = &deck.master.perform.params();
    }
    // Every rack reports what leaves its modifier chain, so a recording keeps
    // what was heard rather than what was pressed.
    for (int32_t r = 0; r < kEngineRacks; ++r) racks[r].setModifiedNoteSink(this);
}

void Engine::crossfadeGains(float x, float &gain0, float &gain1) {
    x = x < 0.0f ? 0.0f : (x > 1.0f ? 1.0f : x);
    // Equal power with a flat top: sqrt 2 times cos and sin of a quarter
    // turn, held at 1 from the centre to each deck's own end.
    const float turn = x * 1.57079633f;
    gain0 = x <= 0.5f ? 1.0f : 1.41421356f * std::cos(turn);
    gain1 = x >= 0.5f ? 1.0f : 1.41421356f * std::sin(turn);
}

void Engine::mixDeck(int32_t d, const float *in, float *mix, float cross, bool first) {
    Deck &deck = decks[d];
    const float target = deck.faderMute.load(std::memory_order_relaxed) ? 0.0f : deck.faderGain.load(std::memory_order_relaxed);
    const float from = deck.faderNow;
    deck.faderNow = target;
    float peak = 0.0f;
    if (from == 1.0f && target == 1.0f) {
        // At unity the samples pass as they are, so one song alone is untouched.
        for (int32_t i = 0; i < kBlockFrames * 2; ++i) peak = std::fmax(peak, std::fabs(in[i]));
        if (first) {
            if (cross != 1.0f) {
                for (int32_t i = 0; i < kBlockFrames * 2; ++i) mix[i] = in[i] * cross;
            } else if (in != mix) {
                std::memcpy(mix, in, sizeof(float) * kBlockFrames * 2);
            }
        } else if (cross == 1.0f) {
            for (int32_t i = 0; i < kBlockFrames * 2; ++i) mix[i] += in[i];
        } else {
            for (int32_t i = 0; i < kBlockFrames * 2; ++i) mix[i] += in[i] * cross;
        }
    } else {
        // Ramped across the block so a fader move doesn't step.
        const float step = (target - from) / static_cast<float>(kBlockFrames);
        for (int32_t i = 0; i < kBlockFrames; ++i) {
            const float g = from + step * static_cast<float>(i + 1);
            const float l = in[i * 2] * g, r = in[i * 2 + 1] * g;
            peak = std::fmax(peak, std::fmax(std::fabs(l), std::fabs(r)));
            mix[i * 2] = (first ? 0.0f : mix[i * 2]) + l * cross;
            mix[i * 2 + 1] = (first ? 0.0f : mix[i * 2 + 1]) + r * cross;
        }
    }
    if (peak > deck.faderPeak.load(std::memory_order_relaxed)) deck.faderPeak.store(peak, std::memory_order_relaxed);
}

void Engine::updateTempoLead() {
    // The lead deck while it plays, else the first deck playing, else the lead deck.
    int32_t lead = leadDeck;
    if (!deckPlaying(lead)) {
        for (int32_t d = 0; d < kDeckCount; ++d) {
            if (deckPlaying(d)) { lead = d; break; }
        }
    }
    // Only deck 0's transport knows about an external clock, and only deck 0's
    // scheduler checks it, so another deck never leads against one.
    const bool external = transport.externalSync();
    for (int32_t d = 0; d < kDeckCount; ++d) decks[d].scheduler.setTempoLead(d == lead && (d == 0 || !external));
}

void Engine::markLeaderEnded(int32_t leader) {
    for (Deck &deck : decks) {
        if (deck.followLeader != leader) continue;
        if (deck.followAt >= 0 || (deck.followState.load(std::memory_order_relaxed) & kFollowStarted) != 0) {
            deck.followState.fetch_or(kLeaderEnded, std::memory_order_relaxed);
        }
    }
}

void Engine::trackSilence(int32_t d, float peak) {
    Deck &deck = decks[d];
    deck.silentBlocks = peak > 1e-5f ? 0 : std::min(deck.silentBlocks + 1, kQuietBlocks);
    deck.quiet.store(!deckPlaying(d) && deck.silentBlocks >= kQuietBlocks, std::memory_order_relaxed);
}

void Engine::startDeck(int32_t d, int32_t scene) {
    Deck &deck = decks[d];
    bool others = false;
    for (int32_t o = 0; o < kDeckCount; ++o) others = others || (o != d && deckPlaying(o));
    deck.playing = true;
    updateTempoLead();
    // Alone, it starts the clock from the top as the open deck's play does;
    // with another deck playing it joins the clock where it is.
    if (!others) clock.reset();
    deck.modTransport.started = true;
    if (deck.transport.takeContinued()) {
        deck.scheduler.resume();
    } else {
        deck.scheduler.start(scene);
    }
    if (!others) emitTransport(true, d);
}

void Engine::stopDeck(int32_t d) {
    Deck &deck = decks[d];
    deck.playing = false;
    deck.scheduler.allNotesOff();
    deck.scheduler.stopLauncher();
    deck.transport.clearLaunchRequests();
    deck.master.perform.release();
    for (int32_t r = 0; r < kRackCount; ++r) pendingParams[d * kRackCount + r].waiting = false;
    if (!deck.transport.launcherMode()) deck.scheduler.start(0);
    updateTempoLead();
}

void Engine::moveOpenDeck() {
    if (openTarget == openDeck || countInFrames > 0.0 || linkWaiting || startPending || noteStart) return;
    Deck &from = decks[openDeck];
    Deck &to = decks[openTarget];
    from.playing = playing;
    playing = to.playing;
    from.master.setCountingIn(false);
    // The metronome's settings go with it, since the app sets them on the open song's master.
    for (int32_t i : {MasterBus::ClickOn, MasterBus::ClickVolume, MasterBus::ClickVoice, MasterBus::ClickDiv,
                      MasterBus::ClickWhen}) {
        to.master.params().jump(i, from.master.params().normalized(i));
    }
    openDeck = openTarget;
    openDeckNow.store(openDeck, std::memory_order_relaxed);
}

void Engine::setSongTempo(int32_t d, float bpm) {
    if (d < 0 || d >= kDeckCount) return;
    if (d == 0) clock.requestSongTempo(bpm);
    else decks[d].songTempo.store(std::clamp(bpm, 20.0f, 999.0f), std::memory_order_relaxed);
    // Only a tempo the user sets or a song push is offered to Link, never a scene's or a ramp's.
    if (d == openDeckNow.load(std::memory_order_relaxed) && transport.followingLink()) {
        if (Timebase *tb = timebase.load(std::memory_order_acquire)) tb->tempoFromApp(static_cast<double>(bpm));
    }
}

Engine::HeldChanges Engine::holdChanges() {
    HeldChanges h;
    for (int32_t d = 0; d < kDeckCount; ++d) {
        Deck &deck = decks[d];
        h.follow[d] = deck.follow.exchange(0, std::memory_order_relaxed);
        h.followJump[d] = deck.followJump.load(std::memory_order_relaxed);
        h.followState[d] = deck.followState.load(std::memory_order_relaxed);
        h.followLeader[d] = deck.followLeader;
        deck.followAt = -1;
    }
    h.leadWanted = leadWanted.exchange(-1, std::memory_order_relaxed);
    h.openWanted = openWanted.exchange(-1, std::memory_order_relaxed);
    h.cancel = followCancel.exchange(false, std::memory_order_acquire);
    h.openTarget = openTarget;
    openTarget = openDeck;
    return h;
}

void Engine::restoreChanges(const HeldChanges &h) {
    for (int32_t d = 0; d < kDeckCount; ++d) {
        Deck &deck = decks[d];
        // An arming made during the render wins over the one put aside. A
        // disarm made during it doesn't, so the jump scene goes back with the follow.
        int64_t none = 0;
        if (h.follow[d] != 0 && deck.follow.load(std::memory_order_relaxed) == 0) {
            deck.followJump.store(h.followJump[d], std::memory_order_relaxed);
        }
        deck.follow.compare_exchange_strong(none, h.follow[d], std::memory_order_release);
        // The render stopped the set, so a change waiting out its gap starts over as after a stop.
        const int32_t state = h.followState[d];
        deck.followState.store((state & kFollowStarted) != 0 ? state : 0, std::memory_order_relaxed);
        deck.followLeader = h.followLeader[d];
        deck.followAt = -1;
    }
    int64_t noLead = -1;
    leadWanted.compare_exchange_strong(noLead, h.leadWanted, std::memory_order_relaxed);
    int32_t noOpen = -1;
    openWanted.compare_exchange_strong(noOpen, h.openWanted, std::memory_order_relaxed);
    if (h.cancel) followCancel.store(true, std::memory_order_release);
    if (openTarget == openDeck) openTarget = h.openTarget;
}

bool Engine::setRunning() const {
    for (int32_t d = 0; d < kDeckCount; ++d) {
        if (deckPlaying(d) || decks[d].followAt >= 0) return true;
    }
    return false;
}

void Engine::requestSetStop() {
    for (Deck &deck : decks) deck.transport.requestStop();
    followCancel.store(true, std::memory_order_release);
}

int64_t Engine::packFollow(int32_t leader, int64_t offset, int64_t glide) {
    if (leader < 0 || leader >= kDeckCount) return 0;
    constexpr int64_t kHalf = int64_t{1} << 29;
    offset = std::clamp<int64_t>(offset, -kHalf + 1, kHalf - 1);
    glide = std::clamp<int64_t>(glide, 0, (int64_t{1} << 30) - 1);
    return (leader + 1) | ((offset + kHalf) << 2) | (glide << 32);
}

void Engine::unpackFollow(int64_t packed, int32_t &leader, int64_t &offset, int64_t &glide) {
    constexpr int64_t kHalf = int64_t{1} << 29;
    leader = static_cast<int32_t>(packed & 3) - 1;
    offset = ((packed >> 2) & ((int64_t{1} << 30) - 1)) - kHalf;
    glide = (packed >> 32) & ((int64_t{1} << 30) - 1);
}

void Engine::setFollow(int32_t d, int32_t leader, int64_t offset, int64_t glide, int32_t jumpScene) {
    if (d < 0 || d >= kDeckCount) return;
    Deck &deck = decks[d];
    // A jump waiting out its gap moves to another scene and glide. Its start stands.
    int32_t was;
    int64_t wasOffset, wasGlide;
    unpackFollow(deck.follow.load(std::memory_order_relaxed), was, wasOffset, wasGlide);
    if (jumpScene >= 0 && leader >= 0 && leader == was && deck.followJump.load(std::memory_order_relaxed) >= 0 &&
        deck.followState.load(std::memory_order_relaxed) == kLeaderEnded) {
        deck.followJump.store(jumpScene, std::memory_order_relaxed);
        deck.follow.store(packFollow(leader, wasOffset, glide), std::memory_order_release);
        return;
    }
    decks[d].followJump.store(jumpScene < 0 ? -1 : jumpScene, std::memory_order_relaxed);
    decks[d].follow.store(leader == d ? 0 : packFollow(leader, offset, glide), std::memory_order_release);
    decks[d].followState.store(0, std::memory_order_relaxed);
}

void Engine::followDecks() {
    if (const int64_t wanted = leadWanted.exchange(-1, std::memory_order_relaxed); wanted >= 0) {
        const float from = clock.bpm();
        const int64_t glide = wanted >> 2;
        leadDeck = static_cast<int32_t>(wanted & 3);
        updateTempoLead();
        // A hand over by hand: the new lead's tempo, reached over [glide] from where it is now.
        Deck &lead = decks[leadDeck];
        if (glide > 0 && deckPlaying(leadDeck) && lead.scheduler.leadsTempo() && !transport.externalSync()) {
            clock.setTempo(from);
            clock.rampTempo(lead.scheduler.sceneTempo(), glide);
        }
    }
    if (const int32_t wanted = openWanted.exchange(-1, std::memory_order_relaxed); wanted >= 0) openTarget = wanted;
    // A stop: a change that hasn't started its deck is off. One that has is
    // done, its deck open and leading, and the app completes it at its next poll.
    if (followCancel.exchange(false, std::memory_order_acquire)) {
        // Stopped in a change's gap, where no deck plays but the set runs on.
        if (!stopSent && setRunning()) {
            bool any = false;
            for (int32_t d = 0; d < kDeckCount; ++d) any = any || deckPlaying(d);
            if (!any) emitTransport(false, openDeck);
        }
        for (Deck &deck : decks) {
            deck.followAt = -1;
            if ((deck.followState.load(std::memory_order_relaxed) & kFollowStarted) != 0) continue;
            deck.followState.store(0, std::memory_order_relaxed);
        }
    }
    moveOpenDeck();
    for (Deck &deck : decks) {
        deck.scheduler.setEndForFollow(false);
        deck.scheduler.setEndAtScene(false);
    }
    for (int32_t d = 0; d < kDeckCount; ++d) {
        Deck &deck = decks[d];
        followFrom[d] = -1;
        int32_t leader;
        int64_t offset, glide;
        unpackFollow(deck.follow.load(std::memory_order_acquire), leader, offset, glide);
        const int32_t jump = deck.followJump.load(std::memory_order_relaxed);
        // Started by following, its leader plays out to its end rather than
        // looping, or after a jump to the end of the scene it was playing.
        const int32_t state = deck.followState.load(std::memory_order_relaxed);
        if (state == kFollowStarted && deck.followLeader >= 0 && deckPlaying(deck.followLeader)) {
            if (jump >= 0) decks[deck.followLeader].scheduler.setEndAtScene(true);
            else decks[deck.followLeader].scheduler.setEndForFollow(true);
        }
        if (leader < 0 || leader == d || deck.transport.launcherMode() || decks[leader].transport.launcherMode() ||
            (deckPlaying(d) && (state & kFollowStarted) != 0)) {
            deck.followAt = -1;
            continue;
        }
        Deck &lead = decks[leader];
        if (deckPlaying(d)) {
            // Already playing, started by hand in clip mode: it carries on where
            // it is and takes over at the leader's end (its playing scene's for
            // a jump), with no gap or overlap.
            deck.followLeader = leader;
            const bool rolling =
                leader == openDeck ? playing && countInFrames <= 0.0 && !linkWaiting && !startPending : lead.playing;
            if (!rolling) {
                // The leader ended on the last block's edge: markLeaderEnded saw [followAt].
                deck.followAt = -1;
                if ((state & kLeaderEnded) != 0) takeOver(d, glide);
                continue;
            }
            if (jump >= 0) lead.scheduler.setEndAtScene(true);
            else lead.scheduler.setEndForFollow(true);
            const int64_t end = jump >= 0 ? lead.scheduler.sceneEndTick() : lead.scheduler.songEndTick();
            deck.followAt = end;
            if (end >= 0 && end < clock.blockEnd()) {
                takeOver(d, glide);
                deck.followAt = -1;
            }
            continue;
        }
        deck.followLeader = leader;
        // While the leader rolls its end is worked out again each block; once
        // it has ended the start found then stands, through a gap.
        const bool rolling =
            leader == openDeck ? playing && countInFrames <= 0.0 && !linkWaiting && !startPending : lead.playing;
        if (rolling && jump >= 0) {
            // A jump: the leader ends with its playing scene. An overlap
            // longer than what's left starts on the leader's next bar line.
            lead.scheduler.setEndAtScene(true);
            const int64_t end = lead.scheduler.sceneEndTick();
            const int64_t bar = std::max<int64_t>(1, lead.scheduler.sceneBarTicks());
            int64_t at = end < 0 ? -1 : end + offset;
            if (end >= 0 && at < clock.blockStart()) at += (clock.blockStart() - at + bar - 1) / bar * bar;
            deck.followAt = at;
            deck.followGlide = glide;
            deck.followEnd = end;
            deck.followBar = bar;
        } else if (rolling) {
            lead.scheduler.setEndForFollow(true);
            const int64_t end = lead.scheduler.songEndTick();
            deck.followAt = end < 0 ? -1 : end + offset;
            deck.followGlide = glide;
            deck.followEnd = end;
            deck.followBar = lead.scheduler.endBarTicks();
        } else if ((state & kLeaderEnded) == 0) {
            // Stopped rather than ended: its end isn't coming.
            deck.followAt = -1;
        } else {
            // In the gap a jump can be moved to another scene, with its glide.
            deck.followGlide = glide;
        }
        if (deck.followAt >= 0 && deck.followAt < clock.blockEnd()) {
            followStart(d, deck.followAt, deck.followGlide, std::max(0, jump));
            deck.followAt = -1;
        }
    }
}

void Engine::followStart(int32_t d, int64_t at, int64_t glide, int32_t scene) {
    Deck &deck = decks[d];
    const float from = clock.bpm();
    if (d == openDeck) playing = true;
    else deck.playing = true;
    deck.transport.startFromAudioThread();
    deck.modTransport.started = true;
    // It becomes the open deck and leads now, so the metronome and recording
    // go with it from its first tick. The elapsed time runs on through the change.
    leadDeck = d;
    openTarget = d;
    moveOpenDeck();
    updateTempoLead();
    // The scene it starts at sets its tempo, which is the jump. A glide starts back
    // at the old tempo and arrives [glide] ticks after the start.
    deck.scheduler.startAt(at, scene);
    followFrom[d] = at > clock.blockStart() ? at : clock.blockStart();
    if (glide > 0 && deck.scheduler.leadsTempo()) {
        const float to = deck.scheduler.sceneTempo();
        clock.setTempo(from);
        clock.rampTempo(to, std::max<int64_t>(1, at + glide - clock.position()));
    }
    deck.followState.fetch_or(kFollowStarted, std::memory_order_relaxed);
}

void Engine::takeOver(int32_t d, int64_t glide) {
    Deck &deck = decks[d];
    const float from = clock.bpm();
    leadDeck = d;
    openTarget = d;
    moveOpenDeck();
    updateTempoLead();
    if (glide > 0 && deck.scheduler.leadsTempo() && !transport.externalSync()) {
        clock.setTempo(from);
        clock.rampTempo(deck.scheduler.sceneTempo(), glide);
    }
    deck.followState.fetch_or(kFollowStarted, std::memory_order_relaxed);
}

Engine::~Engine() { stop(); }

void Engine::start() {
    for (Deck &deck : decks) deck.master.prepare(kSampleRate);
    setLimiter.prepare(kSampleRate);
    retirer.start();
}
void Engine::stop() { retirer.stop(); }

/**
 * The input chain, on the interleaved block about to be published. Separate
 * from renderBlock because it's the one place that deinterleaves and puts
 * back.
 *
 * The tick range is the previous block's since the clock hasn't advanced
 * yet, so a tempo-synced effect on the input is one block (1.3 ms) behind
 * the same effect on a track.
 */
void Engine::runInputChain() {
    float L[kBlockFrames], R[kBlockFrames];
    for (int32_t i = 0; i < kBlockFrames; ++i) {
        L[i] = inputScratch[i * 2];
        R[i] = inputScratch[i * 2 + 1];
    }
    bool stereo = true;
    // Last block's transport, as the clock range is.
    ModTransport inputMod = decks[openDeck].modTransport;
    inputMod.started = inputModStart;
    inputModStart = false;
    for (int32_t s = 0; s < kInputSlots; ++s) {
        if (inputFx[s] == nullptr) continue;
        inputFx[s]->setTransport(inputMod);
        if (inputFx[s]->modActive()) inputFx[s]->setModKey(modKeyFor(openDeck, inputFx[s]->modKeyTrack(), true), 240u + s, inputMod);
        inputFx[s]->block(clock.blockStart(), clock.blockEnd(), clock.bpm());
        inputFx[s]->setTuning(songTuning());
        stereo = inputFx[s]->run(L, R, kBlockFrames, stereo);
    }
    for (int32_t i = 0; i < kBlockFrames; ++i) {
        inputScratch[i * 2] = L[i];
        inputScratch[i * 2 + 1] = stereo ? R[i] : L[i];
    }
}

/**
 * This thread's CPU time in microseconds. Copied from AudioDriver so the
 * engine doesn't depend on the platform layer.
 *
 * Used alongside the wall clock, not instead of it. The deadline is wall
 * time. This tells how much of it was spent computing.
 */
static int64_t threadCpuUs() {
    timespec ts{};
    clock_gettime(CLOCK_THREAD_CPUTIME_ID, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000000 + ts.tv_nsec / 1000;
}

void Engine::renderBlock(const float *in, float *out) {
    const auto t0 = std::chrono::steady_clock::now();
    const int64_t cpu0 = threadCpuUs();
    // An export or freeze runs its frames faster than real time, so the host's
    // beat means nothing to it: the song's tempo rules, and play starts at once.
    hostAside = EngineSettings::get().offlineRender.load(std::memory_order_relaxed);
    for (Deck &deck : decks) deck.transport.setHostAside(hostAside);
    if (hostAside) {
        hostHeld = true;
        hostHeldStamp = hostTimebase.stamp();
        hostHeldFrames = 0;
    }
    // If the tracks will be spread this block, the workers wake while the
    // input and the sequencer run, rather than after.
    {
        int32_t lastTotal = 0;
        for (int32_t r = 0; r < kEngineRacks; ++r) lastTotal += lastRackUs[r];
        if (lastTotal >= wakeFloorUs) pool.wakeEarly();
    }

    // The tuner hears the input first, as it arrived. Costs one branch when
    // it's off, which is almost always.
    tuner.push(in, in != nullptr ? kBlockFrames : 0);

    // Publish the input before anything renders, so a machine reading it
    // gets this block's audio and not the last one's.
    const float gain = inputGain.load(std::memory_order_relaxed);
    const bool chained = inputFx[0] != nullptr || inputFx[1] != nullptr;
    if (in != nullptr && (gain != 1.0f || chained)) {
        for (int32_t i = 0; i < kBlockFrames * 2; ++i) inputScratch[i] = in[i] * gain;
        if (chained) runInputChain();
        InputBus::get().publish(inputScratch, kBlockFrames);
    } else {
        InputBus::get().publish(in, in != nullptr ? kBlockFrames : 0);
    }

    const auto tInput = std::chrono::steady_clock::now();

    // Panic first, so the next thing out of the engine is silence.
    if (panicFlag.exchange(false, std::memory_order_acq_rel)) {
        playing = false;
        startPending = false;
        for (Deck &deck : decks) {
            deck.transport.stopFromAudioThread();
            deck.playing = false;
            deck.scheduler.allNotesOff();
            // Reset the clip players' pass count and free-roll seed. A render
            // panics first, so this is where "from the beginning" happens.
            deck.scheduler.resetClipPlayers();
        }
        for (Deck &deck : decks) deck.followAt = -1;
        updateTempoLead();
        // Panic means silence, so stop any audition and room tone or sweep too.
        audition.stop();
        roomSweep.cancel();
        for (auto &n : mpeChannelNote) n = -1;
        for (int32_t r = 0; r < kEngineRacks; ++r) {
            racks[r].allNotesOff();
            // The taps too, so a keyed mod or a sidechain on the first block
            // after hears silence rather than what played before.
            std::memset(racks[r].keyBuf, 0, sizeof(racks[r].keyBuf));
            std::memset(racks[r].keyPrev, 0, sizeof(racks[r].keyPrev));
            // Parameters jump rather than glide, so the start of a render doesn't
            // depend on what was playing before it.
            if (Machine *m = racks[r].currentMachine()) panicMachine(*m);
            racks[r].jumpChannel();
            for (int32_t s = 0; s < kEffectSlots; ++s) {
                if (Effect *e = racks[r].currentEffect(s)) { e->reset(); e->params().jumpAll(); e->resetMod(); }
            }
            // The input chain too, once. A delay on the input would otherwise
            // keep repeating after a panic.
            if (r == 0) {
                for (Effect *e : inputFx) {
                    if (e != nullptr) { e->reset(); e->params().jumpAll(); e->resetMod(); }
                }
            }
            // The modifiers too. An arpeggiator keeps a step, so without this
            // a render (which panics first) would start part way through its
            // pattern and two exports of the same song would differ.
            for (int32_t s = 0; s < kInputModSlots; ++s) {
                if (InputMod *e = racks[r].currentInputMod(s)) e->reset();
            }
        }
        for (Deck &deck : decks) deck.master.panic();
    }

    // Transport: apply a play/stop the UI asked for, only between blocks.
    // The open deck's has the count-in and Link's wait. Another deck is
    // playing on the clock, so the open deck joins it rather than starting
    // it from the top. False with one song loaded.
    moveOpenDeck();
    Deck &open = decks[openDeck];
    seq::Transport &openTransport = open.transport;
    seq::SceneScheduler &openScheduler = open.scheduler;
    bool othersPlaying = false;
    for (int32_t d = 0; d < kDeckCount; ++d) othersPlaying = othersPlaying || (d != openDeck && decks[d].playing);
    // The set was playing before this block's requests: a stop that leaves
    // nothing playing sends MIDI stop once, after every deck's.
    const bool setWasPlaying = playing || othersPlaying;
    bool stopApplied = false;
    if (openTransport.applyRequests()) {
        if (openTransport.isPlaying()) {
            if (!othersPlaying) clock.reset();
            playedFrames = 0;
            // A count-in is some bars of clicks before the song moves. The
            // clock runs through them (it counts the clicks) but the scheduler
            // isn't started, so nothing sounds or records until it's done. The
            // bars are the song's, so 7/8 counts seven.
            //
            // Only when armed. A count-in is for recording, so a plain play
            // doesn't make you sit through four bars of clicks.
            // Started by a note (Transport::startsOnNote), the note was the
            // downbeat: no count-in, and the notes waiting are kept.
            // Joining another deck's clock, it starts at once: no count-in and no wait for Link.
            const int32_t bars = transport.isRecordArmed() && !noteStart && !othersPlaying ? transport.countInBarsWanted() : 0;
            const int64_t ticks = bars > 0 ? static_cast<int64_t>(bars) * openScheduler.songTicksPerBar() : 0;
            // Counted in frames, as a double. A block is 0.64 ticks at 120 bpm,
            // so counting whole ticks per block would drain the count too fast
            // and at some tempos never drain at all.
            countInFrames = static_cast<double>(ticks) * clock.samplesPerTickNow();
            countInPerTick = clock.samplesPerTickNow();
            preRollFrames = countInPerTick * static_cast<double>(kPreRollTicks);
            if (!noteStart) earlyCount = 0;
            startPending = countInFrames <= 0.0;
            // With Link, a plain play waits for the session's next downbeat so
            // we join its phase. A count-in has its own bar line, so it doesn't
            // wait. The pull brings its bar into line over the next one.
            //
            // Only when there are peers. Link is often left on with nobody else
            // in the session, and waiting up to a bar alone just looks like play
            // is broken.
            //
            // The host's beat always waits: stopped is the one time the phase
            // can be set outright, so play starts on the host's bar line.
            linkWaiting = startPending && linkInSession && !othersPlaying &&
                          ((transport.followingLink() && timebase.load(std::memory_order_acquire) != nullptr) ||
                           (transport.followingHost() && !hostAside));
            if (linkWaiting) startPending = false;
        } else {
            openScheduler.allNotesOff();
            openScheduler.stopLauncher();
            openTransport.clearLaunchRequests();
            linkWaiting = false;
            timing = false;
            // If a lane pressed repeat and playback stopped before release, the
            // song would keep looping a beat in silence.
            open.master.perform.release();
            // And any mute waiting for a bar that won't come now.
            for (int32_t r = 0; r < kRackCount; ++r) pendingParams[openDeck * kRackCount + r].waiting = false;
            noteStart = false;
            passEnd = -1;
            // Stop goes back to the start of the song. There's no separate
            // pause, and a stop button is expected to go back to the top.
            //
            // Not in clip mode: every track is somewhere different so there's no
            // start to go back to, and stopping there has its own two-step
            // behaviour.
            if (!openTransport.launcherMode()) {
                if (!othersPlaying) clock.reset();
                openScheduler.start(0);
            }
            stopApplied = true;
        }
        playing = openTransport.isPlaying();
        updateTempoLead();
        if (playing && !othersPlaying) emitTransport(true, openDeck);
    }
    // Counting in. The clock is advanced by hand here because the
    // scheduler, which normally drives it, isn't running yet.
    countInAtStart = countInFrames;
    if (countInFrames > 0.0) {
        countInFrames -= static_cast<double>(kBlockFrames);
        if (countInFrames <= 0.0) {
            countInFrames = 0.0;
            startPending = true; // the bar line the count-in was counting to
        }
    }
    transport.publishCountIn(countInPerTick > 0.0
                                 ? static_cast<int64_t>(countInFrames / countInPerTick)
                                 : 0);

    // A rewind while stopped: move the playhead to the start of the song so
    // the readout shows it. Before the start below, so a play in the same
    // block starts from there.
    if (openTransport.takeRewind()) {
        if (!othersPlaying) clock.reset();
        openScheduler.start(0);
    }

    bool startedInLauncher = false;
    open.modTransport.started = false;
    if (startPending) {
        startedInLauncher = openTransport.launcherMode();
        open.modTransport.started = true;
        inputModStart = true;
        if (openTransport.takeContinued()) {
            openScheduler.resume();
        } else {
            openScheduler.start(openTransport.requestedStartScene());
            playedFrames = 0;
        }
        timing = true;
        startPending = false;
    }

    // The other decks' play and stop, after the open deck's so a play on
    // every deck in one block starts them all on the same tick. No count-in
    // or Link wait: those are the set's, on the open deck.
    for (int32_t d = 0; d < kDeckCount; ++d) {
        if (d == openDeck) continue;
        Deck &deck = decks[d];
        deck.modTransport.started = false;
        if (deck.transport.applyRequests()) {
            if (deck.transport.isPlaying()) {
                startDeck(d, deck.transport.requestedStartScene());
            } else {
                stopDeck(d);
                stopApplied = true;
            }
        }
        if (deck.transport.takeRewind() && !deck.playing) deck.scheduler.start(0);
    }
    bool setPlaying = playing;
    for (int32_t d = 0; d < kDeckCount; ++d) setPlaying = setPlaying || (d != openDeck && decks[d].playing);
    stopSent = stopApplied && setWasPlaying && !setPlaying;
    if (stopSent) emitTransport(false, openDeck);

    drainClockIn();
    followExternal();
    followTimebase();

    if (racks[0].midiOutBound() == false) {
        for (int32_t r = 0; r < kEngineRacks; ++r) racks[r].bindMidiOut(&midiOut, r);
    }
    for (int32_t r = 0; r < kEngineRacks; ++r) racks[r].updateMidiOut(framesRendered);

    clock.advance(kBlockFrames);
    // Mounts before parameters. The UI queues a unit and then its values, so
    // this order puts the values on the new unit, not the old one.
    applyMounts();
    // Before the notes, so the block that starts recording knows when it did
    // and the block that ends a pass records none.
    endPassIfDone();
    drainMidi();
    drainParams();
    followDecks();

    // Which decks take part this block. The open deck is always rendered,
    // for its click and count-in. Another is rendered while a machine is on
    // it or its tails ring, and sequenced while it plays too, so an empty
    // deck costs nothing. Deck 0 is always sequenced, for the set's transport.
    bool sequenced[kDeckCount];
    for (int32_t d = 0; d < kDeckCount; ++d) {
        Deck &deck = decks[d];
        bool any = false;
        for (int32_t r = 0; r < kRackCount && !any; ++r) any = deck.racks[r].isActive();
        if (any) deck.quietBlocks = 0;
        deck.live = any || deck.quietBlocks < kQuietBlocks || d == openDeck;
        sequenced[d] = deck.live || deckPlaying(d) || d == 0 || d == openDeck;
    }

    // Does any rack play frozen audio? Decided before the scheduler fires,
    // since a frozen rack gets no notes.
    for (int32_t d = 0; d < kDeckCount; ++d) {
        if (!sequenced[d]) continue;
        Deck &deck = decks[d];
        seq::SceneScheduler &sched = deck.scheduler;
        const bool on = deckPlaying(d);
        // The song is moving: not counting in and not waiting on Link's
        // downbeat. A start found by followTimebase() above is taken at the
        // top of the next block, so it rolls from there with the scheduler.
        // Only the open deck counts in or waits.
        const bool rolling = d == openDeck ? playing && countInFrames <= 0.0 && !linkWaiting && !startPending : on;
        // Where this block starts in the bar, as the metronome counts it: from
        // the transport's zero in clip mode, from the scene's start otherwise.
        const bool launching = sched.launcherActive();
        const int32_t ticksPerBar = std::max<int32_t>(1, launching ? sched.songTicksPerBar() : sched.barTicks());
        const int64_t barFrom = launching ? clock.blockStart() : sched.currentTickInIteration();
        const int64_t tickInBar = ((barFrom % ticksPerBar) + ticksPerBar) % ticksPerBar;
        const int64_t pair = deck.swingPair.load(std::memory_order_relaxed);
        deck.modTransport.rolling = rolling;
        deck.modTransport.swingPair = pair;
        const double countInTicks =
            d == openDeck && countInAtStart > 0.0 && countInPerTick > 0.0 ? countInAtStart / countInPerTick : 0.0;
        // Per rack, because in clip mode racks can be on different scenes
        // and frozen audio is stored per track and scene.
        for (int32_t r = 0; r < kRackCount; ++r) {
            Rack &rack = deck.racks[r];
            rack.updateFrozen(sched.rackSceneId(r), clock.bpm(), on, clock.isRamping());
            // And tell the machine, for machines that play the arrangement
            // rather than notes.
            rack.updateScene(sched.rackSceneId(r), sched.rackCycleTick(r), on, rolling,
                             clock.blockStart(), tickInBar, ticksPerBar, pair, countInTicks);
            // Both from before the scheduler moves on: the offset is still the
            // one the last block ended on, as the cycle tick is.
            clipStartTick[d * kRackCount + r] = clock.blockStart() + deck.modTransport.songOffset - sched.rackCycleTick(r);
        }
    }

    // Where in the scene each deck's block starts, before the scheduler moves on.
    int64_t tickStarts[kDeckCount];
    const seq::SceneInfo *scenesBefore[kDeckCount];
    int32_t repeatsBefore[kDeckCount];
    for (int32_t d = 0; d < kDeckCount; ++d) {
        tickStarts[d] = decks[d].scheduler.currentTickInIteration();
        scenesBefore[d] = decks[d].scheduler.currentSceneInfo();
        repeatsBefore[d] = decks[d].scheduler.currentRepeat();
    }
    // The open deck may have moved at a change in followDecks above.
    Deck &openNow = decks[openDeck];
    const int64_t tickStart = tickStarts[openDeck];
    const seq::SceneInfo *sceneBefore = scenesBefore[openDeck];

    // While counting in, the transport is playing (the clock runs and
    // counts the clicks) but the scheduler mustn't, or the song would
    // play under its own count-in.
    const bool counting = countInFrames > 0.0;
    // The bus renders count-in clicks even with the metronome off, and
    // borrows the limiter's headroom for them.
    openNow.master.setCountingIn(counting);
    // What the scheduler sends each rack is queued for the rack's own job.
    for (int32_t d = 0; d < kDeckCount; ++d) {
        if (!sequenced[d]) continue;
        for (int32_t r = 0; r < kRackCount; ++r) decks[d].racks[r].queue();
    }
    if (playing && !counting) {
        openNow.scheduler.setSwingPair(openNow.swingPair.load(std::memory_order_relaxed));
        if (!openNow.scheduler.process(followFrom[openDeck] >= 0 ? followFrom[openDeck] : clock.blockStart(), clock.blockEnd())) {
            openNow.scheduler.allNotesOff();
            openNow.transport.stopFromAudioThread();
            playing = false;
            markLeaderEnded(openDeck);
            updateTempoLead();
        }
    } else if (!counting) {
        openNow.scheduler.applyIdleTempo();
    }
    for (int32_t d = 0; d < kDeckCount; ++d) {
        if (d == openDeck || !sequenced[d]) continue;
        Deck &deck = decks[d];
        if (deck.playing) {
            deck.scheduler.setSwingPair(deck.swingPair.load(std::memory_order_relaxed));
            if (!deck.scheduler.process(followFrom[d] >= 0 ? followFrom[d] : clock.blockStart(), clock.blockEnd())) {
                deck.scheduler.allNotesOff();
                deck.transport.stopFromAudioThread();
                deck.playing = false;
                markLeaderEnded(d);
                updateTempoLead();
            }
        } else {
            deck.scheduler.applyIdleTempo();
        }
    }
    // The inserts' mods follow the song's position, from where the scheduler
    // ended this block, so a loop or a scene jump inside it lands on the
    // block's end. Stopped, counting in or waiting on Link's downbeat, they run from where play will
    // start: the start scene's tick, less the ticks the count-in has left so
    // its last click lands on the song's phase. Clip mode has none, so it
    // keeps the one it had: 0 from a start, or the song's where it took over.
    if (!openNow.scheduler.launcherActive() && !openNow.transport.launcherMode()) {
        if (playing && !counting && !linkWaiting) {
            openNow.modTransport.songOffset = openNow.scheduler.songTickOffset();
        } else {
            const int64_t from = openNow.scheduler.songTickAtStartOf(openNow.transport.requestedStartScene());
            const double left = counting && countInPerTick > 0.0 ? countInFrames / countInPerTick : 0.0;
            openNow.modTransport.songOffset = counting ? from - std::llround(clock.phase() + left) : from;
        }
    } else if (startedInLauncher) {
        openNow.modTransport.songOffset = 0;
    }
    // The same for the other decks, which have no count-in or Link wait.
    for (int32_t d = 0; d < kDeckCount; ++d) {
        Deck &deck = decks[d];
        if (d == openDeck || !sequenced[d]) continue;
        if (!deck.scheduler.launcherActive() && !deck.transport.launcherMode()) {
            deck.modTransport.songOffset = deck.playing ? deck.scheduler.songTickOffset()
                                                        : deck.scheduler.songTickAtStartOf(deck.transport.requestedStartScene());
        } else if (deck.modTransport.started && deck.transport.launcherMode()) {
            deck.modTransport.songOffset = 0;
        }
    }

    // 24 pulses per quarter note, which at 240 PPQN is exactly every tenth
    // tick at any tempo. The clock runs whether or not the transport does,
    // as the MIDI spec asks.
    emitClock(clock.blockStart(), clock.blockEnd());

    // Metronome: every click boundary this block crossed, at its own sample
    // offset. The step is a bar or a division of the beat, and the accent
    // marks which, so fast divisions don't hide the beat.
    // A count-in always clicks, even with the metronome off. The open deck
    // counts the bars and its master sounds the click.
    MasterBus &openMaster = openNow.master;
    seq::SceneScheduler &openSched = openNow.scheduler;
    auto accentFor = [](int64_t tickInBar, int64_t ticksPerBar) {
        if (ticksPerBar > 0 && tickInBar % ticksPerBar == 0) return static_cast<int32_t>(dsp::Click::Bar);
        if (tickInBar % kPPQN == 0) return static_cast<int32_t>(dsp::Click::Beat);
        return static_cast<int32_t>(dsp::Click::Division);
    };
    auto sound = [&](int32_t accent, double at, int64_t tick) {
        openMaster.clickAt(accent, static_cast<int32_t>(at < 0.0 ? 0.0 : at));
        ++clicksSounded;
        if (accent == dsp::Click::Bar) lastBarClick = tick;
    };
    const bool clickOn = openMaster.clickEnabled() && openMaster.clickAllowed(transport.isRecordArmed());
    if (!playing && !counting && clickOn) {
        // A change's gap: the click carries on as if the ended song's bars did, up to the next song's start.
        for (int32_t d = 0; d < kDeckCount; ++d) {
            const Deck &next = decks[d];
            if (d == openDeck || next.followAt < 0 || next.followLeader != openDeck || next.followEnd < 0 ||
                (next.followState.load(std::memory_order_relaxed) & kLeaderEnded) == 0) {
                continue;
            }
            const int64_t bar = std::max<int64_t>(1, next.followBar);
            const int64_t step = openMaster.clickStepTicks() > 0 ? openMaster.clickStepTicks() : bar;
            const int64_t from = std::max(clock.blockStart(), next.followEnd);
            const int64_t to = std::min(clock.blockEnd(), next.followAt);
            int64_t t = next.followEnd + ((from - next.followEnd + step - 1) / step) * step;
            for (; t < to; t += step) {
                sound(accentFor(t - next.followEnd, bar), clock.frameOffsetOfTick(t, kBlockFrames), t);
            }
            break;
        }
    }
    if ((playing && clickOn) || counting) {
        const int64_t stepTicks = openMaster.clickStepTicks();

        if (counting || openSched.launcherActive()) {
            // No scene owns the bar line in clip mode, so the song's
            // signature counts from the transport's zero.
            const int64_t ticksPerBar = openSched.songTicksPerBar();
            // A count-in counts beats, whatever the metronome is set to.
            const int64_t step = counting ? kPPQN
                                          : (stepTicks > 0 ? stepTicks : (ticksPerBar > 0 ? ticksPerBar : kPPQN));
            const int64_t from = clock.blockStart(), to = clock.blockEnd();
            int64_t t = (from / step) * step;
            if (t < from) t += step;
            for (; t < to; t += step) {
                sound(accentFor(t % ticksPerBar, ticksPerBar), clock.frameOffsetOfTick(t, kBlockFrames), t);
            }
        } else if (sceneBefore != nullptr) {
            const int64_t tickEnd = openSched.currentTickInIteration();
            const int64_t ticksPerBar = sceneBefore->ticksPerBar;
            const int64_t iterLen = sceneBefore->iterationTicks() > 0 ? sceneBefore->iterationTicks() : ticksPerBar;
            const int64_t step = stepTicks > 0 ? stepTicks : (ticksPerBar > 0 ? ticksPerBar : kPPQN);
            // The offset comes from the clock, which knows the sub-tick
            // phase. Working it out from the block start would make clicks
            // up to a tick late (2 ms at 120 bpm). An offset past this block
            // carries into the next one, which fast divisions need. A deck
            // a change started this block counts from its first tick.
            const int64_t absStart = followFrom[openDeck] >= 0 ? followFrom[openDeck] : clock.blockStart();
            auto clicksIn = [&](int64_t from, int64_t to, int64_t baseOffsetTicks) {
                int64_t t = (from / step) * step;
                if (t < from) t += step;
                for (; t < to; t += step) {
                    const int64_t abs = absStart + baseOffsetTicks + t - from;
                    sound(accentFor(t % ticksPerBar, ticksPerBar), clock.frameOffsetOfTick(abs, kBlockFrames), abs);
                }
            };
            if (tickEnd >= tickStart) {
                clicksIn(tickStart, tickEnd, 0);
            } else { // wrapped an iteration inside this block
                clicksIn(tickStart, iterLen, 0);
                clicksIn(0, tickEnd, iterLen - tickStart);
            }
        }
    }

    // Scene fades: in over the first bar of the first pass, out over the last
    // bar of the last pass. Worked out from each deck's position each block.
    float fades[kDeckCount];
    for (int32_t d = 0; d < kDeckCount; ++d) {
        float &fade = fades[d];
        fade = 1.0f;
        const seq::SceneInfo *sc = scenesBefore[d];
        const int64_t at = tickStarts[d];
        if (deckPlaying(d) && sc != nullptr && !decks[d].scheduler.launcherActive()) {
            const int64_t tpb = sc->ticksPerBar;
            const int64_t iterLen = sc->iterationTicks();
            if (sc->fadeIn && repeatsBefore[d] == 0 && at < tpb) {
                fade = static_cast<float>(at) / static_cast<float>(tpb);
            } else if (sc->fadeOut && repeatsBefore[d] == sc->repeat - 1 && at >= iterLen - tpb) {
                fade = static_cast<float>(iterLen - at) / static_cast<float>(tpb);
            }
        }
    }

    const auto tSeq = std::chrono::steady_clock::now();

    // Render the racks, then the masters.
    int32_t *rackUsThisBlock = blockRackUs;
    bool *rackFrozenThisBlock = blockRackFrozen;
    for (int32_t r = 0; r < kEngineRacks; ++r) {
        blockRackUs[r] = 0;
        blockRackFrozen[r] = false;
    }
    // Sources before listeners. A rack whose compressor, gate or filter
    // listens to another is rendered after it, so the duck lands in the same
    // block as the kick. Worked out every block because a sidechain is a
    // parameter and can be automated. If two racks listen to each other, the
    // lower-numbered one goes first and hears the other a block late. A
    // rack only listens within its own deck.
    int32_t order[kEngineRacks];
    int32_t ordered = 0;
    for (int32_t d = 0; d < kDeckCount; ++d) {
        if (!decks[d].live) continue;
        sidechainOrder(d, order + ordered);
        for (int32_t n = 0; n < kRackCount; ++n) renderPlace[order[ordered + n]] = n;
        ordered += kRackCount;
    }
    // Last block's taps, for a listener that renders before its source.
    for (int32_t n = 0; n < ordered; ++n) {
        Rack &rack = racks[order[n]];
        std::memcpy(rack.keyPrev, rack.keyBuf, sizeof(rack.keyBuf));
    }
    // Each playing rack is a job. One that listens to a rack rendering before
    // it waits for that rack; one that renders after hears last block's key
    // and waits for nothing. On the workers, the audio thread works too.
    int32_t jobOf[kEngineRacks];
    for (int32_t &j : jobOf) j = -1;
    int32_t jobs = 0;
    for (int32_t n = 0; n < ordered; ++n) {
        const int32_t r = order[n];
        if (racks[r].isActive()) {
            jobOf[r] = jobs;
            jobRack[jobs++] = r;
        }
    }
    uint32_t needs[kEngineRacks]{};
    int32_t pick[kEngineRacks];
    for (int32_t j = 0; j < jobs; ++j) {
        const int32_t r = jobRack[j];
        const int32_t base = r / kRackCount * kRackCount;
        const auto need = [&](int32_t track) {
            if (track < 0 || track >= kRackCount) return;
            const int32_t source = base + track;
            if (source != r && jobOf[source] >= 0 && renderPlace[source] < renderPlace[r]) {
                needs[j] |= 1u << jobOf[source];
            }
        };
        for (int32_t s = 0; s < kEffectSlots; ++s) {
            if (Effect *e = racks[r].currentEffect(s)) need(e->sidechainRack());
        }
        if (Machine *m = racks[r].currentMachine()) need(m->sidechainRack());
        // Heaviest first, by last block's cost; ties keep the render order.
        int32_t at = j;
        while (at > 0 && lastRackUs[jobRack[pick[at - 1]]] < lastRackUs[r]) {
            pick[at] = pick[at - 1];
            --at;
        }
        pick[at] = j;
    }
    int32_t lastTotal = 0;
    for (int32_t r = 0; r < kEngineRacks; ++r) lastTotal += lastRackUs[r];
    pool.run(jobs, needs, pick, &Engine::rackJob, this, lastTotal >= wakeFloorUs);
    if (const int32_t waited = pool.lastWaitUs(); waited > workerWaitPeakUs.load(std::memory_order_relaxed)) {
        workerWaitPeakUs.store(waited, std::memory_order_relaxed);
    }
    // What the racks sent out while rendering, in render order.
    for (int32_t j = 0; j < jobs; ++j) racks[jobRack[j]].sendHeld();
    for (int32_t r = 0; r < kEngineRacks; ++r) lastRackUs[r] = blockRackUs[r];
    // Anything queued for a rack with nothing to render it.
    for (int32_t d = 0; d < kDeckCount; ++d) {
        if (!sequenced[d]) continue;
        for (int32_t r = 0; r < kRackCount; ++r) decks[d].racks[r].playQueued();
    }
    // Read after the racks, which is where a lane on a rack's output lands.
    settleRouting();

    const auto tRacks = std::chrono::steady_clock::now();

    // The set's performance effects: one deck's master hands them to the set
    // output while that deck renders.
    const int32_t performDeck = setPerformDeck.load(std::memory_order_relaxed);
    const bool performSet = performDeck >= 0 && performDeck < kDeckCount && decks[performDeck].live;
    for (int32_t d = 0; d < kDeckCount; ++d) decks[d].master.setPerformElsewhere(performSet && d == performDeck);

    // Each live deck's master into its own buffer, then the set mix through
    // the song faders and the crossfader. At unity and the centre every gain
    // is exactly 1, so one song alone on either deck is untouched.
    float gains[kDeckCount];
    static_assert(kDeckCount == 2, "the crossfader mixes two decks");
    crossfadeGains(crossfader.load(std::memory_order_relaxed), gains[0], gains[1]);
    int32_t liveDecks = 0;
    for (int32_t d = 0; d < kDeckCount; ++d) {
        Deck &deck = decks[d];
        if (!deck.live) {
            std::memset(deck.out, 0, sizeof(deck.out));
            trackSilence(d, 0.0f);
            continue;
        }
        renderMaster(d, deck.out, fades[d]);
        float peak = 0.0f;
        for (int32_t i = 0; i < kBlockFrames * 2; ++i) peak = std::fmax(peak, std::fabs(deck.out[i]));
        mixDeck(d, deck.out, out, gains[d], liveDecks == 0);
        ++liveDecks;
        trackSilence(d, peak);
        // With no machine left, it keeps rendering until a second of silence
        // (about -100 dB) says its reverbs and delays are done.
        bool any = false;
        for (int32_t r = 0; r < kRackCount && !any; ++r) any = deck.racks[r].isActive();
        deck.quietBlocks = any || peak > 1e-5f ? 0 : std::min(deck.quietBlocks + 1, kQuietBlocks);
    }
    if (liveDecks == 0) std::memset(out, 0, sizeof(float) * kBlockFrames * 2);
    const bool mixing = performSet || liveDecks > 1;
    if (mixing) {
        if (!setLimiting) {
            setLimiter.reset();
            setLimiter.set(0.0f, 1.0f); // no drive, just under full scale
            setLimiting = true;
        }
        for (int32_t i = 0; i < kBlockFrames; ++i) {
            setLimitL[i] = out[i * 2];
            setLimitR[i] = out[i * 2 + 1];
        }
        if (performSet) decks[performDeck].master.perform.process(setLimitL, setLimitR, kBlockFrames, clock.bpm());
        setLimiter.processNow(setLimitL, setLimitR);
        for (int32_t i = 0; i < kBlockFrames; ++i) {
            out[i * 2] = setLimitL[i];
            out[i * 2 + 1] = setLimitR[i];
        }
    } else {
        setLimiting = false;
    }
    {
        float peak = 0.0f;
        for (int32_t i = 0; i < kBlockFrames * 2; ++i) peak = std::fmax(peak, std::fabs(out[i]));
        if (peak > setPeakHold.load(std::memory_order_relaxed)) setPeakHold.store(peak, std::memory_order_relaxed);
    }
    if (!hostAside) setRecorder.push(out, kBlockFrames);

    const auto tMaster = std::chrono::steady_clock::now();

    // A room sweep or its level tone takes the output over, so the song is
    // muted, and records the raw input from this same block. Never in an
    // export or freeze, which would eat the sweep and print it.
    const bool sweeping = !hostAside && roomSweep.process(in, out, kBlockFrames);

    // Monitoring is after the master so it's heard at the master's level,
    // and isn't recorded when capturing the input.
    const InputBus &bus = InputBus::get();
    if (capture.armed()) {
        const int64_t framesBefore = capture.pushed();
        if (capture.source() != Capture::FromInput) {
            capture.push(out, kBlockFrames);
        } else if (bus.live()) {
            capture.push(bus.block(), kBlockFrames);
        } else {
            // No input open: record silence, and the screen can show it via
            // deaf(). Never fall back to recording the output.
            capture.pushSilence(kBlockFrames);
        }
        // Stamp where the song was. The mark uses the frame count from
        // before this block's push, which is the frame the cell starts at.
        //
        // If the ring dropped anything, every frame index after it is wrong,
        // so the marks are poisoned.
        //
        // Not while counting in or stopped. The scheduler's tick stands still
        // during a count-in, so a mark there would put the count-in's silence
        // at the top of the take. A stop while recording writes an end mark
        // instead, so the take ends where the song did.
        const int32_t armed = armedRack.load(std::memory_order_relaxed);
        // The armed rack is an engine rack, on whichever deck its song is.
        if (armed >= 0 && armed < kEngineRacks) {
            const int32_t armedDeck = armed / kRackCount, track = armed % kRackCount;
            const seq::SceneScheduler &sched = decks[armedDeck].scheduler;
            const bool rolling = armedDeck == openDeck ? playing && !counting : decks[armedDeck].playing;
            if (rolling) {
                if (capture.overflowed()) marks.poison();
                marks.observe(framesBefore, sched.rackSceneId(track),
                              sched.rackCycleTick(track), sched.rackCycleTicks(track),
                              clock.bpm(), clock.frameOffsetOfTick(clock.blockEnd(), kBlockFrames),
                              clock.samplesPerTickNow());
            } else {
                marks.halt(framesBefore);
            }
        }
    }
    // After the capture, like the monitor, so auditioning a file doesn't
    // get recorded into the take.
    if (!sweeping) audition.mix(out, kBlockFrames);

    const float monitor = monitorLevel.load(std::memory_order_relaxed);
    if (monitor > 0.0001f && bus.live() && !sweeping) {
        const float *src = bus.block();
        for (int32_t i = 0; i < kBlockFrames * 2; ++i) out[i] += src[i] * monitor;
    }

    for (Deck &deck : decks) deck.transport.publishPosition(deck.scheduler.packedPosition());
    if (timing) playedFrames += kBlockFrames;
    transport.publishElapsed(playedFrames * 1000 / kSampleRate);
    framesRendered += kBlockFrames;
    framesOut.store(framesRendered, std::memory_order_release);

    // Block budget at 48 kHz / 64 frames is 1333 us.
    const auto tEnd = std::chrono::steady_clock::now();
    const auto us = std::chrono::duration_cast<std::chrono::microseconds>(tEnd - t0).count();
    const float pct = static_cast<float>(us) / 1333.3f * 100.0f;
    load.store(load.load(std::memory_order_relaxed) * 0.95f + pct * 0.05f, std::memory_order_relaxed);

    // The same span again as a peak rather than an average. The EMA above
    // decays before anyone reads it, so this shows how bad a dropout got.
    //
    // Was this block interrupted, or slow? Every span above is wall time, so
    // if the thread is taken off its core mid-block, whatever was being timed
    // gets blamed for it (a frozen rack showing 0.92 ms, or 20 ms in the
    // sequencer). Comparing the block's wall and CPU time catches this with
    // two clock reads. Timing every rack on the CPU clock would take 22, and
    // CLOCK_THREAD_CPUTIME_ID is a real syscall here. If the whole block ran
    // uninterrupted, every span inside it can be trusted.
    const int64_t cpuUs = threadCpuUs() - cpu0;
    // Time spent waiting for a worker's track isn't an interruption, though
    // the thread may have slept through it.
    const int32_t waitedUs = pool.lastWaitUs();
    const bool interrupted = us - cpuUs - waitedUs > kPreemptedUs;
    // An EMA of how often blocks are interrupted, so a per-track list that
    // never updates can be told apart from one with nothing to report. Like
    // the driver's stall counter, it says whether to optimise the DSP or
    // look at scheduling.
    const float wasInterrupted = interrupted ? 100.0f : 0.0f;
    interruptedPct.store(interruptedPct.load(std::memory_order_relaxed) * 0.99f + wasInterrupted * 0.01f,
                         std::memory_order_relaxed);
    if (interrupted) return;

    // CPU time rather than elapsed time. They're the same on a clean block,
    // and this only runs on clean blocks, unless it waited for a worker, when
    // the block took as long as the wait made it.
    keepPeak(blockPeak, static_cast<int32_t>(waitedUs > 0 ? us : cpuUs));
    const auto span = [](auto a, auto b) {
        return static_cast<int32_t>(std::chrono::duration_cast<std::chrono::microseconds>(b - a).count());
    };
    keepPeak(phasePeak[static_cast<size_t>(Phase::Input)], span(t0, tInput));
    keepPeak(phasePeak[static_cast<size_t>(Phase::Sequencer)], span(tInput, tSeq));
    keepPeak(phasePeak[static_cast<size_t>(Phase::Racks)], span(tSeq, tRacks));
    keepPeak(phasePeak[static_cast<size_t>(Phase::Master)], span(tRacks, tMaster));
    keepPeak(phasePeak[static_cast<size_t>(Phase::Capture)], span(tMaster, tEnd));
    for (int32_t r = 0; r < kEngineRacks; ++r) {
        if (rackUsThisBlock[r] > rackPeak[r].load(std::memory_order_relaxed)) {
            rackPeakFrozen[r].store(rackFrozenThisBlock[r], std::memory_order_relaxed);
        }
        keepPeak(rackPeak[r], rackUsThisBlock[r]);
        keepDecaying(rackRecent[r], rackUsThisBlock[r]);
        // Only blocks where this rack did something, so a track playing in
        // one scene reports what it costs while playing.
        if (rackUsThisBlock[r] > 0) {
            std::atomic<int32_t> &bin = rackHist[r][bucketOf(rackUsThisBlock[r])];
            bin.store(bin.load(std::memory_order_relaxed) + 1, std::memory_order_relaxed);
        }
    }
}

void Engine::rackJob(void *engine, int32_t job) {
    Engine &e = *static_cast<Engine *>(engine);
    const int32_t r = e.jobRack[job];
    e.renderRack(r, &e.blockRackUs[r], &e.blockRackFrozen[r]);
}

void Engine::renderMaster(int32_t d, float *out, float fade) {
    Deck &deck = decks[d];
    MasterBus &bus = deck.master;
    const ModTransport &mt = deck.modTransport;
    // The same tick range the racks give their inserts, so a tempo-synced
    // effect behaves the same on a track or a send. Every rack has rendered
    // by now, so the sends' sidechain keys are always this block's.
    for (int32_t s = 0; s < kSendSlots; ++s) {
        if (Effect *e = bus.send(s)) {
            e->setKey(keyFor(d, e->sidechainRack(), -1));
            e->setTransport(mt);
            if (e->modActive()) e->setModKey(modKeyFor(d, e->modKeyTrack()), 210u + s, mt);
        }
    }
    for (int32_t s = 0; s < kMasterInsertSlots; ++s) {
        if (Effect *e = bus.insert(s)) {
            e->setKey(keyFor(d, e->sidechainRack(), -1));
            e->setTransport(mt);
            if (e->modActive()) e->setModKey(modKeyFor(d, e->modKeyTrack()), 200u + s, mt);
        }
    }
    for (int32_t g = 0; g < kGroupSlots; ++g) {
        for (int32_t s = 0; s < kGroupInsertSlots; ++s) {
            if (Effect *e = bus.groupInsert(g, s)) {
                e->setKey(keyFor(d, e->sidechainRack(), -1));
                e->setTransport(mt);
                if (e->modActive()) e->setModKey(modKeyFor(d, e->modKeyTrack()), 220u + g * kGroupInsertSlots + s, mt);
            }
        }
    }
    // Where this block began to a fraction of a tick: the tick at the
    // block's end minus the frames between the block's start and that tick.
    bus.perform.setTransport(
        deckPlaying(d), static_cast<double>(clock.blockEnd()) -
                            clock.frameOffsetOfTick(clock.blockEnd(), kBlockFrames) / clock.samplesPerTickNow());
    bus.setTuning(deck.songTuning());
    bus.process(deck.racks, kRackCount, out, kBlockFrames, clock.bpm(), fade, clock.blockStart(), clock.blockEnd());
}

void Engine::renderRack(int32_t r, int32_t *usOut, bool *frozenOut) {
    Rack &rack = racks[r];
    // An engine rack: its deck, and its track within the deck's song.
    const int32_t d = r / kRackCount;
    const int32_t track = r % kRackCount;
    const Deck &deck = decks[d];
    const ModTransport &modTransport = deck.modTransport;
    const auto tRack = std::chrono::steady_clock::now();
    // On a worker, what it sends out waits for the audio thread (sendHeld).
    rack.holdOutgoing();
    // The notes, lanes and words the scheduler sent, first, as they would
    // have landed at the block's start.
    rack.playQueued();
    // Give each detector its key for this block (see keyFor), or silence for
    // an empty rack.
    // A track's inserts also get its swing, counted from its clip's start.
    ModTransport trackTransport = modTransport;
    trackTransport.swing = rack.channelTarget(Rack::Swing);
    trackTransport.swingFrom = clipStartTick[r];
    for (int32_t s = 0; s < kEffectSlots; ++s) {
        if (Effect *e = rack.currentEffect(s)) {
            e->setKey(keyFor(d, e->sidechainRack(), r));
            e->setTransport(trackTransport);
            // Keyed by the track, so a song sounds the same on either deck.
            if (e->modActive()) e->setModKey(modKeyFor(d, e->modKeyTrack()), 1u + track * kEffectSlots + s, trackTransport);
        }
    }
    // A machine can listen too: Diction mouthing another track's sound.
    if (Machine *m = rack.currentMachine()) {
        m->setKey(keyFor(d, m->sidechainRack(), r));
        // The clock has already moved past this block, so back by a block for where it starts.
        m->onSongTick(clock.phase() - kBlockFrames / clock.samplesPerTickNow() + static_cast<double>(modTransport.songOffset));
    }
    if (rack.frozenActive()) {
        rack.syncFrozen(deck.scheduler.rackTick(track), clock.bpm());
    } else {
        rack.onBlock(clock.blockStart(), clock.blockEnd(), clock.bpm());
    }
    rack.render(kBlockFrames);
    // Held rather than published, since whether it was a cost or an
    // interruption isn't known until the whole block is timed.
    *usOut = static_cast<int32_t>(
        std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now() - tRack).count());
    *frozenOut = rack.frozenActive();
}

void Engine::settleRouting() {
    // output 1..4 is a mixer group, anything else is the master.
    for (int32_t r = 0; r < kEngineRacks; ++r) {
        Rack &rack = racks[r];
        const int32_t g = rack.outputRequested();
        rack.routedTo = rack.isActive() && g >= 0 && g < kGroupSlots ? g : -1;
    }
}

const float *Engine::keyFor(int32_t deck, int32_t track, int32_t self) const {
    static const float kSilence[kBlockFrames] = {};
    if (track < 0 || track >= kRackCount) return nullptr; // its own input
    const int32_t source = deck * kRackCount + track;
    if (source == self) return nullptr;
    if (!racks[source].isActive()) return kSilence;
    return self < 0 || renderPlace[source] < renderPlace[self] ? racks[source].keyBuf : racks[source].keyPrev;
}

const float *Engine::modKeyFor(int32_t deck, int32_t track, bool beforeRacks) const {
    static const float kSilence[kBlockFrames] = {};
    if (track < 0 || track >= kRackCount) return kSilence;
    const int32_t source = deck * kRackCount + track;
    if (!racks[source].isActive()) return kSilence;
    // Always last block's. The input chain runs before the racks, when keyBuf
    // still holds it; after that it's keyPrev, copied before any rack renders,
    // so a rack on any core can read it while the source renders this block's.
    return beforeRacks ? racks[source].keyBuf : racks[source].keyPrev;
}

void Engine::sidechainOrder(int32_t deck, int32_t *order) const {
    // Worked out on the deck's own tracks, then written as engine racks.
    const Rack *racks = decks[deck].racks;
    const int32_t base = deck * kRackCount;
    bool placed[kRackCount] = {};
    const auto ready = [&](int32_t r) {
        const auto waiting = [&](int32_t src) {
            return src >= 0 && src < kRackCount && src != r && racks[src].isActive() && !placed[src];
        };
        for (int32_t s = 0; s < kEffectSlots; ++s) {
            const Effect *e = racks[r].currentEffect(s);
            if (e != nullptr && waiting(e->sidechainRack())) return false;
        }
        if (const Machine *m = racks[r].currentMachine(); m != nullptr && waiting(m->sidechainRack())) return false;
        return true;
    };
    int32_t n = 0;
    while (n < kRackCount) {
        bool progressed = false;
        for (int32_t r = 0; r < kRackCount; ++r) {
            if (placed[r] || !ready(r)) continue;
            placed[r] = true;
            order[n++] = base + r;
            progressed = true;
        }
        if (progressed) continue;
        // A loop: let the lowest rack still waiting go first.
        for (int32_t r = 0; r < kRackCount; ++r) {
            if (placed[r]) continue;
            placed[r] = true;
            order[n++] = base + r;
            break;
        }
    }
}

int32_t Engine::rackPercentileUs(int32_t rack, int32_t perMille) const {
    if (rack < 0 || rack >= kEngineRacks) return 0;
    int64_t total = 0;
    int32_t counts[kCostBuckets];
    for (int32_t i = 0; i < kCostBuckets; ++i) {
        counts[i] = rackHist[rack][i].load(std::memory_order_relaxed);
        total += counts[i];
    }
    if (total == 0) return 0;
    // From the top down: the bucket the tail reaches. perMille 990 means the
    // worst block in a hundred, so it needs at least a hundred blocks (a
    // tenth of a second) to mean anything.
    const int64_t want = total - total * perMille / 1000;
    int64_t seen = 0;
    for (int32_t i = kCostBuckets - 1; i >= 0; --i) {
        seen += counts[i];
        if (seen > want) return usOf(i);
    }
    return 0;
}

void Engine::resetRackCosts() {
    for (int32_t r = 0; r < kEngineRacks; ++r) {
        for (int32_t i = 0; i < kCostBuckets; ++i) rackHist[r][i].store(0, std::memory_order_relaxed);
    }
}

/**
 * A MIDI clock pulse at every tenth tick this block crossed, on the exact
 * frame it falls on rather than the block's first frame.
 */
void Engine::emitClock(int64_t blockStartTick, int64_t blockEndTick) {
    if (!transport.clockOut()) {
        lastClockTick = blockEndTick;
        return;
    }
    // (start, end]: the range whose frames the clock can place exactly.
    int64_t t = blockStartTick + 1;
    if (lastClockTick >= blockStartTick) t = lastClockTick + 1;
    for (; t <= blockEndTick; ++t) {
        if (t % (kPPQN / 24) != 0) continue;
        const double at = clock.frameOffsetOfTick(t, kBlockFrames);
        const int64_t frame = framesRendered + static_cast<int64_t>(at < 0.0 ? 0.0 : at);
        midiOut.push({frame, 0xf8, 0, 0, 0xff});
    }
    lastClockTick = blockEndTick;
}

/**
 * Start and stop. When the playhead isn't at the start of the song, a Song
 * Position Pointer followed by Continue, so a hardware sequencer joins at
 * the right bar.
 */
void Engine::emitTransport(bool nowPlaying, int32_t d) {
    if (!transport.clockOut()) return;
    if (!nowPlaying) {
        midiOut.push({framesRendered, 0xfc, 0, 0, 0xff});
        return;
    }
    const seq::SceneScheduler &sched = decks[d].scheduler;
    int64_t songTick = 0;
    const seq::SongSnapshot *snap = sched.snapshot();
    if (snap != nullptr && !decks[d].transport.launcherMode()) {
        songTick = snap->songTickAt(sched.currentScene(), sched.currentRepeat(), sched.currentTickInIteration());
    }
    // A MIDI beat is a sixteenth: 60 ticks at 240 PPQN.
    const int64_t beats = songTick / (kPPQN / 4);
    if (beats > 0) {
        midiOut.push({framesRendered, 0xf2, static_cast<uint8_t>(beats & 0x7f),
                      static_cast<uint8_t>((beats >> 7) & 0x7f), 0xff});
        midiOut.push({framesRendered, 0xfb, 0, 0, 0xff});
    } else {
        midiOut.push({framesRendered, 0xfa, 0, 0, 0xff});
    }
}

/**
 * Incoming MIDI clock. Each byte's frame was worked out from the audio
 * stream's anchor, so it's on the same timeline the clock counts in.
 * Start, continue and song position go to the open deck; stop stops the set.
 */
void Engine::drainClockIn() {
    seq::Transport &openTransport = decks[openDeck].transport;
    seq::SceneScheduler &openScheduler = decks[openDeck].scheduler;
    MidiInEvent e;
    while (clockIn.pop(e)) {
        switch (e.status) {
        case 0xf8:
            follower.pulse(e.frame);
            break;
        case 0xfa: // start: from the top
            follower.relocate(0);
            if (transport.followingMidi()) {
                openScheduler.locateTo(0);
                openTransport.requestPlay(0);
            }
            break;
        case 0xfb: // continue: from wherever the Song Position Pointer left us
            if (transport.followingMidi()) {
                openTransport.requestContinue();
            }
            break;
        case 0xfc:
            if (transport.followingMidi()) {
                requestSetStop();
            }
            break;
        case 0xf2: { // song position, in sixteenths
            const int64_t beats = static_cast<int64_t>(e.data1) | (static_cast<int64_t>(e.data2) << 7);
            const int64_t songTick = beats * (kPPQN / 4);
            follower.relocate(songTick);
            if (transport.followingMidi()) {
                openScheduler.locateTo(songTick);
            }
            break;
        }
        default:
            break;
        }
    }
}

/**
 * Run the clock at the follower's rate and pull it gently until the
 * engine's position agrees with the master's.
 *
 * The rate alone keeps time but drifts in phase. The pull is slow (a few
 * percent of the error a block) so it sounds like easing into line rather
 * than a wavering tempo.
 */
void Engine::followExternal() {
    if (!transport.followingMidi() || !follower.running()) {
        return;
    }
    const double perTick = follower.framesPerTick();
    if (perTick < 1.0) {
        return;
    }
    double want = perTick;
    if (playing && follower.locked()) {
        const double theirs = follower.tickAt(framesRendered);
        const double ours = static_cast<double>(clock.position());
        const double errTicks = ours - theirs;
        const double pull = errTicks > 8.0 ? 8.0 : (errTicks < -8.0 ? -8.0 : errTicks);
        want = perTick * (1.0 + pull * 0.002);
    }
    clock.setExternalFramesPerTick(want);
    if (follower.stale(framesRendered)) {
        transport.publishSync(0);
    } else {
        const int32_t bpmMilli = static_cast<int32_t>(follower.bpm() * 100.0f);
        const int32_t errMicro = static_cast<int32_t>(follower.phaseErrorMs() * 1000.0f);
        transport.publishSync((static_cast<int64_t>(follower.locked() ? 1 : 0) << 56) |
                              (static_cast<int64_t>(bpmMilli & 0xffffff) << 32) |
                              (static_cast<int64_t>(errMicro) & 0xffffffffLL));
    }
}

/**
 * Following a Link session: the tempo and the bar line are the session's.
 *
 * Like the MIDI follower, but Link's state is already smooth so there's no
 * loop. Every block we run at the session tempo and pull gently until our
 * bar line matches theirs.
 *
 * Phase, not position. Link doesn't know about songs, only where in the
 * bar everyone is, so two devices playing different songs at the same tempo
 * are in time.
 *
 * The host's beat (HostTimebase) is followed the same way. Play always waits
 * for its bar line, and it has no start/stop to follow.
 */
void Engine::followTimebase() {
    // Link or the host's beat, whichever the transport follows. Same maths.
    const bool host = transport.followingHost() && !hostAside;
    Timebase *tb = host ? &hostTimebase
                        : (transport.followingLink() ? timebase.load(std::memory_order_acquire) : nullptr);
    if (host) hostTimebase.setRate(clock.rate());
    // A new source starts with nothing seen. A play waiting on the old one's
    // downbeat starts now rather than never.
    const int32_t source = transport.syncSource();
    if (source != lastSyncSource) {
        lastSyncSource = source;
        hostPhaseSet = false;
        linkSeen = false;
        linkSawPlaying = false;
        linkToldPlaying = false;
        if (linkWaiting) {
            linkWaiting = false;
            startPending = true;
        }
    }
    if (tb == nullptr) {
        hostPhaseSet = false;
        linkWaiting = false;
        linkSeen = false;
        linkToldPlaying = false;
        linkInSession = false;
        return;
    }
    // The open deck's song, and the set as running through a change's gap.
    const seq::SceneScheduler &openScheduler = decks[openDeck].scheduler;
    const bool running = setRunning();
    // Our bar length, before asking the session anything, since a phase only
    // means something against a bar both sides agree on.
    const double barTicks = static_cast<double>(openScheduler.barTicks());
    if (barTicks > 0.0) tb->setQuantum(barTicks / static_cast<double>(kPPQN));

    const Timebase::State s = tb->capture(framesRendered);
    // Just after a render: the host's tempo, no pull, until a new beat or a second.
    if (host && hostHeld) {
        hostPhaseSet = false;
        hostHeldFrames += kBlockFrames;
        if (hostTimebase.stamp() != hostHeldStamp) {
            hostHeld = false;
        } else if (hostHeldFrames <= static_cast<int64_t>(clock.rate())) {
            linkInSession = false;
            clock.setExternalFramesPerTick(clock.framesPerTickAt(s.bpm));
            return;
        } else {
            hostHeld = false;
            transport.releaseHost();
            transport.publishSync(0);
            return;
        }
    }
    if (!s.valid || s.bpm < 1.0) {
        hostPhaseSet = false;
        linkInSession = false;
        // The host stopped calling for over a second: the song's tempo rules
        // again from the next block. Nothing to do before its first beat.
        if (host && hostTimebase.hasBeat()) {
            transport.releaseHost();
            transport.publishSync(0);
            if (linkWaiting) {
                linkWaiting = false;
                startPending = true;
            }
        }
        return;
    }
    // Read every block, because the decision that uses it (whether play
    // waits for a downbeat) is made at the top of a block before this runs.
    // A block old is close enough. The host counts as someone to wait for.
    linkInSession = host || seq::LinkFollower::waitsForDownbeat(s);

    const double perTick = clock.framesPerTickAt(s.bpm);
    double ourTick = static_cast<double>(openScheduler.currentTickInIteration());
    bool pulling = playing && !linkWaiting;
    // Stopped and following the host, the free-running tick (arps, synced
    // LFOs and delays) is pulled instead. The pull is too slow to close a
    // beat, so the first time the host's phase is seen, or if it drifts more
    // than a quarter beat, the tick jumps forward onto it in one go.
    if (host && !running && !linkWaiting && barTicks > 0.0 && s.quantum > 0.0) {
        clock.setExternalFramesPerTick(perTick);
        double theirs = std::fmod(s.beat, s.quantum) / s.quantum * barTicks;
        if (theirs < 0.0) theirs += barTicks;
        const double ours = std::fmod(clock.phase(), barTicks);
        double err = ours - theirs;
        if (err > barTicks * 0.5) err -= barTicks;
        if (err < -barTicks * 0.5) err += barTicks;
        if (!hostPhaseSet || std::fabs(err) > static_cast<double>(kPPQN) / 4.0) {
            double ahead = theirs - ours;
            if (ahead < 0.0) ahead += barTicks;
            clock.skipForward(ahead);
            hostPhaseSet = true;
        }
        ourTick = clock.phase();
        pulling = true;
    } else {
        hostPhaseSet = false;
    }
    const seq::LinkFollower::Advice advice =
        seq::LinkFollower::advise(s, ourTick, barTicks, perTick, pulling);
    clock.setExternalFramesPerTick(advice.framesPerTick);

    // The downbeat we were waiting for.
    if (linkWaiting && advice.downbeat) {
        startPending = true;
        linkWaiting = false;
    }

    // Start and stop go both ways when the setting is on, and only on
    // changes, not on the current state. Otherwise a session nobody has
    // started reads as stopped, so pressing play would be undone every block
    // and the playhead would never move.
    //
    // Waiting for the downbeat isn't playing yet, so it isn't announced, or a
    // peer following it would start a bar before we did.
    const bool reallyPlaying = running && !linkWaiting;
    // The host never says whether it's playing; the plugin starts and stops us.
    if (!host) {
        if (!linkSeen) {
            linkSawPlaying = s.playing;
            linkToldPlaying = reallyPlaying;
            linkSeen = true;
        }
        if (syncStartStop.load(std::memory_order_relaxed)) {
            if (reallyPlaying != linkToldPlaying) {
                tb->proposePlaying(reallyPlaying);
                linkToldPlaying = reallyPlaying;
            }
            if (s.playing != linkSawPlaying) {
                if (s.playing && !running) {
                    decks[openDeck].transport.requestPlay(seq::Transport::kCurrentScene);
                } else if (!s.playing && running) {
                    requestSetStop();
                }
            }
        } else {
            linkToldPlaying = reallyPlaying;
        }
        linkSawPlaying = s.playing;
    }

    // Same packing as the MIDI follower so one readout handles both: locked,
    // the tempo in hundredths, and the error in microseconds.
    const int32_t bpmMilli = static_cast<int32_t>(s.bpm * 100.0);
    const double errMs = advice.errorTicks * perTick * 1000.0 / static_cast<double>(clock.rate());
    const int32_t errMicro = static_cast<int32_t>(errMs * 1000.0);
    transport.publishSync((static_cast<int64_t>(1) << 56) |
                          (static_cast<int64_t>(bpmMilli & 0xffffff) << 32) |
                          (static_cast<int64_t>(errMicro) & 0xffffffffLL));
}

void Engine::endPassIfDone() {
    // When recording starts, and with Transport::recordsOnce where its pass
    // ends: one pass of the scene in song mode; in clip mode it's known at
    // the first note (onModifiedNote), from that track's clip.
    const bool rec = recordingNow();
    const seq::SceneScheduler &openScheduler = decks[openDeck].scheduler;
    if (rec && !wasRecording) {
        recordFrom = clock.position();
        passEnd = -1;
        if (transport.recordsOnce() && !openScheduler.launcherActive()) {
            if (const seq::SceneInfo *sc = openScheduler.currentSceneInfo()) {
                passEnd = recordFrom + std::max<int64_t>(1, sc->iterationTicks());
            }
        }
    }
    wasRecording = rec;
    if (rec && passEnd >= 0 && clock.position() >= passEnd) {
        transport.setRecordArmed(false);
        passEnd = -1;
    }
}

void Engine::drainMidi() {
    // Record the notes played just before the downbeat, now that there's a
    // scene. They go on tick 0, since the player meant the start of the bar.
    if (recordingNow() && earlyCount > 0) {
        for (int32_t i = 0; i < earlyCount; ++i) {
            const EarlyNote &e = earlyNotes[i];
            seq::RecordedEvent ev;
            ev.absTick = clock.position();
            ev.sceneId = decks[openDeck].scheduler.rackSceneId(e.rack);
            ev.tickInIteration = 0;
            ev.rack = openDeck * kRackCount + e.rack;
            ev.cmd = e.status;
            ev.p1 = e.d1;
            ev.p2 = e.d2;
            recordQueue.push(ev);
        }
        earlyCount = 0;
        noteStart = false;
    }
    MidiMessage m;
    while (midiIn.pop(m)) {
        if (m.deck >= kDeckCount) continue;
        const int32_t rack = m.deck * kRackCount + (m.status & 0x0f);
        uint8_t status = m.status & 0xf0;
        uint8_t d2 = m.data2;
        if (status == 0x90 && d2 == 0) status = 0x80;
        if (!racks[rack].isActive()) continue;

        // Poly aftertouch is per-key pressure without MPE. The message names
        // its note, so it needs no zone or channel lookup.
        if (status == 0xa0) {
            racks[rack].noteExpression(0xd0, m.data1, d2, 0, mpeBendSemis);
            recordExpression(rack, 0xff, m.data1, 0xd0, d2, 0);
            continue;
        }
        // A member channel is one finger. Its note goes the normal way,
        // through the modifiers. Its bend, pressure and slide belong to that
        // note and go straight to the machine. Other controllers on a
        // member channel (mod wheel, sustain) aren't per finger and go to the
        // whole track, as they would on the master channel.
        const bool fingerCc = status == 0xb0 && m.data1 == 74;
        // Track which note each channel holds even before MPE is on. An auto
        // zone switches on at the second finger, and the first finger's bend
        // needs to find its note.
        if (m.channel < 16) {
            if (status == 0x90 && d2 > 0) {
                mpeChannelNote[m.channel] = m.data1;
                // A new finger starts a new curve, so clear what the last one
                // left so it isn't mistaken for a repeat.
                for (float &v : lastExprSent[m.channel]) v = -1.0f;
            } else if (status == 0x80 && mpeChannelNote[m.channel] == m.data1) {
                mpeChannelNote[m.channel] = -1;
            }
        }
        if (mpeMember(m.channel) && (status != 0xb0 || fingerCc)) {
            if (status != 0x90 && status != 0x80) {
                const int32_t held = mpeChannelNote[m.channel];
                // Expression for a finger that isn't down has nowhere to go.
                if (held < 0) continue;
                racks[rack].noteExpression(status, static_cast<uint8_t>(held), m.data1, d2,
                                           mpeBendSemis);
                recordExpression(rack, m.channel, static_cast<uint8_t>(held), status, m.data1, d2);
                continue;
            }
        }
        // Into the modifiers, and out the other end into onModifiedNote,
        // which records it if recording. What comes out of a chord or arp
        // is what the song keeps, not what the finger sent.
        racks[rack].handleMidi(status, m.data1, d2);
    }
}

/**
 * A note that came out of a rack's modifier chain.
 *
 * On the audio thread, inside the rack's delivery. Everything the chain
 * produces arrives here (the key itself, each note of a chord, each step
 * of an arpeggio) and while recording that's what goes into the clip.
 */
void Engine::onModifiedNote(int32_t engineRack, uint8_t status, uint8_t d1, uint8_t d2) {
    // The set's recording takes notes played on either song while its deck
    // plays; the events name the engine rack, so the app finds the song.
    if (engineRack < 0 || engineRack >= kEngineRacks) return;
    const int32_t rack = engineRack % kRackCount;
    const int32_t d = engineRack / kRackCount;
    if (d != openDeck) {
        if (recordsDeck(d)) recordNote(d, engineRack, status, d1, d2);
        return;
    }
    Deck &open = decks[openDeck];
    // Played just before the downbeat while the scheduler isn't running yet:
    // hold it rather than lose it. Flushed at the start of the first block
    // that's actually recording, when the scene is known.
    if (!recordingNow()) {
        // Armed and stopped, waiting for a note: the first one starts the
        // song, and it and any played with it go at the start of the take.
        const bool on = (status & 0xf0) == 0x90 && d2 > 0;
        if (on && !noteStart && !playing && transport.isRecordArmed() && transport.startsOnNote()) {
            noteStart = true;
            open.transport.requestPlay();
        }
        if ((countInPreRoll() || noteStart) && earlyCount < kMaxEarlyNotes) {
            earlyNotes[earlyCount++] = {rack, status, d1, d2};
        }
        return;
    }
    recordNote(openDeck, engineRack, status, d1, d2);
}

void Engine::recordNote(int32_t d, int32_t engineRack, uint8_t status, uint8_t d1, uint8_t d2) {
    const int32_t rack = engineRack % kRackCount;
    const seq::SceneScheduler &sched = decks[d].scheduler;
    // Recording once in clip mode: one pass of the clip the first note goes
    // into, counted from when recording started.
    if (transport.recordsOnce() && passEnd < 0 && sched.launcherActive()) {
        passEnd = recordFrom + std::max<int64_t>(1, sched.rackCycleTicks(rack));
    }
    seq::RecordedEvent ev;
    ev.absTick = clock.position();
    // The rack's own clip, not the scheduler's, so in clip mode a take lands
    // in the launched clip's cell.
    ev.sceneId = sched.rackSceneId(rack);
    ev.tickInIteration = sched.rackTick(rack);
    ev.rack = engineRack;
    ev.cmd = status;
    ev.p1 = d1;
    ev.p2 = d2;
    recordQueue.push(ev);
}

/**
 * A finger's bend, pressure or slide, recorded into the note's clip.
 *
 * Recorded against the note, not the channel, since the channel is just
 * how the controller sends it. Values are normalised the way songs store
 * them (bend in semitones scaled to MPE's maximum, not raw 14-bit), so a
 * take made with a 24-semitone controller plays back the same anywhere.
 */
void Engine::recordExpression(int32_t engineRack, uint8_t channel, uint8_t note, uint8_t status, uint8_t d1,
                              uint8_t d2) {
    // Either song's, while its deck plays (see onModifiedNote).
    if (engineRack < 0 || engineRack >= kEngineRacks) return;
    const int32_t rack = engineRack % kRackCount;
    const int32_t d = engineRack / kRackCount;
    if (!recordsDeck(d)) return;
    Expr kind;
    float value;
    switch (status) {
    case 0xe0: {
        const float bend14 = static_cast<float>((d2 << 7) | d1) - 8192.0f;
        kind = Expr::Bend;
        value = exprBendTo01(bend14 / 8192.0f * mpeBendSemis);
        break;
    }
    case 0xd0:
        kind = Expr::Pressure;
        value = expr7To01(d1);
        break;
    case 0xb0:
        if (d1 != 74) return; // CC 74 is slide, other CCs aren't per note
        kind = Expr::Timbre;
        value = expr7To01(d2);
        break;
    default: return;
    }
    // A finger holding still sends the same value over and over, especially
    // 7-bit pressure. Dropping repeats here keeps five fingers from
    // overflowing the queue.
    if (channel < 16) {
        float &last = lastExprSent[channel][static_cast<int32_t>(kind)];
        if (last == value) return;
        last = value;
    }
    seq::RecordedEvent ev;
    ev.absTick = clock.position();
    ev.sceneId = decks[d].scheduler.rackSceneId(rack);
    ev.tickInIteration = decks[d].scheduler.rackTick(rack);
    ev.rack = engineRack;
    ev.cmd = seq::kRecNoteExpression;
    ev.p1 = note;
    ev.p2 = static_cast<uint8_t>(kind);
    ev.value = value;
    recordQueue.push(ev);
}

void Engine::drainParams() {
    ParamMessage p;
    while (paramsIn.pop(p)) {
        // The song-level units are on the message's deck.
        MasterBus &master = decks[p.deck >= 0 && p.deck < kDeckCount ? p.deck : 0].master;
        if (p.unit == Unit::Master) {
            master.params().set(p.index, p.value);
        } else if (p.unit >= Unit::Group1Fx1 && p.unit <= Unit::Group4Fx2) {
            const int32_t k = static_cast<int32_t>(p.unit) - static_cast<int32_t>(Unit::Group1Fx1);
            Effect *fx = master.groupInsert(k / kGroupInsertSlots, k % kGroupInsertSlots);
            if (fx != nullptr) {
                fx->setParamAt(p.index, p.value);
            }
        } else if (p.unit == Unit::MasterFx1 || p.unit == Unit::MasterFx2) {
            Effect *fx = master.insert(p.unit == Unit::MasterFx1 ? 0 : 1);
            if (fx != nullptr) {
                fx->setParamAt(p.index, p.value);
            }
        } else if (p.unit == Unit::Send1 || p.unit == Unit::Send2) {
            Effect *fx = master.send(p.unit == Unit::Send1 ? 0 : 1);
            if (fx != nullptr) {
                fx->setParamAt(p.index, p.value);
            }
        } else if (p.unit == Unit::Input1 || p.unit == Unit::Input2) {
            Effect *fx = inputFx[p.unit == Unit::Input1 ? 0 : 1];
            if (fx != nullptr) {
                fx->setParamAt(p.index, p.value);
            }
        } else if (p.rack >= 0 && p.rack < kEngineRacks) {
            const int32_t d = p.rack / kRackCount;
            if (p.quantise > 0 && deckPlaying(d)) {
                // Waiting for the rack's next bar line. A newer one replaces it.
                const int64_t q = p.quantise;
                const int64_t into = decks[d].scheduler.rackTick(p.rack % kRackCount) % q;
                PendingParam &waiting = pendingParams[p.rack];
                waiting.message = p;
                waiting.message.quantise = 0;
                waiting.due = clock.position() + (into == 0 ? 0 : q - into);
                waiting.waiting = true;
            } else {
                applyRackParam(p);
            }
        }
    }
    // And apply whatever has reached its bar line.
    for (int32_t r = 0; r < kEngineRacks; ++r) {
        PendingParam &waiting = pendingParams[r];
        if (waiting.waiting && clock.position() >= waiting.due) {
            waiting.waiting = false;
            applyRackParam(waiting.message);
        }
    }
}

void Engine::applyRackParam(const ParamMessage &p) {
    racks[p.rack].setParam(p.unit, p.index, p.value);
    // Either song's, while its deck plays, by engine rack (see onModifiedNote).
    const int32_t d = p.rack / kRackCount;
    if (p.record && p.rack >= 0 && p.rack < kEngineRacks && recordsDeck(d)) {
        racks[p.rack].touch(p.unit, p.index);
        const int32_t track = p.rack % kRackCount;
        seq::RecordedEvent ev;
        ev.absTick = clock.position();
        ev.sceneId = decks[d].scheduler.rackSceneId(track);
        ev.tickInIteration = decks[d].scheduler.rackTick(track);
        ev.rack = p.rack;
        ev.cmd = seq::kRecParam;
        ev.p1 = static_cast<uint8_t>(p.unit);
        ev.p2 = 0;
        ev.paramIndex = p.index;
        ev.value = p.value;
        recordQueue.push(ev);
    }
}

// Mounts per block are capped to bound the worst case. The UI's builder
// retries when the queue is full.
void Engine::applyMounts() {
    // Every mount queued so far, up to the cap. A swap is a pointer exchange
    // and a retire push, so a burst (a song loading its machines and effects)
    // lands in one block, ahead of the parameters queued after it.
    for (int32_t n = 0; n < kMaxMountsPerBlock; ++n) {
        Mount m;
        if (!mounts.pop(m)) return;
        applyMount(m);
    }
}

void Engine::landMounts() {
    // Bounded by the queue's size, so pushes arriving meanwhile can't keep it here.
    for (int32_t n = 0; n < kMountQueueSize; ++n) {
        Mount m;
        if (!mounts.pop(m)) return;
        applyMount(m);
    }
}

Effect *Engine::effectAt(int32_t rack, Unit unit, int32_t deck) {
    const int u = static_cast<int>(unit);
    if (deck < 0 || deck >= kDeckCount) return nullptr;
    MasterBus &master = decks[deck].master;
    switch (unit) {
    case Unit::Effect1:
    case Unit::Effect2:
    case Unit::Effect3:
    case Unit::Effect4:
        return rack >= 0 && rack < kEngineRacks ? racks[rack].currentEffect(trackInsertSlot(unit)) : nullptr;
    case Unit::Send1:
    case Unit::Send2:
        return master.send(unit == Unit::Send1 ? 0 : 1);
    case Unit::MasterFx1:
    case Unit::MasterFx2:
        return master.insert(unit == Unit::MasterFx1 ? 0 : 1);
    case Unit::Input1:
    case Unit::Input2:
        return inputFx[unit == Unit::Input1 ? 0 : 1];
    default:
        break;
    }
    if (u >= static_cast<int>(Unit::Group1Fx1) && u <= static_cast<int>(Unit::Group4Fx2)) {
        const int k = u - static_cast<int>(Unit::Group1Fx1);
        return master.groupInsert(k / kGroupInsertSlots, k % kGroupInsertSlots);
    }
    return nullptr;
}

void Engine::applyMount(const Mount &m) {
    // The song-level kinds go to the mount's deck. One that names no deck
    // falls back to deck 0 rather than leaking its object.
    MasterBus &master = decks[m.deck >= 0 && m.deck < kDeckCount ? m.deck : 0].master;
    seq::SceneScheduler &scheduler = decks[m.deck >= 0 && m.deck < kDeckCount ? m.deck : 0].scheduler;
    switch (m.kind) {
    case Mount::Kind::Effect:
    case Mount::Kind::Input:
    case Mount::Kind::Send:
    case Mount::Kind::MasterInsert:
    case Mount::Kind::GroupInsert:
        if (m.object != nullptr) static_cast<Effect *>(m.object)->setRetirer(&retirer);
        break;
    default:
        break;
    }
    switch (m.kind) {
    case Mount::Kind::Machine:
        if (m.rack >= 0 && m.rack < kEngineRacks) {
            retirer.retire(racks[m.rack].swapMachine(static_cast<Machine *>(m.object)), deleteAs<Machine>);
        } else {
            retirer.retire(m.object, deleteAs<Machine>);
        }
        break;
    case Mount::Kind::Effect:
        if (m.rack >= 0 && m.rack < kEngineRacks) {
            retirer.retire(racks[m.rack].swapEffect(m.slot, static_cast<Effect *>(m.object)), deleteAs<Effect>);
        } else {
            retirer.retire(m.object, deleteAs<Effect>);
        }
        break;
    case Mount::Kind::Input:
        if (m.slot >= 0 && m.slot < kInputSlots) {
            Effect *wasThere = inputFx[m.slot];
            inputFx[m.slot] = static_cast<Effect *>(m.object);
            retirer.retire(wasThere, deleteAs<Effect>);
        } else {
            retirer.retire(m.object, deleteAs<Effect>);
        }
        break;
    case Mount::Kind::GroupInsert:
        // The rack field carries the group.
        retirer.retire(master.swapGroupInsert(m.rack, m.slot, static_cast<Effect *>(m.object)), deleteAs<Effect>);
        break;
    case Mount::Kind::MasterInsert:
        retirer.retire(master.swapInsert(m.slot, static_cast<Effect *>(m.object)), deleteAs<Effect>);
        break;
    case Mount::Kind::Send:
        // swapSend checks the slot and returns whatever it replaced, or the
        // new one if the slot was invalid.
        retirer.retire(master.swapSend(m.slot, static_cast<Effect *>(m.object)), deleteAs<Effect>);
        break;
    case Mount::Kind::InputMod:
        if (m.rack >= 0 && m.rack < kEngineRacks) {
            retirer.retire(racks[m.rack].swapInputMod(m.slot, static_cast<InputMod *>(m.object)), deleteAs<InputMod>);
        } else {
            retirer.retire(m.object, deleteAs<InputMod>);
        }
        break;
    case Mount::Kind::Object: {
        void *back = m.object;
        Machine *current = (m.rack >= 0 && m.rack < kEngineRacks) ? racks[m.rack].currentMachine() : nullptr;
        if (current != nullptr && (m.machineType == nullptr || std::strcmp(current->typeName(), m.machineType) == 0)) {
            back = current->swapObject(m.slot, m.object);
        }
        if (m.deleter != nullptr) retirer.retire(back, m.deleter);
        break;
    }
    case Mount::Kind::EffectObject: {
        Effect *target = effectAt(m.rack, static_cast<Unit>(m.slot), m.deck);
        // Refused if the slot now holds another type of effect.
        if (target != nullptr && m.machineType != nullptr && std::strcmp(target->typeName(), m.machineType) != 0) {
            target = nullptr;
        }
        void *back = target != nullptr ? target->swapObject(0, m.object) : m.object;
        if (m.deleter != nullptr) retirer.retire(back, m.deleter);
        break;
    }
    case Mount::Kind::Frozen: {
        if (m.rack >= 0 && m.rack < kEngineRacks) {
            const FrozenSet *old = racks[m.rack].swapFrozen(static_cast<const FrozenSet *>(m.object));
            retirer.retire(const_cast<FrozenSet *>(old), deleteAs<FrozenSet>);
        } else if (m.deleter != nullptr) {
            retirer.retire(m.object, m.deleter);
        }
        break;
    }
    case Mount::Kind::Song: {
        const seq::SongSnapshot *old = scheduler.swapSnapshot(static_cast<const seq::SongSnapshot *>(m.object));
        retirer.retire(const_cast<seq::SongSnapshot *>(old), deleteAs<seq::SongSnapshot>);
        break;
    }
    default:
        break;
    }
}

std::string Engine::freezeRender(int32_t rack, int64_t sceneId, float tailSeconds, FreezeRender &out) {
    if (rack < 0 || rack >= kEngineRacks) return "no such rack";
    const int32_t d = rack / kRackCount;
    Deck &deck = decks[d];
    if (deck.transport.isPlaying() || deckPlaying(d)) return "stop the transport first";
    for (int32_t o = 0; o < kDeckCount; ++o) {
        if (o != d && (decks[o].transport.isPlaying() || deckPlaying(o))) return "stop the other song first";
    }
    // A song or machine pushed just before this call can still be queued for
    // the audio thread, so land it here, or the freeze would read the song
    // before it.
    landMounts();

    int32_t sceneIdx = -1;
    {
        const auto live = readLive();
        const seq::SongSnapshot *snap = deck.scheduler.snapshot();
        if (snap == nullptr) return "no song";
        sceneIdx = snap->indexOfScene(sceneId);
        if (sceneIdx < 0) return "no such scene";
        const seq::Clip *clip = snap->clipFor(rack - d * kRackCount, sceneIdx);
        if (clip == nullptr) return "no clip there";
        out.ticks = clip->lengthTicks();
        if (out.ticks <= 0) return "that clip has no length";
        if (racks[rack].currentMachine() == nullptr) return "that track has no machine";
        const seq::SceneInfo &scene = snap->scenes[static_cast<size_t>(sceneIdx)];
        const float songBpm = d == 0 ? clock.songTempoRequested() : deck.songTempo.load(std::memory_order_relaxed);
        out.bpm = scene.bpmOverride > 0.0f ? scene.bpmOverride : songBpm;
    }
    const double perTick = static_cast<double>(kSampleRate) * 60.0 / (static_cast<double>(out.bpm) * kPPQN);
    const int64_t clipFrames = static_cast<int64_t>(std::llround(static_cast<double>(out.ticks) * perTick));
    if (clipFrames <= 0) return "that clip is too short to render";
    const int64_t tailFrames = static_cast<int64_t>(std::max(0.0f, tailSeconds) * kSampleRate);
    out.clipFrames = clipFrames;

    // Changes armed while stopped are put aside for the render, as for an export.
    const HeldChanges held = holdChanges();
    seq::Transport &t = deck.transport;
    const bool loopSongBefore = t.loopSong();
    const bool loopSceneBefore = t.loopScene();
    // This drives the scheduler through one scene by hand, so clip mode is
    // turned off and restored afterwards.
    const bool launcherBefore = t.launcherMode();
    t.setLauncher(false);
    t.setLoopSong(false);
    t.setLoopScene(true); // stay in this scene for the whole render
    t.requestStop();
    float scratch[kBlockFrames * 2];
    renderBlock(nullptr, scratch);

    // Start clean, with nothing ringing from before.
    //
    // This resets by hand instead of through the panic flag, so everything a
    // panic resets has to be done here too: the clip player's pass count and
    // dice, the modifiers' step, and jumping every parameter to its value so
    // nothing is still gliding. Without all of these a freeze isn't
    // repeatable.
    Rack &r = racks[rack];
    r.allNotesOff();
    r.clipPlayer.reset();
    if (Machine *m = r.currentMachine()) {
        m->reset();
        m->params().jumpAll();
    }
    for (int32_t sl = 0; sl < kEffectSlots; ++sl) {
        if (Effect *e = r.currentEffect(sl)) {
            e->reset();
            e->params().jumpAll();
            e->resetMod();
        }
    }
    for (int32_t sl = 0; sl < kInputModSlots; ++sl) {
        if (r.currentInputMod(sl) != nullptr) r.currentInputMod(sl)->reset();
    }

    std::vector<float> &left = out.left, &right = out.right;
    left.clear();
    right.clear();
    left.reserve(static_cast<size_t>(clipFrames + tailFrames));
    right.reserve(static_cast<size_t>(clipFrames + tailFrames));

    // No MIDI to hardware while rendering (see MidiOutQueue). After the clean
    // start, so held notes get their note-offs first.
    midiOut.hold(true);
    r.tapDry = true;
    t.requestPlay(sceneIdx);
    for (int64_t done = 0; done < clipFrames;) {
        renderBlock(nullptr, scratch);
        const int64_t n = std::min<int64_t>(kBlockFrames, clipFrames - done);
        left.insert(left.end(), r.dryL, r.dryL + n);
        right.insert(right.end(), r.dryR, r.dryR + n);
        done += n;
    }

    // Then the ring-out. Stop the transport first, since the scene is looping
    // and would otherwise just play the clip again. Stopping sends note-offs,
    // so voices release and effects ring on.
    //
    // It runs until the sound is below -80 dB for three blocks in a row (so a
    // gap between echoes doesn't end it early), up to the requested length.
    t.requestStop();
    constexpr float kSilence = 1.0e-4f; // -80 dB
    constexpr int32_t kQuietRun = 3;
    int32_t quiet = 0;
    for (int64_t done = 0; done < tailFrames && quiet < kQuietRun;) {
        renderBlock(nullptr, scratch);
        const int64_t n = std::min<int64_t>(kBlockFrames, tailFrames - done);
        float loudest = 0.0f;
        for (int64_t i = 0; i < n; ++i) {
            loudest = std::max(loudest, std::max(std::fabs(r.dryL[i]), std::fabs(r.dryR[i])));
        }
        quiet = loudest < kSilence ? quiet + 1 : 0;
        left.insert(left.end(), r.dryL, r.dryL + n);
        right.insert(right.end(), r.dryR, r.dryR + n);
        done += n;
    }
    // Drop the final quiet blocks, but always keep one, since a tail of 0
    // frames marks an old-style freeze.
    if (quiet >= kQuietRun) {
        const size_t drop = static_cast<size_t>(kQuietRun - 1) * kBlockFrames;
        if (left.size() >= drop + static_cast<size_t>(clipFrames) + kBlockFrames) {
            left.resize(left.size() - drop);
            right.resize(right.size() - drop);
        }
    }
    r.tapDry = false;

    // Finish clean too, or reopening the stream plays a blip of whatever is
    // still ringing. The render plays the whole scene (a sidechain can depend
    // on another track), so every rack needs resetting, which the panic does.
    panicFlag.store(true, std::memory_order_release);
    renderBlock(nullptr, scratch);
    midiOut.hold(false);

    t.setLoopSong(loopSongBefore);
    t.setLoopScene(loopSceneBefore);
    t.setLauncher(launcherBefore);
    restoreChanges(held);
    return "";
}

} // namespace acidulous
