// A burst of parameters bigger than the engine's queue (512) all arrive, and
// a parameter set several times in the burst ends at its last value
// (EngineHost's ParamBacklog). Runs on the lines platform's paced audio
// thread, as host_getters_test does.

#include <EngineHost.h>
#include <drivers/AudioDriver.h>
#include <engine/machine/MachineRegistry.h>
#include <jni.h>
#include <platform/lines/EngineLines.h>

#include <chrono>
#include <cmath>
#include <cstdio>
#include <string>
#include <thread>
#include <vector>

extern "C" {
jboolean Java_com_rm_acidulous_engine_EngineNative_nativeStart(JNIEnv *, jobject);
void Java_com_rm_acidulous_engine_EngineNative_nativePrewarm(JNIEnv *, jobject);
}

using acidulous::EngineHost;

namespace {
int failures = 0;

void check(bool ok, const std::string &what) {
    std::printf("  %s %s\n", ok ? "ok  " : "FAIL", what.c_str());
    if (!ok) ++failures;
}

void waitBlocks(int n) {
    const int64_t until = AudioDriver::blocks() + n;
    for (int i = 0; i < 2000 && AudioDriver::blocks() < until; ++i) std::this_thread::sleep_for(std::chrono::milliseconds(1));
}
} // namespace

int main() {
    static JNIEnv env;
    Java_com_rm_acidulous_engine_EngineNative_nativePrewarm(&env, nullptr);
    if (!Java_com_rm_acidulous_engine_EngineNative_nativeStart(&env, nullptr)) {
        std::fprintf(stderr, "param_backlog_test: the engine didn't start\n");
        return 1;
    }
    EngineHost &h = EngineHost::instance();
    acidulous::lines::Replay replay;
    replay.env = &env;
    const bool read = acidulous::lines::replay("acidulous-engine 4\nMountMachine 0 \"Abacus\"\nMountMachine 1 \"Abacus\"\n", replay);
    waitBlocks(8);
    check(read && replay.refused == 0, "two Abacus racks mounted");

    // The continuous knobs: a stepped one would snap the values below.
    int32_t count = 0;
    const acidulous::ParamDef *defs = acidulous::MachineRegistry::paramDefs("Abacus", count);
    std::vector<std::string> names;
    for (int32_t i = 0; i < count; ++i) {
        if (defs[i].curve != acidulous::Curve::Stepped) names.emplace_back(defs[i].name);
    }

    // Twenty rounds over every knob on both racks, faster than a block: well
    // past the queue. Each round moves every knob, the last one ends on a
    // value of its own per knob.
    constexpr int kRounds = 20;
    auto value = [&](int round, size_t i, int rack) {
        return static_cast<float>((round * 37 + static_cast<int>(i) * 11 + rack * 5) % 97) / 96.0f;
    };
    int sent = 0, refused = 0;
    for (int round = 0; round < kRounds; ++round) {
        for (int rack = 0; rack < 2; ++rack) {
            for (size_t i = 0; i < names.size(); ++i) {
                ++sent;
                if (!h.setParam(rack, "machine", names[i], value(round, i, rack), false)) ++refused;
            }
        }
    }
    check(sent > 1024, "the burst is " + std::to_string(sent) + " parameters, past the queue");
    check(refused == 0, std::to_string(refused) + " refused");

    // Every knob at its last value once the audio thread has caught up.
    int wrong = 0;
    for (int tries = 0; tries < 400; ++tries) {
        wrong = 0;
        for (int rack = 0; rack < 2; ++rack) {
            for (size_t i = 0; i < names.size(); ++i) {
                if (std::fabs(h.paramNormalized(rack, "machine", names[i]) - value(kRounds - 1, i, rack)) > 1e-4f) ++wrong;
            }
        }
        if (wrong == 0) break;
        waitBlocks(1);
    }
    check(wrong == 0, std::to_string(wrong) + " knobs not at their last value");

    std::printf("\n%d failures\n", failures);
    return failures == 0 ? 0 : 1;
}
