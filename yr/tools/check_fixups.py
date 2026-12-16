# Checks every fixup's 'old' against its vendor source: it must match, and say
# how many times (a fixup replaces every occurrence).
import json
import re

fixups = json.load(open('yr/fixups.json'))['fixups']
texts = {}
for r in fixups:
    if 'old' not in r or 'append' in r:
        continue
    path = r['file']
    if path == '*':
        continue
    if path.startswith('hdr/'):
        path = 'vendor/ra2-decomp/include/' + path[4:]
    else:
        path = 'vendor/ra2-decomp/' + path
    if path not in texts:
        try:
            texts[path] = open(path, encoding='latin-1').read()
        except FileNotFoundError:
            print('skip      %s (not in vendor/ra2-decomp)' % r['file'])
            continue
    n = len(re.findall(r['old'] if r.get('regex') else re.escape(r['old']), texts[path]))
    flag = 'ok ' if n else 'MISSING'
    print('%s %2d  %s  %s' % (flag, n, r['file'], r['old'][:60].replace('\n', '\\n')))
