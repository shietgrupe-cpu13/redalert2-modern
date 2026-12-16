#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Map every Phobos hook site onto this port's reconstructed engine, and report the
progress across the whole Phobos surface.

Inputs (all local, read-only):
  .reference/Phobos            the Phobos checkout (hook macros in its sources)
  vendor/ra2-decomp/data/manifest.csv   gamemd address, size, symbol, source file
  yr/data/globals.tsv          the YR globals by name and address
  phobos/hook-status.json      the per-hook implementation state (kept by us)

Output:
  PHOBOS-HOOK-STATUS.md        the metrics summary and the full hook table

The pipeline is reusable: rerun it after any Phobos update or any new status entry.
"""
import argparse
import bisect
import json
import os
import re
import subprocess
import sys

# Matched on the whole file text (a macro may span lines), after '//' comments are
# stripped: a commented-out hook is not a hook.
HOOK = re.compile(r'DEFINE_HOOK(?:_AGAIN)?\s*\(\s*(0x[0-9A-Fa-f]+)\s*,\s*([A-Za-z0-9_]+)\s*,', re.S)
JUMP = re.compile(r'DEFINE_JUMP\s*\(\s*[A-Z]+\s*,\s*(0x[0-9A-Fa-f]+)', re.S)
PATCH = re.compile(r'DEFINE_PATCH(?:_TYPED)?\s*\(\s*(0x[0-9A-Fa-f]+)', re.S)
FUNC_JUMP = re.compile(r'DEFINE_FUNCTION_JUMP\s*\(\s*[A-Z]+\s*,\s*(0x[0-9A-Fa-f]+)', re.S)
NAKED = re.compile(r'DEFINE_NAKED_HOOK\s*\(\s*(0x[0-9A-Fa-f]+)', re.S)
DYNAMIC = re.compile(r'DEFINE_DYNAMIC_(?:PATCH|JUMP)\s*\(\s*(0x[0-9A-Fa-f]+)', re.S)
# The runtime patches: applied at load or scenario start (Patch::Apply_RAW(0x...)).
APPLY = re.compile(r'Patch::Apply_(?:RAW|LJMP|CALL6?|VTABLE|OFFSET)\s*\(\s*(0x[0-9A-Fa-f]+)', re.S)
SOURCE = ('.cpp', '.h', '.hpp', '.cxx', '.c')

# The status sidecar's states, in the order a hook passes through them.
STATUSES = ('discovered', 'mapped', 'manual', 'implemented', 'integrated', 'validated', 'unsupported')


def load_manifest(path):
    """The gamemd functions: a list sorted by address of (start, end, symbol, source)."""
    functions = []
    with open(path, newline='', encoding='utf-8', errors='replace') as f:
        for row in f:
            parts = row.rstrip('\n').split(',')
            if len(parts) < 4 or not parts[0].startswith('0x'):
                continue
            start = int(parts[0], 16)
            size = int(parts[1])
            functions.append((start, start + size, parts[2], parts[3]))
    functions.sort()
    return functions


def load_globals(path):
    """The YR globals: address -> name (the data a hook may touch instead of code)."""
    globals_by_address = {}
    if not os.path.exists(path):
        return globals_by_address
    with open(path, encoding='utf-8', errors='replace') as f:
        for line in f:
            if not line or line.startswith('#'):
                continue
            parts = line.rstrip('\n').split('\t')
            if len(parts) >= 2 and parts[1].lower().startswith('0x'):
                globals_by_address[int(parts[1], 16)] = parts[0]
    return globals_by_address


def containing(functions, starts, address):
    """The function holding the address, or None."""
    i = bisect.bisect_right(starts, address) - 1
    if i < 0:
        return None
    start, end, symbol, source = functions[i]
    return functions[i] if start <= address < end else None


def scan(phobos_root):
    """Every hook site: address, kind, name, file, line."""
    sites = []
    for folder, folders, files in os.walk(phobos_root):
        # Only Phobos's own code: the dot folders are tooling (.git, .agents' Ares hook
        # lists, .github), not its hook sites.
        folders[:] = [d for d in folders if not d.startswith('.')]
        if os.path.basename(folder).startswith('.'):
            continue
        for name in files:
            if not name.endswith(SOURCE):
                continue
            path = os.path.join(folder, name)
            try:
                with open(path, encoding='utf-8', errors='replace') as f:
                    text = f.read()
            except OSError:
                continue
            # '//' comments out: a commented hook is not a hook (the block comments are left).
            lines = [line.split('//')[0] for line in text.split('\n')]
            text = '\n'.join(lines)
            def line_of(offset):
                return text.count('\n', 0, offset) + 1
            for pattern, kind, named in ((HOOK, 'hook', True), (JUMP, 'jump', False), (PATCH, 'patch', False),
                                         (FUNC_JUMP, 'function_jump', False), (NAKED, 'naked_hook', False),
                                         (DYNAMIC, 'dynamic', False), (APPLY, 'apply', False)):
                for match in pattern.finditer(text):
                    sites.append((int(match.group(1), 16), kind, match.group(2) if named else '', path, line_of(match.start())))
    sites.sort(key=lambda s: (s[0], s[3], s[4]))
    return sites


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--phobos', default=os.path.join('.reference', 'Phobos'))
    ap.add_argument('--manifest', default=os.path.join('vendor', 'ra2-decomp', 'data', 'manifest.csv'))
    ap.add_argument('--globals', default=os.path.join('yr', 'data', 'globals.tsv'))
    ap.add_argument('--status', default=os.path.join('phobos', 'hook-status.json'))
    ap.add_argument('--out', default='PHOBOS-HOOK-STATUS.md')
    a = ap.parse_args()
    if not os.path.isdir(a.phobos):
        print('no Phobos checkout at %s' % a.phobos, file=sys.stderr)
        return 1
    functions = load_manifest(a.manifest)
    starts = [f[0] for f in functions]
    globals_by_address = load_globals(a.globals)
    sites = scan(a.phobos)
    status = {}
    if os.path.exists(a.status):
        with open(a.status, encoding='utf-8') as f:
            status = json.load(f)
    entries = status.get('hooks', {})

    rows = []
    for address, kind, name, path, line in sites:
        function = containing(functions, starts, address)
        data_name = globals_by_address.get(address)
        check = '-'
        if function:
            start, end, symbol, source = function
            mapped = 'function'
            detail = source
            offset = address - start
            # An address in a function is not yet the right integration point: the
            # hook's own name should agree with the function it landed in.
            token = name.split('_')[0] if name else ''
            if token:
                check = 'agree' if token.lower() in symbol.lower() else 'differ'
        elif data_name:
            mapped = 'data'
            detail = 'global %s' % data_name
            offset = 0
        else:
            mapped = 'manual'
            # The function just before and after: what the address sits between.
            i = bisect.bisect_right(starts, address) - 1
            below = functions[i] if i >= 0 else None
            above = functions[i + 1] if i + 1 < len(functions) else None
            gap_lo = address - below[0] if below else -1
            gap_hi = above[0] - address if above else -1
            detail = 'between %s+%d and %s-%d' % (
                below[2] if below else '?', gap_lo, above[2] if above else '?', gap_hi)
            offset = 0
        key = '0x%08X' % address
        state = entries.get(key, {})
        if state.get('note'):
            detail = state['note']   # what we established about it (e.g. an IDA finding)
        rows.append({
            'address': key, 'kind': kind, 'name': name, 'file': os.path.relpath(path, a.phobos).replace('\\', '/'),
            'line': line, 'mapped': mapped, 'detail': detail, 'offset': offset, 'check': check,
            'status': state.get('status', 'mapped' if mapped != 'manual' else 'manual'),
            'blocker': state.get('blocker', ''),
        })

    metrics = {}
    for state in STATUSES:
        metrics[state] = sum(1 for r in rows if r['status'] == state)
    metrics['total'] = len(rows)
    metrics['addresses'] = len({r['address'] for r in rows})
    metrics['mapped_by_tool'] = sum(1 for r in rows if r['mapped'] != 'manual')
    metrics['unresolved_by_tool'] = sum(1 for r in rows if r['mapped'] == 'manual')

    # The independent check of the automated mappings: the hook's own name against
    # the function (or global) it resolved to.
    agrees = sum(1 for r in rows if r['check'] == 'agree')
    differs = sum(1 for r in rows if r['check'] == 'differ')
    # Feature groups: the hook name's leading token (TechnoClass, BuildingClass...).
    groups = {}
    for r in rows:
        token = r['name'].split('_')[0] if r['name'] else r['kind']
        g = groups.setdefault(token, {'total': 0, 'mapped': 0, 'manual': 0})
        g['total'] += 1
        g['mapped' if r['mapped'] != 'manual' else 'manual'] += 1
    revision = status.get('phobos_revision', '')
    try:
        # The checkout's HEAD is the authoritative pin; the sidecar records it too.
        revision = subprocess.run(['git', '-C', a.phobos, 'rev-parse', 'HEAD'], capture_output=True,
                                  text=True, check=True).stdout.strip()
    except Exception:
        pass
    if not revision:
        print('error: the Phobos revision is unknown (no checkout HEAD, no phobos_revision in the sidecar)',
              file=sys.stderr)
        return 1

    with open(a.out, 'w', encoding='utf-8', newline='\n') as f:
        f.write('# Phobos hook status\n\n')
        f.write('Generated by `tools/phobos_map.py` - rerun it, never edit by hand.\n\n')
        f.write('Phobos revision: `%s`\n\n' % revision)
        f.write('| metric | hooks |\n|---|---:|\n')
        for label in ('total', 'addresses', 'mapped_by_tool', 'unresolved_by_tool') + STATUSES:
            f.write('| %s | %d |\n' % (label, metrics[label]))
        f.write('| name agrees with the mapped symbol | %d |\n' % agrees)
        f.write('| name differs (needs a look) | %d |\n' % differs)
        f.write('\nBlocked: %d (see the blocker column)\n\n' % sum(1 for r in rows if r['blocker']))
        f.write('## Feature groups\n\n')
        f.write('| group | hooks | mapped | manual |\n|---|---:|---:|---:|\n')
        for token, g in sorted(groups.items(), key=lambda kv: -kv[1]['total']):
            f.write('| %s | %d | %d | %d |\n' % (token, g['total'], g['mapped'], g['manual']))
        f.write('\n## Hooks\n\n')
        f.write('| address | kind | name | phobos file:line | mapped to | offset | check | status | blocker |\n')
        f.write('|---|---|---|---|---|---:|---|---|---|\n')
        for r in rows:
            f.write('| %s | %s | %s | %s:%d | %s | %d | %s | %s | %s |\n' % (
                r['address'], r['kind'], r['name'], r['file'], r['line'],
                r['detail'] or '-', r['offset'], r['check'], r['status'], r['blocker']))
    for label in ('total', 'mapped_by_tool', 'unresolved_by_tool', 'implemented', 'integrated', 'validated', 'unsupported'):
        print('%-16s %d' % (label, metrics[label]))
    print('%-16s %d' % ('name_agrees', agrees))
    print('%-16s %d' % ('name_differs', differs))
    print('written: %s' % a.out)
    return 0


if __name__ == '__main__':
    sys.exit(main())


