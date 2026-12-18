/* Vita Native original trophy chime. No sampled audio. */
#ifndef VITANATIVE_TROPHY_CHIME_H
#define VITANATIVE_TROPHY_CHIME_H

#include <math.h>
#include <stdint.h>

enum { VITA_CHIME_RATE = 48000, VITA_CHIME_FRAMES = 10800 };

static int16_t vita_trophy_chime_sample(unsigned i) {
    if (i >= VITA_CHIME_FRAMES) return 0;
    /* Three soft bell notes, overlapping slightly. Each note starts and ends at zero. */
    static const unsigned onset[] = {0, 2304, 4608};
    static const float hz[] = {659.255f, 880.0f, 1174.659f};
    float sample = 0.0f;
    for (unsigned n = 0; n < 3; ++n) {
        if (i < onset[n]) continue;
        const unsigned age = i - onset[n];
        const unsigned length = n == 2 ? 6192 : 4320;
        if (age >= length) continue;
        const float t = (float)age / length;
        const float attack = age < 288 ? (float)age / 288.0f : 1.0f;
        const float decay = (1.0f - t) * (1.0f - t);
        const float phase = 6.283185307f * hz[n] * (float)age / VITA_CHIME_RATE;
        sample += (sinf(phase) + 0.14f * sinf(phase * 2.0f)) * attack * decay;
    }
    return (int16_t)(sample * 4200.0f);
}

#endif
