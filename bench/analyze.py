#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Summarize one benchmark run's log (bench/run.ps1 writes it): the periodic
"stats:" lines, the zoom lines with their anchor error, mapcheck round trips and
the touch/rail/overlay markers. Output: a JSON summary and a one-line table row.

  analyze.py --log run.log [--warmup 30] [--scene skirmish-idle] [--json out.json]
"""
import argparse
import json
import re
import statistics
import sys

STATS = re.compile(
    r'^stats: fps (\d+), logic (\d+)/s, frame p50 ([\d.]+) p95 ([\d.]+) p99 ([\d.]+) worst ([\d.]+) ms, '
    r'1% low (\d+), in avg ([\d.]+) p95 ([\d.]+), game avg ([\d.]+) p95 ([\d.]+), present avg ([\d.]+) p95 ([\d.]+) ms, '
    r'rss (\d+) MB', re.M)
ZOOM = re.compile(r'^zoom: ([\d.]+) -> ([\d.]+) at (-?[\d.]+),(-?[\d.]+): .*anchor error (-?[\d.]+),(-?[\d.]+)$', re.M)
MAPCHECK = re.compile(r'^host: mapcheck at map zoom ([\d.]+): (\d+) pixels, largest error ([\d.]+), (\d+) come back as another', re.M)
MARKERS = ('touch: two-finger tap: right click', 'host: performance stats on', 'host: performance stats off',
           'host: rail ', 'touch: pinch')


def summarize(log, warmup):
    # The bench markers bound the measured window (host.cpp); without them the first
    # warm-up seconds are dropped instead.
    start = log.find('bench: STARTED')
    done = log.find('bench: DONE')
    body = log[start:done] if start >= 0 and done > start else log
    stats = list(STATS.finditer(body))
    keep = stats
    if start < 0 and warmup > 0:
        per_window = 5.0     # the log line is every five seconds
        keep = keep[int(warmup / per_window):]
    if start < 0 and len(keep) > 1:
        keep = keep[:-1]
    fields = ['fps', 'logic', 'p50', 'p95', 'p99', 'worst', 'low1', 'in_avg', 'in_p95',
              'game_avg', 'game_p95', 'present_avg', 'present_p95', 'rss']
    rows = [{f: float(m.group(i + 1)) for i, f in enumerate(fields)} for m in keep]
    summary = {}
    for f in fields:
        values = [r[f] for r in rows]
        if values:
            summary[f] = {'median': statistics.median(values), 'min': min(values), 'max': max(values)}
    zooms = [{'from': float(m.group(1)), 'to': float(m.group(2)), 'ax': float(m.group(3)), 'ay': float(m.group(4)),
              'error_x': float(m.group(5)), 'error_y': float(m.group(6))} for m in ZOOM.finditer(log)]
    checks = [{'zoom': float(m.group(1)), 'pixels': int(m.group(2)), 'largest_error': float(m.group(3)),
               'mismatched': int(m.group(4))} for m in MAPCHECK.finditer(log)]
    markers = {name: log.count(name) for name in MARKERS if name in log}
    # Spawn receipts: the successes ("harness-spawn <type> h<n> @x,y"), the failures
    # ("harness-spawn: no room" / "no type"), and the last harness state's unit count.
    spawns_ok = len(re.findall(r'^harness-spawn \S+ h\d+ @', log, re.M))
    spawns_no_room = log.count('harness-spawn: no room')
    spawns_no_type = log.count('harness-spawn: no type')
    states = re.findall(r'^harness-state \d+ selected (\d+);(.*)$', log, re.M)
    units_last = None
    if states:
        units_last = len(states[-1][1].split())   # the "TYPE:mH@x,y" tokens after the ';'
    return {'windows': len(rows), 'summary': summary, 'zooms': zooms, 'mapchecks': checks, 'markers': markers,
            'spawns': {'ok': spawns_ok, 'no_room': spawns_no_room, 'no_type': spawns_no_type},
            'units_last': units_last}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--log', required=True)
    ap.add_argument('--warmup', type=float, default=0)
    ap.add_argument('--scene', default='?')
    ap.add_argument('--json')
    a = ap.parse_args()
    with open(a.log, encoding='utf-8', errors='replace') as f:
        log = f.read()
    result = summarize(log, a.warmup)
    if result['windows'] == 0:
        print('no stats windows in %s' % a.log, file=sys.stderr)
        return 1
    s = result['summary']
    if a.json:
        result['scene'] = a.scene
        with open(a.json, 'w') as f:
            json.dump(result, f, indent=1)
    print('%-16s fps %6.1f logic %6.1f p95 %6.1f 1%%low %6.1f rss %6.0f MB | %d windows'
          % (a.scene, s['fps']['median'], s['logic']['median'], s['p95']['median'], s['low1']['median'],
             s['rss']['median'], result['windows']))
    # The stage table, the longest stage first (wall time; the port has no parallel bands here).
    stages = [('game', s['game_avg']['median'], s['game_p95']['median']),
              ('present', s['present_avg']['median'], s['present_p95']['median']),
              ('input', s['in_avg']['median'], s['in_p95']['median'])]
    print('  stage      avg ms   p95 ms')
    for name, avg, p95 in sorted(stages, key=lambda st: st[1], reverse=True):
        print('  %-8s %7.2f  %6.2f' % (name, avg, p95))
    for z in result['zooms']:
        print('  zoom %.3f -> %.3f at %.0f,%.0f: anchor error %.2f,%.2f'
              % (z['from'], z['to'], z['ax'], z['ay'], z['error_x'], z['error_y']))
    for c in result['mapchecks']:
        print('  mapcheck %.3f: %d pixels, largest error %.2f, %d mismatched'
              % (c['zoom'], c['pixels'], c['largest_error'], c['mismatched']))
    for name, count in result['markers'].items():
        print('  marker %dx %s' % (count, name))
    sp = result['spawns']
    if sp['ok'] or sp['no_room'] or sp['no_type']:
        print('  spawns: %d ok, %d no room, %d no type; units at the last state: %s'
              % (sp['ok'], sp['no_room'], sp['no_type'], result['units_last']))
    return 0


if __name__ == '__main__':
    sys.exit(main())
