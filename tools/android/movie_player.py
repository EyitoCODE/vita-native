"""Install the movie player into the split Android runtime, preserving other targets."""
from pathlib import Path

TABLE = {
    '"sceAvPlayerIsActive", h_zero': '"sceAvPlayerIsActive", h_avplayer_active',
    '"sceAvPlayerGetVideoData", h_avplayer_frame': '"sceAvPlayerGetVideoData", h_avplayer_video',
    '"sceAvPlayerGetAudioData", h_avplayer_frame': '"sceAvPlayerGetAudioData", h_avplayer_audio',
    '"sceAvPlayerStreamCount", h_zero': '"sceAvPlayerStreamCount", h_avplayer_count',
    '"sceAvPlayerGetStreamInfo", h_avplayer_no_stream': '"sceAvPlayerGetStreamInfo", h_avplayer_info',
    '"sceAvPlayerEnableStream", h_avplayer_no_stream': '"sceAvPlayerEnableStream", h_avplayer_enable',
    '"sceAvPlayerStart", h_avplayer_no_stream': '"sceAvPlayerStart", h_avplayer_start',
    '"sceAvPlayerClose", h_zero': '"sceAvPlayerClose", h_avplayer_close',
    '"sceAvPlayerStop", h_zero': '"sceAvPlayerStop", h_avplayer_stop',
    '"sceAvPlayerPause", h_zero': '"sceAvPlayerPause", h_avplayer_pause',
    '"sceAvPlayerResume", h_zero': '"sceAvPlayerResume", h_avplayer_start',
}
BLOCK = '#if defined(__ANDROID__) && defined(VITANATIVE_SPLIT_MODULE)'

def apply(runtime: Path) -> None:
    app = runtime / 'core/apputil.c'
    build = runtime / 'build.py'
    src, rules = app.read_text(encoding='utf-8'), build.read_text(encoding='utf-8')
    hle = runtime / 'core/hle.c'
    resolver = hle.read_text(encoding='utf-8')
    if 'include "vita_native_movie_player.h"' not in src:
        a, b = src.index('/* ---- SceAvPlayer (movies:'), src.index('static void h_app_state')
        if a >= b:
            raise ValueError('SceAvPlayer implementation anchors are out of order')
        src = src[:a] + f'{BLOCK}\n#include "vita_native_movie_player.h"\n#else\n' + src[a:b] + '#endif\n' + src[b:]
        a, b = src.index('\t{"sceAvPlayerInit"'), src.index('\n', src.index('{"sceAvPlayerResume"'))
        old = src[a:b]
        new = old
        for key, value in TABLE.items():
            if new.count(key) != 1:
                raise ValueError(f'Missing or duplicated SceAvPlayer import: {key}')
            new = new.replace(key, value, 1)
        src = src[:a] + f'{BLOCK}\n{new}\n#else\n{old}\n#endif' + src[b:]
    # hle_apputil is an exported OBJECT with a frozen ABI. Add a private
    # sentinel-terminated module table, using the existing hidden actuator
    # table precedent. No old dispatch entry is removed or replaced.
    hidden = 'const HleEntry hle_movie_loop[] __attribute__((visibility("hidden"))) = {'
    import_row = '{"sceAvPlayerSetLooping", h_avplayer_loop}'
    if hidden not in src:
        if import_row in src:
            raise ValueError('Unexpected old public AvPlayer looping entry')
        anchor = '#include "vita_native_movie_player.h"'
        if src.count(anchor) != 1:
            raise ValueError('Missing or duplicated movie implementation anchor')
        src = src.replace(anchor, anchor+'\n'+hidden+'\n    '+import_row+', {0,0}\n};',1)
    if src.count(hidden)!=1 or src.count(import_row)!=1:
        raise ValueError('Duplicated hidden AvPlayer looping table')
    declare = 'extern const HleEntry hle_movie_loop[] __attribute__((visibility("hidden")));'
    register = '    hle_movie_loop,'
    if declare not in resolver and register not in resolver:
        anchor = 'extern const HleEntry hle_actuator[] __attribute__((visibility("hidden")));'
        entry = '    hle_actuator,'
        if resolver.count(anchor)!=1 or resolver.count(entry)!=1:
            raise ValueError('Missing or duplicated hidden HLE table anchors')
        resolver = resolver.replace(anchor,anchor+'\n'+BLOCK+'\n'+declare+'\n#endif',1)
        resolver = resolver.replace(entry,entry+'\n'+BLOCK+'\n'+register+'\n#endif',1)
    if resolver.count(declare)!=1 or resolver.count(register)!=1:
        raise ValueError('Incomplete or duplicated hidden HLE registry')
    marker = '        LIBS.append("-lmediandk")'
    if marker not in rules:
        anchor = '        ENVDEF.append("-DVITANATIVE_SPLIT_MODULE")'
        if rules.count(anchor) != 1:
            raise ValueError('Missing split Android build rules')
        rules = rules.replace(anchor, f'{anchor}\n{marker}', 1)
    (runtime/'core/vita_native_movie_player.h').write_bytes(Path(__file__).with_name('movie_player.h').read_bytes())
    app.write_text(src, encoding='utf-8', newline='\n')
    hle.write_text(resolver, encoding='utf-8', newline='\n')
    build.write_text(rules, encoding='utf-8', newline='\n')

if __name__ == '__main__':
    import sys
    apply(Path(sys.argv[1]))
