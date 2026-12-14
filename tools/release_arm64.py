"""Small reference/optimized pairs for the release runner's on-device checks."""
from pathlib import Path


def generate(folder, generator, header):
    from package_android_builder import REGISTER_PASS
    base = Path(__file__).parent / "android"
    flow = (base / "arm64_flow.py").read_text(encoding="utf8")
    site = (base / "arm64_site.h").read_text(encoding="utf8")
    if REGISTER_PASS not in generator or flow not in generator or site not in header:
        raise ValueError("Repackage the candidate with the current ARM64 passes")
    # Execute only the local generator helpers, never Python from the archive.
    ns = {}
    exec(REGISTER_PASS + "\n" + flow, ns)
    (folder / "rt.h").write_text(header, encoding="utf8")

    def insn(addr, statement, name="add"):
        return [f"L_{addr:08x}: /* {name} */", f"\tTR(0x{addr:x}u);", "\t" + statement]

    class Leaf:
        shared_body = aliases = False
        iaddrs = [16, 20]
        entry = 16

        def build(self):
            return (["void fn_00000010(Cpu *c) {", "\tENTER(c, 0x10u);"]
                    + insn(16, "c->r[0] = (c->r[0]) + (c->r[14]);")
                    + insn(20, "return;", "bx lr") + ["\treturn;", "}"])

    leaf = Leaf()
    _, leaves = ns["vita_leaf_index"]([leaf])
    call = insn(32, "c->r[0] = (c->r[0]) + (0x1u);") + insn(
        36, "c->r[14] = 0x29u; fn_00000010(c); if (__builtin_expect(c->stop != 0, 0)) return;", "bl")
    loop = (insn(48, "c->r[1] = (c->r[1]) + (c->r[2]);")
            + insn(52, "c->r[2] = SUBC(c, c->r[2], 0x1u, 1, 1);", "subs")
            + insn(56, "if (COND(c, 2)) {", "bne") + ["\tgoto L_00000030;", "\t}"])
    code = ['#include "rt.h"', '#include <stdio.h>', *leaf.build()]
    for name, body, marker in (("call", call, "defined(VITA_TRAIN)"), ("loop", loop, "while (__builtin_expect")):
        fast = ns["vita_register_blocks"](body, leaves)
        if not any(marker in line for line in fast):
            raise ValueError("Missing fast path for " + name)
        for prefix, lines in (("ref", body), ("opt", fast)):
            code.extend([f"void {prefix}_{name}(Cpu *c) {{", *lines, "c->r[3]++;", "}"])
    interior = ns["vita_register_blocks"](["\tgoto L_00000034;", *loop], leaves)
    if any("while (__builtin_expect" in line for line in interior):
        raise ValueError("Loop specialization crossed an entry")
    for rhs in ("c->c", "c->r[0] + c->c", "ADDC(c, c->r[0], c->r[1], c->c, 1)",
                "SUBC(c, c->r[0], c->r[1], c->c, 1)"):
        consuming = [*loop[:2], f"\tc->r[1] = {rhs};", *loop[3:]]
        if any("while (__builtin_expect" in line for line in ns["vita_register_blocks"](consuming, leaves)):
            raise ValueError("Loop specialization crossed a carry read: " + rhs)
    code.append(r'''
static int calls;
static GuestFn lookup(uint32_t a) {
    calls++;
    return a == 0 ? ref_call : a == 2 ? opt_call : NULL;
}
int main(void) {
    VitaSite site = {0};
    if (vita_resolve(&site, 4, lookup) ||
        vita_resolve(&site, 0, lookup) != ref_call ||
        vita_resolve(&site, 0, lookup) != ref_call || calls != 2 ||
        vita_resolve(&site, 2, lookup) != opt_call ||
        vita_resolve(&site, 4, lookup)) return 11;
    for (unsigned i = 0; i < 512; i++) {
        Cpu a = {0};
        a.r[0] = ~i;
        a.r[1] = i * 2654435761u;
        a.r[2] = i + 1;
        a.stop = i & 1;
        a.v = a.n = 1;
        Cpu b = a;
        ref_call(&a); opt_call(&b);
        if (memcmp(&a, &b, sizeof a)) return 12;
        ref_loop(&a); opt_loop(&b);
        if (memcmp(&a, &b, sizeof a)) return 13;
    }
    puts("ARM64_OK");
    return 0;
}
''')
    (folder / "flow.c").write_text("\n".join(code), encoding="utf8")
