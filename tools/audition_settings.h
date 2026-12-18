#pragma once
#include <engine/effect/Effect.h>
#include <engine/effect/EffectRegistry.h>
#include <engine/effect/Venue.h>
#include <engine/format/WavReader.h>
#include <engine/machine/Machine.h>
#include <engine/machine/formulate/Expr.h>
#include <engine/machine/nexus/Graph.h>
#include <engine/machine/nexus/Modules.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <memory>
#include <set>
#include <string>
#include <vector>

// Mounts a Nexus graph. Shared by `audition` and `bank_test` so they can't
// drift apart.
namespace acidulous::audition {

/**
 * Builds the graph a Nexus patch describes and hands it to the machine.
 *
 * Returns false and prints why if the text won't parse. [named] is the set of
 * parameters the patch sets itself. Everything else takes the module's own
 * default, since slot knobs default to zero and an oscillator at level zero
 * makes no sound.
 */
/**
 * The impulse a Venue setting names, read and normalised as
 * EngineHost::loadImpulse does. Only our rooms ("factory:<id>"), read from
 * shared/src/commonMain/files under ACIDULOUS_ROOT. Kept once read.
 */
inline const SampleData *venueRoom(const std::string &setting) {
    static std::map<std::string, std::unique_ptr<SampleData>> rooms;
    const auto it = rooms.find(setting);
    if (it != rooms.end()) return it->second.get();
    const std::string prefix = "factory:";
    if (setting.compare(0, prefix.size(), prefix) != 0) {
        std::fprintf(stderr, "impulse: only our rooms can be played here, not %s\n", setting.c_str());
        return nullptr;
    }
    const char *root = std::getenv("ACIDULOUS_ROOT");
    const std::string path = std::string(root != nullptr ? root : ".") + "/shared/src/commonMain/files/impulse-" +
                             setting.substr(prefix.size()) + ".wav";
    std::string error;
    auto data = WavReader::read(path, kSampleRate, error, 20);
    if (!data) {
        std::fprintf(stderr, "impulse: %s: %s\n", path.c_str(), error.c_str());
        return nullptr;
    }
    effect::normaliseImpulse(data->left, data->right);
    return (rooms[setting] = std::move(data)).get();
}

/**
 * Mounts a Venue's room, shaped by its length, decay and stretch as they are
 * now, so set the knobs first. No setting is the app's default room, an empty
 * one no room (VenueRooms.kt).
 */
inline bool mountVenueRoom(Effect *fx, const std::vector<std::pair<std::string, std::string>> &settings) {
    std::string setting = "factory:wooden-hall";
    for (const auto &kv : settings) {
        if (kv.first == "impulse") setting = kv.second;
    }
    effect::VenueImpulse *built = nullptr;
    if (!setting.empty()) {
        const SampleData *room = venueRoom(setting);
        if (room == nullptr) return false;
        int32_t count = 0;
        const ParamDef *defs = EffectRegistry::paramDefs("Venue", count);
        const ParamSet &ps = fx->params();
        effect::VenueShape shape;
        shape.length = defs[effect::Venue::Length].map(ps.normalized(effect::Venue::Length));
        shape.decay = defs[effect::Venue::Decay].map(ps.normalized(effect::Venue::Decay));
        shape.stretch = defs[effect::Venue::Stretch].map(ps.normalized(effect::Venue::Stretch));
        built = effect::buildVenueImpulse(room->left.data(), room->stereo ? room->right.data() : nullptr, room->frames,
                                          kSampleRate, shape).release();
    }
    delete static_cast<effect::VenueImpulse *>(fx->swapObject(0, built));
    // In place at once, without the fade from the last room.
    fx->reset();
    return true;
}

/**
 * An effect's word settings, as the app hands them over: a Formula effect's
 * "formula" is compiled and swapped in, and a Venue's room mounted (see
 * mountVenueRoom). Returns false and prints why if one won't load.
 */
inline bool applyEffectSettings(Effect *fx, const std::vector<std::pair<std::string, std::string>> &settings) {
    if (dynamic_cast<effect::Venue *>(fx) != nullptr) return mountVenueRoom(fx, settings);
    for (const auto &kv : settings) {
        if (kv.first != "formula") continue;
        auto *expr = new machine::formulate::Expr();
        std::string error;
        if (!kv.second.empty() && !machine::formulate::Expr::parse(kv.second, *expr, error)) {
            fprintf(stderr, "formula: %s\n", error.c_str());
            delete expr;
            return false;
        }
        void *back = fx->swapObject(0, expr);
        delete static_cast<machine::formulate::Expr *>(back);
    }
    return true;
}

inline bool mountNexusGraph(Machine *m, const std::string &text, float sampleRate,
                            const std::set<std::string> &named,
                            std::unique_ptr<machine::nexus::Graph> &store) {
    namespace nx = machine::nexus;
    if (text.empty()) return true;
    std::string error;
    nx::Graph *g = nx::Graph::parse(text, sampleRate, error);
    if (g == nullptr) {
        std::fprintf(stderr, "  the graph did not parse: %s\n", error.c_str());
        return false;
    }
    std::vector<float> knobs(static_cast<size_t>(nx::kSlots) * nx::kKnobs, 0.0f);
    g->defaultKnobs(knobs.data());
    int32_t count = 0;
    const ParamDef *defs = m->paramDefs(count);
    for (int32_t i = 0; i < count; ++i) {
        const std::string name = defs[i].name;
        if (name.size() < 6 || name[0] != 's' || name[3] != '_' || name[4] != 'p') continue;
        if (named.count(name) != 0) continue; // the patch said so itself
        const int32_t slot = (name[1] - '0') * 10 + (name[2] - '0');
        const int32_t knob = name[5] - '1';
        if (slot < 0 || slot >= nx::kSlots || knob < 0 || knob >= nx::kKnobs) continue;
        m->params().set(i, defs[i].unmap(knobs[static_cast<size_t>(slot) * nx::kKnobs + knob]));
    }
    m->params().jumpAll();
    // Swap first, then free the old graph. `swapObject` reads the old graph
    // to carry playing voices over, so freeing it first would crash.
    // The machine owns it from here and frees it with itself; the old one is freed here.
    delete static_cast<nx::Graph *>(m->swapObject(0, g));
    (void)store;
    return true;
}

} // namespace acidulous::audition
