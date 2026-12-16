"""Route genuine Android trophy unlocks to the in-game media output."""
from pathlib import Path
import shutil

from hosted_android import replace


def install_trophy_chime(root: Path):
    trophy = root / "core" / "trophy.c"
    window = root / "ui" / "window.c"
    source = trophy.read_text(encoding="utf-8")
    rendered = window.read_text(encoding="utf-8")
    if "vita_trophy_chime_request();" not in source:
        source = replace(source, '/* (ctx, handle, id, SceNpTrophyId *platinumId) */',
                         '''#ifdef __ANDROID__
__attribute__((visibility("hidden"))) void vita_trophy_chime_request(void);
#endif

/* (ctx, handle, id, SceNpTrophyId *platinumId) */''')
        source = replace(source, 'static const char *const grade[] = {"", "Platinum", "Gold", "Silver", "Bronze"};',
                         '''#ifdef __ANDROID__
		/* One cue for this successful unlock, including an automatic Platinum if awarded. */
		vita_trophy_chime_request();
#endif
		static const char *const grade[] = {"", "Platinum", "Gold", "Silver", "Bronze"};''')
    if "vita_trophy_chime_mix" not in rendered:
        volume = ('float vol = getenv("RECOMP_VOLUME") ? (float)atof(getenv("RECOMP_VOLUME")) '
                  ': (float)settings_float("volume", 1.0);')
        rendered = replace(rendered, volume, "float vol = vita_game_audio_volume();")
        rendered = replace(rendered, 'int audio_open(uint32_t freq, uint32_t channels, uint32_t samples) {',
                            '''static float vita_game_audio_volume(void) {
	const char *override = getenv("RECOMP_VOLUME");
	return override ? (float)atof(override) : (float)settings_float("volume", 1.0);
}
#ifdef __ANDROID__
#include "vita_trophy_chime.h"
/* The trophy thread posts a short-lived signal. One game output port claims it.
 * No separate playback device, no wait under the trophy lock, no change to A/V padding. */
static int vita_chime_ports, vita_chime_owner, vita_chime_background;
static uint64_t vita_chime_pending;
static unsigned vita_chime_cancel;
static pthread_mutex_t vita_chime_lock = PTHREAD_MUTEX_INITIALIZER;
static uint64_t vita_chime_phase, vita_chime_finish;
static unsigned vita_chime_epoch;

static unsigned vita_chime_frames = VITA_CHIME_FRAMES;
static int vita_chime_custom;
enum { VITA_CHIME_CUSTOM_LIMIT = VITA_CHIME_RATE, VITA_CHIME_CUSTOM_PEAK = 5500 };
static int16_t vita_chime_pcm[VITA_CHIME_CUSTOM_LIMIT];

/* Run once on the launcher thread before the guest starts; never touch files in audio_output. */
static void vita_chime_load_config(void) {
	vita_chime_frames = VITA_CHIME_FRAMES;
	vita_chime_custom = 0;
	const char *path = getenv("VITANATIVE_TROPHY_CONFIG");
	if (!path || !*path) return;
	FILE *input = fopen(path, "rb");
	if (!input) return;
	uint8_t header[8];
	int ok = fread(header, 1, sizeof header, input) == sizeof header
		&& !memcmp(header, "VTC1", 4);
	const unsigned count = ok ? ((unsigned)header[4] | ((unsigned)header[5] << 8)
		| ((unsigned)header[6] << 16) | ((unsigned)header[7] << 24)) : 0;
	if (count > VITA_CHIME_CUSTOM_LIMIT) ok = 0;
	for (unsigned i = 0; ok && i < count; ++i) {
		int lo = fgetc(input), hi = fgetc(input);
		if (lo < 0 || hi < 0) { ok = 0; break; }
		int sample = lo | (hi << 8);
		if (sample >= 32768) sample -= 65536;
		if (sample < -VITA_CHIME_CUSTOM_PEAK || sample > VITA_CHIME_CUSTOM_PEAK) { ok = 0; break; }
		vita_chime_pcm[i] = (int16_t)sample;
	}
	if (ok && fgetc(input) == EOF && !ferror(input)) {
		vita_chime_custom = 1;
		vita_chime_frames = count;
	}
	fclose(input);
}

static void vita_chime_log(const char *reason, int port) {
	const char *qa = getenv("VITANATIVE_TROPHY_AUDIO_QA");
	if (qa && !strcmp(qa, "1")) SDL_Log("VitaTrophyAudio %s port=%d", reason, port);
}

static void vita_trophy_chime_cancel(void) {
	__atomic_store_n(&vita_chime_pending, 0, __ATOMIC_RELAXED);
	__atomic_add_fetch(&vita_chime_cancel, 1, __ATOMIC_RELAXED);
}

__attribute__((visibility("hidden"))) void vita_trophy_chime_request(void) {
	const char *override = getenv("VITANATIVE_TROPHY_SOUND");
	if (__atomic_load_n(&vita_chime_ports, __ATOMIC_RELAXED) <= 0) {
		vita_chime_log("suppressed-no-game-audio", 0);
		return;
	}
	if (!vita_chime_frames || __atomic_load_n(&vita_chime_background, __ATOMIC_RELAXED) || overlay_game_paused()
		|| !(vita_game_audio_volume() > 0.0f)
		|| !(override ? strcmp(override, "0") != 0 : settings_int("trophy_sound", 1))) {
		vita_chime_log("suppressed-by-audio-or-session-setting", 0);
		return;
	}
	if (__atomic_load_n(&vita_chime_owner, __ATOMIC_RELAXED)) return;
	uint64_t idle = 0;
	if (__atomic_compare_exchange_n(&vita_chime_pending, &idle, SDL_GetTicks() + 500,
		false, __ATOMIC_RELAXED, __ATOMIC_RELAXED))
		vita_chime_log("queued", 0);
}

/* Returns true if it submitted this buffer. Touch only the overlapping prefix,
 * leave the caller's samples unchanged, preserve S16 mono/stereo and byte count.
 * The existing SDL stream gain applies to game and chime together. */
static bool vita_trophy_chime_mix(int dev, SDL_AudioStream *s, const void *buf,
	uint32_t bytes, uint32_t rate, uint32_t channels, float volume) {
	if (!__atomic_load_n(&vita_chime_pending, __ATOMIC_RELAXED)
		&& !__atomic_load_n(&vita_chime_owner, __ATOMIC_RELAXED)) return false;
	if (!buf || rate < 8000 || rate > 192000 || !channels || channels > 2
		|| bytes < channels * 2 || bytes % (channels * 2)) return false;
	if (pthread_mutex_trylock(&vita_chime_lock)) return false;
	unsigned epoch = __atomic_load_n(&vita_chime_cancel, __ATOMIC_RELAXED);
	int owner = __atomic_load_n(&vita_chime_owner, __ATOMIC_RELAXED);
	if (epoch != vita_chime_epoch || (owner && SDL_GetTicks() > vita_chime_finish)) {
		owner = 0;
		__atomic_store_n(&vita_chime_owner, 0, __ATOMIC_RELAXED);
		vita_chime_epoch = epoch;
	}
	if (!(volume > 0.0f) || __atomic_load_n(&vita_chime_background, __ATOMIC_RELAXED)
		|| overlay_game_paused()) {
		__atomic_store_n(&vita_chime_pending, 0, __ATOMIC_RELAXED);
		__atomic_store_n(&vita_chime_owner, 0, __ATOMIC_RELAXED);
		pthread_mutex_unlock(&vita_chime_lock);
		return false;
	}
	if (!owner) {
		const uint64_t deadline = __atomic_exchange_n(&vita_chime_pending, 0, __ATOMIC_RELAXED);
		if (!deadline || SDL_GetTicks() > deadline) {
			if (deadline) vita_chime_log("expired-no-pcm", 0);
			pthread_mutex_unlock(&vita_chime_lock);
			return false;
		}
		owner = dev;
		__atomic_store_n(&vita_chime_owner, dev, __ATOMIC_RELAXED);
		vita_chime_phase = 0;
		vita_chime_finish = SDL_GetTicks() + 500 + vita_chime_frames / (VITA_CHIME_RATE / 1000);
		vita_chime_log("mix-started", dev);
	}
	if (owner != dev) {
		pthread_mutex_unlock(&vita_chime_lock);
		return false;
	}

	const uint64_t step = ((uint64_t)VITA_CHIME_RATE << 32) / rate;
	const uint8_t *src = buf;
	const unsigned stride = channels * 2;
	bool injected = false;
	while (bytes && (vita_chime_phase >> 32) < vita_chime_frames) {
		if (__atomic_load_n(&vita_chime_cancel, __ATOMIC_RELAXED) != epoch) break;
		int16_t mixed[512 * 2];
		unsigned frames = bytes / stride;
		if (frames > 512) frames = 512;
		unsigned n = 0;
		while (n < frames && (vita_chime_phase >> 32) < vita_chime_frames) {
			const unsigned frame = (unsigned)(vita_chime_phase >> 32);
			const int cue = vita_chime_custom ? vita_chime_pcm[frame] : vita_trophy_chime_sample(frame);
			vita_chime_phase += step;
			for (unsigned c = 0; c < channels; ++c) {
				int16_t sample;
				memcpy(&sample, src + n * stride + c * 2, sizeof sample);
				int sum = sample + cue;
				if (sum > INT16_MAX) sum = INT16_MAX;
				if (sum < INT16_MIN) sum = INT16_MIN;
				mixed[n * channels + c] = (int16_t)sum;
			}
			++n;
		}
		const unsigned count = n * stride;
		if (!SDL_PutAudioStreamData(s, mixed, (int)count)) {
			vita_chime_log("mix-put-failed", dev);
			vita_chime_phase = 0;
			__atomic_store_n(&vita_chime_owner, 0, __ATOMIC_RELAXED);
			break; /* Fall back to original PCM for the unsubmitted part. */
		}
		injected = true;
		src += count;
		bytes -= count;
	}
	if ((vita_chime_phase >> 32) >= vita_chime_frames) {
		vita_chime_log("mix-complete", dev);
		__atomic_store_n(&vita_chime_owner, 0, __ATOMIC_RELAXED);
	}
	pthread_mutex_unlock(&vita_chime_lock);
	if (!injected) return false;
	if (bytes) SDL_PutAudioStreamData(s, src, (int)bytes);
	return true;
}
#endif

int audio_open(uint32_t freq, uint32_t channels, uint32_t samples) {''')
        rendered = replace(rendered, 'if (slot == nstreams) nstreams++;',
                            '''if (slot == nstreams) nstreams++;
#ifdef __ANDROID__
	__atomic_add_fetch(&vita_chime_ports, 1, __ATOMIC_RELAXED);
#endif''')
        rendered = replace(rendered, 'SDL_DestroyAudioStream(streams[dev - 1]); streams[dev - 1] = NULL;',
                            '''SDL_DestroyAudioStream(streams[dev - 1]); streams[dev - 1] = NULL;
#ifdef __ANDROID__
	const int remaining = __atomic_sub_fetch(&vita_chime_ports, 1, __ATOMIC_RELAXED);
	if (!remaining || __atomic_load_n(&vita_chime_owner, __ATOMIC_RELAXED) == dev)
		vita_trophy_chime_cancel();
#endif''')
        rendered = replace(rendered, 'if (overlay_game_paused()) {\n\t\tSDL_ClearAudioStream(s);',
                            '''if (overlay_game_paused()) {
#ifdef __ANDROID__
		if (__atomic_load_n(&vita_chime_pending, __ATOMIC_RELAXED)
			|| __atomic_load_n(&vita_chime_owner, __ATOMIC_RELAXED))
			vita_trophy_chime_cancel();
#endif
		SDL_ClearAudioStream(s);''')
        rendered = replace(rendered, 'SDL_PutAudioStreamData(s, buf, (int)bytes);',
                            '''#ifdef __ANDROID__
	if (!vita_trophy_chime_mix(dev, s, buf, bytes, afreq[dev - 1], achan[dev - 1], vol))
#endif
		SDL_PutAudioStreamData(s, buf, (int)bytes);''')
        rendered = replace(rendered, 'Game g = {fn, arg};',
                            '''#ifdef __ANDROID__
	vita_chime_load_config();
#endif
	Game g = {fn, arg};''')
        rendered = replace(rendered, 'while (SDL_PollEvent(&e)) {',
                            '''while (SDL_PollEvent(&e)) {
#ifdef __ANDROID__
			if (e.type == SDL_EVENT_WILL_ENTER_BACKGROUND || e.type == SDL_EVENT_DID_ENTER_BACKGROUND) {
				__atomic_store_n(&vita_chime_background, 1, __ATOMIC_RELAXED);
				vita_trophy_chime_cancel();
			} else if (e.type == SDL_EVENT_DID_ENTER_FOREGROUND) {
				__atomic_store_n(&vita_chime_background, 0, __ATOMIC_RELAXED);
			}
#endif''')
    shutil.copyfile(Path(__file__).with_name("vita_trophy_chime.h"), window.with_name("vita_trophy_chime.h"))
    trophy.write_text(source, encoding="utf-8")
    window.write_text(rendered, encoding="utf-8")
