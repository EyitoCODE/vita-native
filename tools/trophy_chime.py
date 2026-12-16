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
    if "vita_trophy_chime_tick" not in rendered:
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
static int vita_chime_ports, vita_chime_pending;

__attribute__((visibility("hidden"))) void vita_trophy_chime_request(void) {
	/* Called under the trophy lock: only post a bounded signal, no SDL I/O here. */
	if (__atomic_load_n(&vita_chime_ports, __ATOMIC_RELAXED) > 0)
		__atomic_store_n(&vita_chime_pending, 1, __ATOMIC_RELAXED);
}

static void vita_trophy_chime_tick(void) {
	static SDL_AudioStream *cue;
	static uint64_t stop_at;
	const int requested = __atomic_exchange_n(&vita_chime_pending, 0, __ATOMIC_RELAXED);
	if (!requested && !cue) return;
	const char *override = getenv("VITANATIVE_TROPHY_SOUND");
	const float volume = vita_game_audio_volume();
	const int allowed = win && (SDL_GetWindowFlags(win) & SDL_WINDOW_INPUT_FOCUS)
		&& !overlay_game_paused() && volume > 0.0f
		&& (override ? strcmp(override, "0") != 0 : settings_int("trophy_sound", 1))
		&& __atomic_load_n(&vita_chime_ports, __ATOMIC_RELAXED) > 0;
	const uint64_t now = SDL_GetTicks();
	if (cue && (!allowed || now >= stop_at)) {
		SDL_DestroyAudioStream(cue);
		cue = NULL;
	}
	if (!requested || !allowed || cue || !SDL_WasInit(SDL_INIT_AUDIO)) return;

	/* Mix via the same SDL default media output as gameplay. Do not initialize audio,
	 * alter the game's queue, or retry if this optional stream cannot be started. */
	const SDL_AudioSpec spec = {SDL_AUDIO_S16, 1, VITA_CHIME_RATE};
	cue = SDL_OpenAudioDeviceStream(SDL_AUDIO_DEVICE_DEFAULT_PLAYBACK, &spec, NULL, NULL);
	if (!cue) return;
	int16_t pcm[VITA_CHIME_FRAMES];
	for (unsigned i = 0; i < VITA_CHIME_FRAMES; ++i) pcm[i] = vita_trophy_chime_sample(i);
	if (!SDL_SetAudioStreamGain(cue, volume > 1.0f ? 1.0f : volume)
		|| !SDL_PutAudioStreamData(cue, pcm, sizeof pcm)
		|| !SDL_FlushAudioStream(cue) || !SDL_ResumeAudioStreamDevice(cue)) {
		SDL_DestroyAudioStream(cue);
		cue = NULL;
		return;
	}
	stop_at = now + 500;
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
	__atomic_sub_fetch(&vita_chime_ports, 1, __ATOMIC_RELAXED);
#endif''')
        rendered = replace(rendered, '\t\tfinger_script();', '''#ifdef __ANDROID__
		vita_trophy_chime_tick();
#endif
		finger_script();''')
    shutil.copyfile(Path(__file__).with_name("vita_trophy_chime.h"), window.with_name("vita_trophy_chime.h"))
    trophy.write_text(source, encoding="utf-8")
    window.write_text(rendered, encoding="utf-8")
