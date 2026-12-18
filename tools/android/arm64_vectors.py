"""Whole-register integer emitters embedded in the Android guest generator."""

_vita_compare = {"vceq": "==", "veq": "==", "vcgt": ">", "vcge": ">=", "vclt": "<", "vcle": "<="}
_vita_select = {"vbsl": "(old & a) | (~old & b)", "vbit": "(a & b) | (old & ~b)",
                "vbif": "(a & ~b) | (old & b)"}

_vita_long = {"vaddl": "+", "vaddw": "+", "vsubl": "-", "vsubw": "-",
              "vmull": "*", "vmlal": "*", "vmlsl": "*"}
_vita_shift = {"vshr", "vshl", "vsra", "vrshr", "vrsra"}
_vita_resize = set(_vita_long) | _vita_shift | {"vmovl", "vmovn", "vshll", "vshrn", "vrshrn"}


def vita_vector_resize(mn, dt, regs, shift):
    """Use Clang vector conversions with the same lane count at both widths."""
    if dt not in ("i8", "u8", "s8", "i16", "s16", "u16", "i32", "s32", "u32", "i64", "s64", "u64"):
        return None
    bits = int(dt[1:])
    shape = "".join(r[0] for r in regs)
    dst = regs[0][1] * (2 if shape[0] == "q" else 1)

    def vector(name, width, size, signed=False):
        ty = "int" if signed else "uint"
        return f" typedef {ty}{width}_t {name} __attribute__((vector_size({size})));"

    def read(name, ty, i):
        index = regs[i][1] * (2 if shape[i] == "q" else 1)
        return f" {ty} {name}; __builtin_memcpy(&{name}, &c->vfp.d[{index}], sizeof({name}));"

    def emit(body, expr):
        return ("{" + body + f" V result = {expr};" +
                f" __builtin_memcpy(&c->vfp.d[{dst}], &result, sizeof(result)); }}")

    if mn in _vita_shift:
        if shape not in ("dd", "qq") or shift is None or bits == 64:
            return None
        size = 16 if shape == "qq" else 8
        body = vector("V", bits, size) + read("a", "V", 1)
        if mn == "vshl":
            return emit(body, f"a << {shift}") if 0 <= shift < bits else None
        if not 1 <= shift <= bits or dt[0] == "i":
            return None
        # Separate the last discarded bit to avoid overflow during rounding.
        if dt[0] == "s":
            body += vector("S", bits, size, True)
            expr = f"(V)(((S)a) >> {min(bits-1, shift)})"
        else:
            expr = f"(a >> {shift})" if shift < bits else "(V){0}"
        if mn in ("vrshr", "vrsra"):
            expr += f" + ((a >> {shift-1}) & 1)"
        if mn in ("vsra", "vrsra"):
            body += read("old", "V", 0)
            expr = "old + " + expr
        return emit(body, expr)

    if mn in ("vmovn", "vshrn", "vrshrn"):
        if shape != "dq" or bits < 16 or dt[0] != "i":
            return None
        body = vector("V", bits//2, 8) + vector("W", bits, 16) + read("a","W",1)
        expr = "a"
        if mn != "vmovn":
            if shift is None or not 1 <= shift <= bits//2:
                return None
            expr = f"(a >> {shift})"
            if mn == "vrshrn":
                expr += f" + ((a >> {shift-1}) & 1)"
        return emit(body, f"__builtin_convertvector({expr}, V)")

    if bits == 64 or (dt[0] == "i" and mn != "vshll"):
        return None
    wide_first = mn in ("vaddw", "vsubw")
    expected = "qd" if mn in ("vmovl", "vshll") else "qqd" if wide_first else "qdd"
    if shape != expected:
        return None
    # Extend signed lanes before reinterpreting them as unsigned. All subsequent
    # arithmetic wraps at the destination width, including multiply-accumulate.
    body = vector("V", 2*bits, 16) + vector("N", bits, 8, dt[0] == "s")
    body += vector("W", 2*bits, 16, dt[0] == "s")
    body += read("a", "V" if wide_first else "N", 1)
    expr = "a" if wide_first else "((V)__builtin_convertvector(a, W))"
    if mn == "vshll":
        if shift is None or not 0 <= shift <= bits:
            return None
        expr += f" << {shift}"
    elif mn in _vita_long:
        body += read("b","N",2)
        expr += f" {_vita_long[mn]} ((V)__builtin_convertvector(b, W))"
        if mn in ("vmlal", "vmlsl"):
            body += read("old","V",0)
            expr = ("old + " if mn == "vmlal" else "old - ") + expr
    return emit(body, expr)


def vita_arm64_vector(mn, dt, operands, offset=None):
    # Only whole, equally sized D or Q registers reach this emitter.
    dst, count = operands[0]
    select = mn in _vita_select and not dt
    bits = "8" if select or (mn == "vmvn" and not dt) else (dt or "").lstrip("isu")
    if bits not in ("8", "16", "32"):
        return None
    lanes = count * 64 // int(bits)

    def load(var, index):
        return f" V {var}; __builtin_memcpy(&{var}, &c->vfp.d[{index}], sizeof(V));"

    def store(var, index):
        return f" __builtin_memcpy(&c->vfp.d[{index}], &{var}, sizeof(V));"

    def shuffle(indices, second="b"):
        return "__builtin_shufflevector(a, " + second + ", " + ", ".join(map(str, indices)) + ")"

    prefix = f"{{ typedef uint{bits}_t V __attribute__((vector_size({count*8})));"
    if mn == "vext":
        if offset is None or not 0 <= offset < lanes:
            return None
        return (prefix + load("a", operands[1][0]) + load("b", operands[2][0]) +
                f" V result = {shuffle(range(offset, offset+lanes))};" + store("result", dst) + " }")
    if len(operands) == 2:
        src = operands[1][0]
        if mn == "vmvn" and not dt:
            return prefix + load("a",src) + " V result = ~a;" + store("result",dst) + " }"
        if mn in ("vabs","vneg") and dt.startswith("s"):
            # Modular negation preserves the most-negative bit pattern.
            body = prefix + load("a",src) + " V neg = (V){0} - a;"
            if mn == "vneg":
                return body + store("neg",dst) + " }"
            body += f" V mask = (V){{0}} - (a >> {int(bits)-1});"
            return body + " V result = (neg & mask) | (a & ~mask);" + store("result",dst) + " }"
        if dt != bits:
            return None
        if mn in ("vrev16", "vrev32", "vrev64"):
            group = int(mn[4:]) // int(bits)
            if group < 2:
                return None
            indices = [i ^ (group-1) for i in range(lanes)]
            return (prefix + load("a",src) + f" V result = {shuffle(indices,'a')};" +
                    store("result",dst) + " }")
        if dst == src or mn not in ("vzip", "vuzp", "vtrn"):
            return None
        # Snapshot both sources before writing either guest register.
        if mn == "vzip":
            order = [i//2 + (i%2)*lanes for i in range(2*lanes)]
        elif mn == "vuzp":
            order = [i for parity in range(2) for i in range(parity, 2*lanes, 2)]
        else:
            order = [i+base for parity in range(2) for i in range(parity, lanes, 2)
                     for base in (0, lanes)]
        return (prefix + load("a", dst) + load("b", src) +
                f" V lo = {shuffle(order[:lanes])}; V hi = {shuffle(order[lanes:])};" +
                store("lo", dst) + store("hi", src) + " }")

    if not select and mn not in _vita_compare and mn not in (
            "vtst", "vqadd", "vqsub", "vabd", "vaba", "vpadd", "vpmin", "vpmax"):
        return None
    signed = bool(dt) and dt.startswith("s")
    if signed:
        prefix += f" typedef int{bits}_t S __attribute__((vector_size({count*8})));"
    a, b = ("((S)a)", "((S)b)") if signed else ("a", "b")
    prefix += load("a", operands[1][0]) + load("b", operands[2][0])
    if select or mn == "vaba":
        prefix += load("old", dst)
    if select:
        expr = _vita_select[mn]
    elif mn in _vita_compare:
        expr = f"(V)({a} {_vita_compare[mn]} {b})"
    elif mn == "vtst":
        expr = "(V)((a & b) != (V){0})"
    elif mn in ("vqadd", "vqsub"):
        if dt[0] not in "su":
            return None
        op = "add" if mn == "vqadd" else "sub"
        expr = f"(V)__builtin_elementwise_{op}_sat({a}, {b})"
    elif mn in ("vabd", "vaba"):
        # Compare with the instruction's signedness. Unsigned subtraction
        # keeps INT_MIN versus INT_MAX defined for every element width.
        prefix += f" V mask = (V)({a} > {b});"
        expr = "((mask & (a - b)) | (~mask & (b - a)))"
        if mn == "vaba":
            expr = "old + " + expr
    else:
        if count != 1:
            return None
        prefix += (f" V even = {shuffle(range(0, 2*lanes, 2))};"
                   f" V odd = {shuffle(range(1, 2*lanes, 2))};")
        if mn == "vpadd":
            expr = "even + odd"
        else:
            op = ">" if mn == "vpmax" else "<"
            cast = "(S)" if signed else ""
            prefix += f" V mask = (V)({cast}even {op} {cast}odd);"
            expr = "(mask & even) | (~mask & odd)"
    return prefix + f" V result = {expr};" + store("result", dst) + " }"
