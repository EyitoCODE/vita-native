"""Package local ARM64 tools for the Android on-device developer APK."""

import argparse
import hashlib
import json
import re
from pathlib import Path
import shutil
import zipfile


def regional_packs(packs, titles, catalog):
    """Resolve a filtered kit by release family without changing the source packs."""
    families = {}
    for ids in json.loads(catalog.read_text(encoding="utf-8")).values():
        for title in ids:
            if not re.fullmatch(r"PCS[A-I][0-9]{5}", title) or title in families:
                raise ValueError(f"Invalid or duplicate regional title: {title}")
            families[title] = set(ids)
    selected = set(titles or ())
    available = sorted(packs.glob('*/pack.toml'))
    if not selected:
        return available
    import tomllib
    found, result = set(), []
    for path in available:
        owner = path.parent.name
        with path.open('rb') as stream:
            declared = tomllib.load(stream).get('OTHER_TITLES', '').split()
        hits = selected.intersection(families.get(owner, {owner}).union(declared))
        if hits:
            result.append(path)
            found.update(hits)
    if selected - found:
        raise FileNotFoundError(f"No regional profile for {sorted(selected-found)}")
    return result


REGISTER_PASS = r'''
import re as _vita_re
_vita_gpr = _vita_re.compile(r"c->r\[(?:[0-9]|1[0-4])\]")
# After replacing GPR operands only integer literals and operators are pure.
# A character whitelist also admitted c->c, a loop-carried flag dependency.
_vita_expr = _vita_re.compile(r"(?:0x[0-9a-fA-F]+[uU]?|[0-9][uU]?|[ ()+*~|&^-]|<<|>>)+")

def vita_register_blocks(lines, leaves):
    # The indirect dispatch switch also names every possible entry label.
    targets = set(_vita_re.findall(r"goto\s+(L_[0-9a-f]+)", "\n".join(lines)))
    result = []
    inline_budget = 12
    pos = 0
    while pos < len(lines):
        end = pos
        local, dirty = {}, set()
        statements = []
        inlined = False
        while end + 2 < len(lines) and end - pos < 48:
            label, trace, insn = lines[end:end+3]
            if (not label.startswith("L_") or not trace.startswith("\tTR(")
                    or (end != pos and label.partition(":")[0] in targets)):
                break
            op = vita_assignment(insn)
            group = [op] if op else vita_link(insn, leaves) if inline_budget else None
            if not group:
                break
            regs = set(local)
            for dst, reads, rhs in group:
                regs.update(reads)
                regs.add(dst)
            if len(regs) > 8:
                break
            for dst, reads, rhs in group:
                for reg in reads:
                    local.setdefault(reg, "vr" + reg[5:-1])
                local.setdefault(dst, "vr" + dst[5:-1])
                dirty.add(dst)
            statements.extend(group)
            end += 3
            if not op:
                inline_budget -= 1
                inlined = True
                break
        if statements and not inlined and lines[pos].partition(":")[0] in targets:
            loop = vita_countdown(lines, pos, end, targets, local, dirty, statements)
            if loop:
                result.extend(loop)
                pos = end + 8
                continue
        if not inlined and (len(statements) < 3 or len(dirty) == len(statements)):
            result.append(lines[pos])
            pos += 1
            continue
        # All writes are visible on exit. Remove overwritten results and
        # the pure arithmetic feeding them, without crossing entry labels.
        live_in = dirty.copy()
        kept = []
        for dst, reads, rhs in reversed(statements):
            if dst not in live_in:
                continue
            live_in.remove(dst)
            live_in.update(reads)
            kept.append("\t" + local[dst] + " = " +
                        _vita_gpr.sub(lambda match: local[match[0]], rhs) + ";")
        # Preserve per-instruction visibility for tracing and verification.
        result.append("#if defined(RECOMP_TRACE) || defined(RECOMP_VERIFY)" +
                      (" || defined(VITA_TRAIN)" if inlined else ""))
        result.extend(lines[pos:end])
        result.extend(("#else", lines[pos], "\t{"))
        for reg, var in local.items():
            if reg not in dirty and reg not in live_in:
                continue
            result.append("\tuint32_t " + var + (" = " + reg if reg in live_in else "") + ";")
        result.extend(reversed(kept))
        result.extend("\t" + reg + " = " + local[reg] + ";" for reg in local if reg in dirty)
        if inlined:
            result.append("\tif (__builtin_expect(c->stop != 0, 0)) return;")
        result.extend(("\t}", "#endif"))
        pos = end
    return result
'''


def optimize_recompiler(code):
    """Specialize the packaged generator for the Android ARM64 compiler."""
    changes = [
        ('def main():', REGISTER_PASS + '\n' +
         '\n'.join(Path(__file__).with_name('android').joinpath(name).read_text(encoding='utf-8')
                   for name in ('arm64_vectors.py', 'arm64_flow.py'))
         + '\ndef main():'),
        ('    sizes, offs = [], [0]', '''    small, leaves = vita_leaf_index(fns)
    sizes, offs = [], [0]'''),
        ('            body = f.build()', '''            body = small.pop(f.entry, None)
            body = vita_register_blocks(f.build() if body is None else body, leaves)'''),
        (' GuestFn f = recomp_lookup_here(t & ~1u); if (f) f(c);',
         ' static VitaSite site; GuestFn f = vita_resolve(&site, t & ~1u, recomp_lookup_here); if (f) f(c);'),
        # A non-linking direct branch already returns immediately. Leave LR
        # untouched and expose the tail position to the AArch64 backend.
        ('return [f"{lr}fn_{t:08x}(c); if (c->stop) return;"]',
         '''if not link:
                return [f"fn_{t:08x}(c);"]
            return [f"{lr}fn_{t:08x}(c); if (__builtin_expect(c->stop != 0, 0)) return;"]'''),
        ('def translate(self, i):', 'def translate(self, i, following=None):'),
        ('        for i in body:', '        for position, i in enumerate(body):'),
        ('for s in self.translate(i):',
         'for s in self.translate(i, body[position+1] if position+1 < len(body) else None):'),
    ]
    # Keep no-carry ALU expressions visible to the register pass. Operand
    # generation returns uint32_t registers or unsigned immediate literals.
    for op, left, right, carry in (('+','a','b',0), ('-','a','b',1), ('-','b','a',1)):
        helper = "ADDC" if op == "+" else "SUBC"
        call = f'{helper}(c, {{{left}}}, {{{right}}}, {carry}, {{1 if S else 0}})'
        changes.append(('e = f"' + call + '"',
                        'e = f"' + call + '" if S else f"({' + left + '}) ' + op + ' ({' + right + '})"'))
    anchor = '        return f"SHIFT(c, {v}, {st}, {amt}, {1 if setc else 0})"'
    changes.append((anchor, '''        if not setc and st in (2, 3, 4) and 0 < o.shift.value < 32:
            if st == 4:
                return f"__builtin_rotateright32({v}, {amt})"
            return f"({v} {'<<' if st == 2 else '>>'} {amt})"
''' + anchor))
    anchor = '        S = i.update_flags and mn.endswith("s") and mn != "mls"'
    changes.append((anchor, anchor + '''
        # A plain CMP/CMN reads no carry and replaces all four flags. Never
        # optimize across hooks, indirect jumps, IT predicates or a decode gap.
        if (S and mn in ("adds", "subs", "movs", "muls") and i.cc == 15
                and following is not None and following.address == i.address + i.size
                and following.cc == 15 and following.mnemonic.split(".")[0] in ("cmp", "cmn")
                and i.address not in IHOOKS and ops and ops[0].type == ARM_OP_REG
                and md.reg_name(ops[0].reg) != "pc"):
            operands = following.operands
            if (len(operands) == 2 and operands[0].type == ARM_OP_REG
                    and operands[1].type in (ARM_OP_REG, ARM_OP_IMM)
                    and not operands[1].shift.type and "rrx" not in following.op_str):
                S = False'''))
    # A single host base for adjacent words lets Clang keep the guest address
    # and register values live. Keep individual volatile accesses, even for
    # consecutive registers. Use the ordinary path for wrapping or watched stores.
    anchor = '        if wb and not (load and base in names):'
    changes.append((anchor, '''        if n >= 3 and (load or "pc" not in names) and "pc" not in names[:-1]:
            guard = f"ea <= 0x{(1 << 32) - 4*n:x}u"
            if not load:
                guard += " && !recomp_watch_hi"
            ordinary = out[1:]
            out = out[:1] + [f" if (__builtin_expect({guard}, 1)) {{",
                              " typedef uint32_t VitaWord __attribute__((aligned(1), may_alias));",
                              " volatile VitaWord *words = (volatile VitaWord *)G(ea);"]
            for k, nm in enumerate(names):
                if nm == "pc":
                    if not load:
                        out.append(f" words[{k}] = 0x{i.address + self.pc_off:x}u;")
                    continue
                reg = f"c->r[{GPR[nm]}]"
                # Keep the CPU register bank out of the alias set of guest
                # memory. Bound the number of simultaneous ARM64 temporaries.
                if n <= 8:
                    out.append(f" uint32_t v{k} = words[{k}];" if load else f" uint32_t v{k} = {reg};")
                else:
                    out.append(f" {reg} = words[{k}];" if load else f" words[{k}] = {reg};")
            if n <= 8:
                for k, nm in enumerate(names):
                    if nm != "pc":
                        out.append(f" c->r[{GPR[nm]}] = v{k};" if load else f" words[{k}] = v{k};")
            out += [" } else {"] + ordinary + [" }"]
''' + anchor))
    # Full-register VLD1/VST1 transfers can share the host base. Lane and
    # broadcast transfers have already returned before this part of vfp().
    anchor = '''            for k, dn in enumerate(ds):
                out.append(f" c->vfp.d[{dn}] = RD64(ea + {8 * k});" if mn == "vld1" else f" WR64(ea + {8 * k}, c->vfp.d[{dn}]);")'''
    changes.append((anchor, '''            if len(ds) > 1:
                guard = f"ea <= 0x{(1 << 32) - 8 * len(ds):x}u"
                if mn == "vst1":
                    guard += " && !recomp_watch_hi"
                out.append(f" if (__builtin_expect({guard}, 1)) {{"
                           " typedef uint64_t VitaDWord __attribute__((aligned(1), may_alias));"
                           " volatile VitaDWord *p = (volatile VitaDWord *)G(ea);")
                for k, dn in enumerate(ds):
                    out.append(f" c->vfp.d[{dn}] = p[{k}];" if mn == "vld1" else f" p[{k}] = c->vfp.d[{dn}];")
                out.append(" } else {")
''' + anchor + '''
            if len(ds) > 1:
                out.append(" }")'''))
    # Whole D/Q registers only. Leave scalar lanes and mixed widths upstream.
    anchor = '        if mn == "vext" and len(ops) == 4 and ops[3].type == ARM_OP_IMM:'
    changes.append((anchor, '''        if (mn == "vdup" and dt in ("8", "16", "32") and len(ops) == 2
                and regs[1] and regs[1][0] in ("r", "d")):
            dst, count = dbytes(regs[0])
            lane = max(ops[1].vector_index, 0)
            if regs[1][0] == "r" or lane < 64 // int(dt):
                src = (f"c->r[{regs[1][1]}]" if regs[1][0] == "r" else
                       f"(c->vfp.d[{regs[1][1]}] >> {lane * int(dt)})")
                return [f"{{ typedef uint{dt}_t V __attribute__((vector_size({count * 8})));"
                        f" uint{dt}_t scalar = (uint{dt}_t){src}; V result = (V){{0}} + scalar;"
                        f" __builtin_memcpy(&c->vfp.d[{dst}], &result, sizeof result); }}"]
        if mn in _vita_resize and len(ops) in (2, 3) and "[" not in i.op_str:
            immediate = ops[-1].type == ARM_OP_IMM
            sources = regs[:-1] if immediate else regs
            if (len(sources) >= 2 and all(r and r[0] in ("d", "q") for r in sources)
                    and all(o.vector_index < 0 for o in ops[:len(sources)])):
                fast = vita_vector_resize(mn, dt, sources, ops[-1].imm if immediate else None)
                if fast is not None:
                    return [fast]
        if (mn == "vext" and len(ops) == 4 and ops[3].type == ARM_OP_IMM
                and all(r and r[0] == regs[0][0] for r in regs[:3])):
            offset = ops[3].imm * (int(dt) // 8 if dt.isdigit() else 1)
            fast = vita_arm64_vector(mn, "8", tuple(map(dbytes, regs[:3])), offset)
            if fast is not None:
                return [fast]
        if (len(ops) in (2, 3) and "[" not in i.op_str
                and all(r and r[0] == regs[0][0] for r in regs)
                and all(o.vector_index < 0 for o in ops)):
            fast = vita_arm64_vector(mn, dt, tuple(map(dbytes, regs)))
            if fast is not None:
                return [fast]
        if (len(ops) == 3 and all(r and r[0] == regs[0][0] for r in regs)
                and all(o.vector_index < 0 for o in ops)):
            if mn in ("vmax", "vmin") and dt in ("s8", "u8", "s16", "u16", "s32", "u32"):
                (dst, count), (left, _), (right, _) = map(dbytes, regs)
                ty = ("int" if dt[0] == "s" else "uint") + dt[1:] + "_t"
                cmp = ">" if mn == "vmax" else "<"
                return [f"{{ typedef {ty} V __attribute__((vector_size({count * 8}))); V a, b;"
                        f" __builtin_memcpy(&a, &c->vfp.d[{left}], sizeof a);"
                        f" __builtin_memcpy(&b, &c->vfp.d[{right}], sizeof b);"
                        f" V mask = (V)(a {cmp} b); V value = (mask & a) | (~mask & b);"
                        f" __builtin_memcpy(&c->vfp.d[{dst}], &value, sizeof value); }}"]
            if dt == "f32" and mn in ("vadd", "vsub", "vmul", "vmla", "vmls"):
                (dst, count), (left, _), (right, _) = map(dbytes, regs)
                op = {"vadd": "+", "vsub": "-", "vmul": "*", "vmla": "+", "vmls": "-"}[mn]
                clean = f"vita_fz{count * 2}"
                body = (f"{{ typedef float Vec __attribute__((vector_size({count * 8}))); Vec a, b, result;"
                        f" __builtin_memcpy(&a, &c->vfp.d[{left}], sizeof a);"
                        f" __builtin_memcpy(&b, &c->vfp.d[{right}], sizeof b);")
                if mn in ("vmla", "vmls"):
                    body += (f" Vec acc; __builtin_memcpy(&acc, &c->vfp.d[{dst}], sizeof acc);"
                             f" Vec product = {clean}({clean}(a) * {clean}(b));"
                             f" result = {clean}({clean}(acc) {op} product);")
                else:
                    body += f" result = {clean}({clean}(a) {op} {clean}(b));"
                return [body + f" __builtin_memcpy(&c->vfp.d[{dst}], &result, sizeof result); }}"]
            integer = mn in ("vadd", "vsub", "vmul", "vmla", "vmls") and dt in ("i8", "i16", "i32", "i64")
            logical = mn in ("vand", "vorr", "veor", "vbic", "vorn") and not dt
            if (integer and not (mn in ("vmul", "vmla", "vmls") and dt == "i64")) or logical:
                bits = int(dt[1:]) if integer else 8
                (dst, count), (left, _), (right, _) = map(dbytes, regs)
                op = {"vadd": "+", "vsub": "-", "vmul": "*", "vmla": "+", "vmls": "-", "vand": "&", "vorr": "|",
                      "veor": "^", "vbic": "& ~", "vorn": "| ~"}[mn]
                operation = f"result = a {op} b;"
                if mn in ("vmla", "vmls"):
                    operation = f"__builtin_memcpy(&result, &c->vfp.d[{dst}], sizeof result); result = result {op} a * b;"
                return [f"{{ typedef uint{bits}_t V __attribute__((vector_size({count * 8}))); V a, b, result;"
                        f" __builtin_memcpy(&a, &c->vfp.d[{left}], sizeof a);"
                        f" __builtin_memcpy(&b, &c->vfp.d[{right}], sizeof b);"
                        f" {operation} __builtin_memcpy(&c->vfp.d[{dst}], &result, sizeof result); }}"]
''' + anchor))
    for old, new in changes:
        if code.count(old) != 1:
            raise ValueError("Review the pinned recompiler before applying ARM flag optimization")
        code = code.replace(old, new)
    return code


def vector_helpers():
    # Match FZF exactly, including signed subnormal flush and canonical NaNs.
    # Integer masks also keep the intermediate multiply separate from the add.
    return '\n#ifndef VITA_VECTOR_FZ\n#define VITA_VECTOR_FZ\n' + ''.join(f'''
typedef float VitaF{n} __attribute__((vector_size({4*n})));
static inline VitaF{n} vita_fz{n}(VitaF{n} input) {{
    typedef uint32_t U __attribute__((vector_size({4*n})));
    U bits;
    __builtin_memcpy(&bits, &input, sizeof bits);
    U mag = bits & 0x7fffffffu;
    U tiny = (U)(mag < 0x00800000u);
    U nan_mask = (U)(mag > 0x7f800000u);
    bits &= ~(tiny & 0x7fffffffu);
    bits = (bits & ~nan_mask) | (nan_mask & 0x7fc00000u);
    __builtin_memcpy(&input, &bits, sizeof input);
    return input;
}}
''' for n in (2, 4)) + '#endif\n'


def harden_analyzer(code):
    """Add defensive ELF module-table validation and reduce peak Capstone cache memory.

    The analyzer is bundled from the pinned Project Nativ source. Keep these
    transformations exact so a dependency update cannot silently skip them.
    """
    cache_old = "INSN_CACHE_MAX = 131072   # Analyser.insn's memo bound (~0.55 GB)"
    cache_new = "INSN_CACHE_MAX = 32768    # Keep the instruction memo near 128 MiB"
    if code.count(cache_old) != 1:
        raise ValueError("Review the pinned analyzer before changing its instruction-cache limit")
    code = code.replace(cache_old, cache_new)

    old_tables = '''    def tables(self, at):
        """the module info's export (at 0x24) or import (at 0x2c) table entries, as (size, file offset)"""
        seg = self.loads[0]
        top, end = struct.unpack_from("<II", self.b, self.mi + at)
        o, out = seg[1] + top, []
        while o < seg[1] + end:
            size = struct.unpack_from("<H", self.b, o)[0]
            if not size:
                break
            out.append((size, o))
            o += size
        return out
'''
    new_tables = '''    def tables(self, at):
        """Return validated module export/import entries as (size, file offset)."""
        label = getattr(self, "name", "<unknown module>")
        if not self.loads:
            raise ValueError(f"{label}: no loadable segment for module tables")
        seg = self.loads[0]
        meta = self.mi + at
        if meta < 0 or meta + 8 > len(self.b):
            raise ValueError(f"{label}: module table metadata at {meta:#x} is outside the ELF")
        top, end = struct.unpack_from("<II", self.b, meta)
        segment_start = seg[1]
        segment_end = segment_start + seg[4]
        start, stop = segment_start + top, segment_start + end
        if (top > end or start < segment_start or stop > segment_end
                or stop > len(self.b)):
            raise ValueError(
                f"{label}: invalid module table range at metadata {meta:#x} "
                f"(relative {top:#x}..{end:#x}, file {start:#x}..{stop:#x}, "
                f"segment {segment_start:#x}..{segment_end:#x}, file size {len(self.b):#x})"
            )
        o, out = start, []
        while o < stop:
            if o + 2 > stop:
                raise ValueError(f"{label}: truncated module table size at file offset {o:#x}")
            size = struct.unpack_from("<H", self.b, o)[0]
            if not size:
                break
            if size < 0x24 or o + size > stop:
                raise ValueError(
                    f"{label}: invalid module table entry size {size:#x} at file offset {o:#x} "
                    f"(table ends at {stop:#x})"
                )
            out.append((size, o))
            o += size
        return out
'''
    if code.count(old_tables) != 1:
        raise ValueError("Review the pinned analyzer's Module.tables() before applying ELF bounds checks")
    return code.replace(old_tables, new_tables)


def package(output, zig, runner, python, capstone, nativ, packs, kit, titles=None, firmware_crypto=None,
            game_license=False):
    """Package tool inputs and write APK markers for the capabilities they provide."""
    if game_license and not firmware_crypto:
        raise ValueError('--game-license requires --firmware-crypto')
    output.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(zig / 'zig', output / 'libvita_zig.so')
    shutil.copyfile(runner, output / 'libvita_python.so')
    android = Path(__file__).with_name('android')
    with zipfile.ZipFile(output / 'builder.zip', 'w', zipfile.ZIP_DEFLATED, compresslevel=3) as archive:
        def copy(source, target):
            if source.is_file():
                archive.write(source, target)
                return
            if not source.is_dir():
                raise FileNotFoundError(source)
            for item in sorted(source.rglob('*')):
                relative = item.relative_to(source)
                # Android CPython uses *_python.so SONAMEs. Generic aliases
                # shadow Android's own crypto libraries when loading SDL.
                if target == 'python/lib' and relative.as_posix() in (
                        'libcrypto.so', 'libssl.so', 'libsqlite3.so', 'libsqlite3.so.0'):
                    canonical = source / (item.name.split('.')[0] + '_python.so')
                    if canonical.is_file() and item.read_bytes() == canonical.read_bytes():
                        continue
                if target == 'python/lib' and relative.parts[1:2] == ('test',):
                    # CPython's regression tests include private-key fixtures.
                    continue
                if item.is_file() and '__pycache__' not in relative.parts and item.suffix not in ('.pyc', '.pyo'):
                    destination = target + '/' + relative.as_posix()
                    if destination == 'nativ/recompiler/recomp.py':
                        archive.writestr(destination, optimize_recompiler(item.read_text(encoding='utf-8')))
                    elif destination == 'nativ/recompiler/analyze.py':
                        archive.writestr(destination, harden_analyzer(item.read_text(encoding='utf-8')))
                    elif destination == 'nativ/recompiler/rt.h':
                        header = item.read_text(encoding='utf-8').replace('#define ENTER(c, a) ((void)0)', '''
#ifdef VITA_TRAIN
void vita_hit(uint32_t address);
#define ENTER(c, a) vita_hit(a)
#else
#define ENTER(c, a) ((void)0)
#endif''')
                        anchor = 'static inline uint32_t RBIT(uint32_t v) {'
                        header = header.replace(anchor, anchor + '''
#if defined(__clang__) && defined(__aarch64__)
    return __builtin_bitreverse32(v);
#endif
''')
                        anchor = 'typedef void (*GuestFn)(Cpu *);'
                        if header.count(anchor) != 1:
                            raise ValueError('Unexpected guest function declaration')
                        cache = Path(__file__).with_name('android').joinpath('arm64_site.h')
                        header = header.replace(anchor, anchor + '\n' + cache.read_text(encoding='utf-8'))
                        archive.writestr(destination, header + vector_helpers())
                    else:
                        archive.write(item, destination)

        copy(python / 'lib', 'python/lib')
        copy(android / 'prepare_game.py', 'prepare_game.py')
        for name in ('__init__.py', 'sfo.py'):
            copy(nativ / 'decrypt/vitadecrypt' / name, 'nativ/decrypt/vitadecrypt/' + name)
        if firmware_crypto:
            copy(firmware_crypto / 'Crypto', 'bindings/Crypto')
            copy(firmware_crypto / 'pycryptodome-license.txt', 'pycryptodome-license.txt')
            for name in ('pup.py', 'fat16.py', 'keys.py', 'sce_self.py'):
                copy(nativ / 'decrypt/vitadecrypt' / name, 'nativ/decrypt/vitadecrypt/' + name)
            copy(android / 'extract_firmware.sh', 'extract_firmware.sh')
        if game_license:
            for name in ('rif.py', 'pkg.py', 'pfs.py'):
                copy(nativ / 'decrypt/vitadecrypt' / name, 'nativ/decrypt/vitadecrypt/' + name)
        # Firmware and add-on imports can stop before the compiler and packs.
        archive.writestr('extractor-end.txt', b'1')
        copy(zig / 'lib', 'zig-lib')
        copy(capstone, 'bindings/capstone')
        for name in ('pipeline', 'recompiler', 'decrypt/nidmap.tsv'):
            copy(nativ / name, 'nativ/' + name)
        catalog = android.parents[1] / 'app/src/main/assets/regional-editions.json'
        copy(catalog, 'regional-editions.json')
        pack_files = regional_packs(packs, titles, catalog)
        if not pack_files:
            raise FileNotFoundError(f'No pack.toml files found under {packs}')
        for pack_file in pack_files:
            title_id = pack_file.parent.name
            copy(pack_file, f'packs/{title_id}/pack.toml')
        copy(kit, 'kit')
        # Compute once for all incremental builds using this packaged toolchain.
        fingerprint = hashlib.sha256()
        for item in [output / 'libvita_zig.so', *sorted(kit.rglob('*'))]:
            if item.is_file():
                name = item.relative_to(kit).as_posix() if kit in item.parents else 'zig'
                fingerprint.update(name.encode() + b'\0' + item.stat().st_size.to_bytes(8, 'big'))
                with item.open('rb') as stream:
                    for block in iter(lambda: stream.read(1024 * 1024), b''):
                        fingerprint.update(block)
        archive.writestr('kit/.toolchain-sha256', fingerprint.hexdigest())
        for name in ('generate_guest.sh', 'guest_module.c', 'guest_module.h', 'guest_module.map',
                     'experimental_launch.py', 'select_profile.py', 'prepare_game.sh'):
            copy(android / name, name)
    marker = output / 'firmware-pup.txt'
    (output / 'game-license.txt').unlink(missing_ok=True)
    if firmware_crypto:
        marker.write_text('3.74\n', encoding='ascii')
    elif marker.exists():
        marker.unlink()
    if game_license:
        (output / 'game-license.txt').write_text('1\n', encoding='ascii')
    (output / 'experimental-builder.txt').write_text('1\n', encoding='ascii')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('output', 'zig', 'runner', 'python', 'capstone', 'nativ', 'packs', 'kit'):
        parser.add_argument(name, type=Path)
    parser.add_argument('--titles', nargs='+', help='Optional list of title IDs whose pack.toml should be bundled')
    parser.add_argument('--firmware-crypto', type=Path, help='Android PyCryptodome subset for official PUP preparation')
    parser.add_argument('--game-license', action=argparse.BooleanOptionalAction, default=False,
                        help='Explicitly enable optional PKG, PFS and local license support (off by default)')
    package(**vars(parser.parse_args()))
