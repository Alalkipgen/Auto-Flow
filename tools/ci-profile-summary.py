#!/usr/bin/env python3
"""Show the slowest tasks of the newest Gradle --profile report as an annotation and in the step summary."""
import html
import os
import re
from pathlib import Path

reports = sorted(Path('build/reports/profile').glob('profile-*.html'), key=lambda p: p.stat().st_mtime)
if not reports:
    print('::warning::No Gradle profile report found; no task times are claimed')
    raise SystemExit(0)

section = reports[-1].read_text(encoding='utf-8').split('<h2>Task Execution</h2>', 1)[-1]
rows = re.findall(r'<td class="indentPath">([^<]+)</td>\s*<td class="numeric">([^<]+)</td>\s*<td>([^<]*)</td>', section)


def seconds(text):
    units = {'h': 3600, 'm': 60, 's': 1}
    return sum(float(amount) * units[unit] for amount, unit in re.findall(r'([\d.]+)([hms])', text))


def clock(value):
    minutes, secs = divmod(int(round(value)), 60)
    return f'{minutes}m {secs:02d}s' if minutes else f'{secs}s'


slowest = sorted(((seconds(d), html.unescape(path), result) for path, d, result in rows), reverse=True)[:15]
lines = [f"{clock(s)}  {path}" + (f"  ({result})" if result else '') for s, path, result in slowest]
print('::notice title=Slowest Gradle tasks::' + '%0A'.join(line.replace('%', '%25') for line in lines))
if os.getenv('GITHUB_STEP_SUMMARY'):
    with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as out:
        out.write('| Gradle task | Time | Result |\n| --- | ---: | --- |\n')
        out.writelines(f'| `{path}` | {clock(s)} | {result} |\n' for s, path, result in slowest)
