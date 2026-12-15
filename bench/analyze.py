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
    stats = list(STATS.finditer(log))
    # The warm-up's first windows and the run's last (cut by the stop) are dropped.
    keep = [m for m in stats if int(m.group(1)) >= 0]
    if warmup > 0:
        per_window = 5.0     # the log line is every five seconds
        keep = keep[int(warmup / per_window):]
    if len(keep) > 1:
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
    return {'windows': len(rows), 'summary': summary, 'zooms': zooms, 'mapchecks': checks, 'markers': markers}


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
    for z in result['zooms']:
        print('  zoom %.3f -> %.3f at %.0f,%.0f: anchor error %.2f,%.2f'
              % (z['from'], z['to'], z['ax'], z['ay'], z['error_x'], z['error_y']))
    for c in result['mapchecks']:
        print('  mapcheck %.3f: %d pixels, largest error %.2f, %d mismatched'
              % (c['zoom'], c['pixels'], c['largest_error'], c['mismatched']))
    for name, count in result['markers'].items():
        print('  marker %dx %s' % (count, name))
    return 0


if __name__ == '__main__':
    sys.exit(main())
