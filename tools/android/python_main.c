#include <Python.h>

/* AndroidBuildService supplies PYTHONHOME and runs the packaged CPython entry point. */
int main(int argc, char **argv) {
    return Py_BytesMain(argc, argv);
}
