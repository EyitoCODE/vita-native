/* Synthetic decoder output for the actual Vita Native USSE-to-SPIR-V translator.
 * No game code or shader is used. Any unplanned decoder request fails the test.
 */
#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "usse_internal.h"
#include "usse_spirv.h"

struct UsseProgram { UOp code[11]; };

const UOp *usse_program_code(const UsseProgram *program, int secondary, int *count) {
    *count = secondary ? 0 : 11;
    return secondary ? NULL : program->code;
}
int usse_is_fragment(const UsseProgram *program) { (void)program; return 0; }
int usse_program_pa_words(const UsseProgram *program) { (void)program; return 4; }
uint32_t usse_program_hash(const UsseProgram *program) { (void)program; return 1; }

int usse_thread_buffer_info(const UsseProgram *p, int sa, int32_t *bias, uint32_t *words) {
    (void)p; (void)sa; (void)bias; (void)words; abort();
}
int usse_texture_buffer_info(const UsseProgram *p, int sa, int32_t *bias, uint32_t *words) {
    (void)p; (void)sa; (void)bias; (void)words; abort();
}
uint32_t usse_texture_buffer_word(const UsseProgram *p, uint32_t word) {
    (void)p; (void)word; abort();
}
void usse_vdual_decode(const UOp *op, UsseDual *v) { (void)op; (void)v; abort(); }

static void branch(UsseProgram *program, int pc, int target, int predicated) {
    program->code[pc].op = OP_BR;
    program->code[pc].pred_kind = (uint8_t)predicated;
    program->code[pc].imm = target - pc;
}

int main(int argc, char **argv) {
    if (argc != 4) return 2;
    int mismatch = !strcmp(argv[1], "mismatch");
    int reject = !strcmp(argv[2], "reject");
    if ((!mismatch && strcmp(argv[1], "shared")) ||
        (!reject && strcmp(argv[2], "accept"))) return 2;

    UsseProgram program = {0}; /* Every non-branch instruction is NOP. */
    /* Parent selection (0): then closes at 6 and else begins at 7; merge 10.
     * First inner selection (1): then closes at 3, else begins at 4 and also
     * merges at 10. Second inner selection (4) skips to the same merge.
     * At 6, two unfinished selections must be closed before entering the
     * parent's else. Mismatch instead makes the innermost merge 9.
     */
    branch(&program, 0, 7, 1);
    branch(&program, 1, 4, 1);
    branch(&program, 3, 10, 0);
    branch(&program, 4, mismatch ? 9 : 10, 1);
    branch(&program, 6, 10, 0);
    const uint32_t sa[256] = {0};
    int sampled = 0;
    SpirvModule result = usse_spirv_translate(&program, NULL, NULL, sa,
                                             16, NULL, &sampled, 0, 0, 0, NULL);
    int status = 0;
    if (reject) {
        if (result.ok || !strstr(result.err, "branch at instruction 6") || result.words) {
            fprintf(stderr, "expected branch rejection at instruction 6, ok=%d error=%s\n",
                    result.ok, result.err);
            status = 1;
        }
    } else if (!result.ok || !result.words || result.nwords < 5 || result.words[0] != 0x07230203u) {
        fprintf(stderr, "expected a translated module, got %s\n", result.err);
        status = 1;
    } else {
        FILE *file = fopen(argv[3], "wb");
        if (!file) {
            perror("opening SPIR-V output");
            status = 1;
        } else {
            for (uint32_t i = 0; i < result.nwords && !status; ++i) {
                uint32_t w = result.words[i];
                unsigned char bytes[4] = {w & 0xffu, (w >> 8) & 0xffu, (w >> 16) & 0xffu, w >> 24};
                if (fwrite(bytes, 1, sizeof bytes, file) != sizeof bytes) status = 1;
            }
            if (fclose(file)) status = 1;
        }
    }
    usse_spirv_free(&result);
    return status;
}
