# Embedded after REGISTER_PASS in the packaged generator.
_vita_call = _vita_re.compile(
    r"\tc->r\[14\] = (0x[0-9a-f]+u); fn_([0-9a-f]{8})\(c\); "
    r"if \(__builtin_expect\(c->stop != 0, 0\)\) return;")
_vita_decrement = _vita_re.compile(
    r"\t(c->r\[(?:[0-9]|1[0-2])\]) = SUBC\(c, \1, 0x1u, 1, 1\);")


def vita_assignment(insn):
    dst, sep, rhs = insn.strip().partition(" = ")
    if not sep or not _vita_gpr.fullmatch(dst) or not rhs.endswith(";"):
        return None
    rhs = rhs[:-1]
    if _vita_expr.fullmatch(_vita_gpr.sub("0", rhs)):
        return dst, _vita_gpr.findall(rhs), rhs


def vita_leaf_index(fns):
    # Keep the normal streaming build for large functions. Reuse each small
    # decode exactly once, including unsupported-instruction diagnostics.
    small, leaves = {}, {}
    for f in fns:
        if len(small) >= 2048:
            break
        if f.shared_body or f.aliases or not 2 <= len(f.iaddrs) <= 5:
            continue
        body = small[f.entry] = f.build()
        if (len(body) != 4 + 3 * len(f.iaddrs)
                or body[-3:] != ["\treturn;", "\treturn;", "}"]
                or not body[-5].endswith(": /* bx lr */")):
            continue
        ops = []
        for i in range(2, len(body) - 5, 3):
            op = vita_assignment(body[i + 2])
            if (not op or op[0] in ("c->r[13]", "c->r[14]")
                    or not body[i].startswith("L_") or not body[i+1].startswith("\tTR(")):
                break
            ops.append(op)
        else:
            leaves[f"{f.entry:08x}"] = ops
    return small, leaves


def vita_link(insn, leaves):
    call = _vita_call.fullmatch(insn)
    if call and call[2] in leaves:
        # BL writes LR before the first callee operand is read.
        return [("c->r[14]", [], call[1]), *leaves[call[2]]]


def vita_countdown(lines, pos, end, targets, local, dirty, statements):
    # Only a single-entry arithmetic body followed by SUBS and BNE. No
    # observable intermediate flags, calls, hooks or guest memory accesses.
    tail = lines[end:end+8]
    head = lines[pos].partition(":")[0]
    if (len(tail) != 8 or tail[5:] != ["\tif (COND(c, 2)) {", "\tgoto " + head + ";", "\t}"]
            or any(not tail[i].startswith("L_") or tail[i].partition(":")[0] in targets
                   or not tail[i+1].startswith("\tTR(") for i in (0, 3))):
        return None
    dec = _vita_decrement.fullmatch(tail[2])
    if not dec or dec[1] in dirty:
        return None
    counter = local.setdefault(dec[1], "vr" + dec[1][5:-1])
    out = ["#if defined(RECOMP_TRACE) || defined(RECOMP_VERIFY)", *lines[pos:end+8],
           "#else", lines[pos], "\t{"]
    out.extend(f"\tuint32_t {var} = {reg};" for reg, var in local.items())
    out.append("\tdo {")
    for dst, _, rhs in statements:
        expr = _vita_gpr.sub(lambda m: local[m[0]], rhs)
        out.append(f"\t\t{local[dst]} = {expr};")
    # Unsigned decrement preserves the 2^32 iterations of a zero initial
    # count. On the only exit, the flag-setting subtraction was 1 - 1.
    out.append(f"\t}} while (__builtin_expect(--{counter} != 0, 1));")
    out.extend(f"\t{reg} = {local[reg]};" for reg in local if reg in dirty)
    out.extend([f"\t{dec[1]} = SUBC(c, 1u, 1u, 1, 1);", "\t}", "#endif"])
    return out
