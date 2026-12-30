# Optional native source fixtures

These synthetic host tests need the corresponding integrated native source tree and a POSIX C compiler. They are not prerequisites for the source-only Java/Python host checks; they do not read game data or execute Android code. Run explicitly only against source containing the matching native patch.

- `VN_SAVEDATA_SOURCE`: exact integrated `runtime/core/apputil.c`.
- `VN_FB_DIAG_SOURCE`: integrated native source root for both framebuffer tests.
- `VN_FETCH_COPY_SOURCE`: integrated `runtime/gfx/gfx_gpu.c`.
- `VN_MOVIE_LOOP_SOURCE`: integrated native source root.

Example: set the appropriate environment variable, then run `python -B -m unittest discover -s tests/optional-native -p test_native_fb_classifier_gate.py -v`. Missing source is not a passing native qualification; run only the fixture whose prerequisites are available.
