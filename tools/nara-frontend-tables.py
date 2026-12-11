#!/usr/bin/env python3
"""Write NaraTables.kt: the tables of Nara Mini v1's published frontend (Apache-2.0), taken from its own Python objects.

Usage: tools/nara-frontend-tables.py <nara-mini-v1 folder> <out NaraTables.kt>
The folder is the model repository at the pinned revision (frontend/ with g2p_my.py, my_numbers.py, nara_names.py,
char_map.py and the two .tsv files). Non-ASCII characters are written as \\u escapes, so combining marks stay visible.
"""
import sys
from pathlib import Path

root = Path(sys.argv[1]).resolve()
sys.path.insert(0, str(root))
from frontend import g2p_my, my_numbers, nara_names, char_map  # noqa: E402


def lit(s):
    out = []
    for c in s:
        o = ord(c)
        if c == '\\': out.append('\\\\')
        elif c == '"': out.append('\\"')
        elif c == '$': out.append('\\$')
        elif c == '\t': out.append('\\t')
        elif c == '\n': out.append('\\n')
        elif 32 <= o < 127: out.append(c)
        else: out.append('\\u%04X' % o)
    return '"' + ''.join(out) + '"'


def smap(d):
    return 'mapOf(\n' + ''.join(f'        {lit(k)} to {lit(v)},\n' for k, v in d.items()) + '    )'


def sset(s):
    return 'setOf(' + ', '.join(lit(x) for x in s) + ')'


def tsv(name):
    text = (root / 'frontend' / name).read_text(encoding='utf-8')
    return 'listOf(\n' + ''.join(f'        {lit(line)},\n' for line in text.splitlines()) + '    )'


v = g2p_my
rc = ''.join(f'        Pair({lit(a)}, {lit(b)}) to {lit(r)},\n' for (a, b), r in v.RHYME_CLOSED.items())
vv = ''.join(f'        {lit(k)} to Pair({lit(a)}, {lit(t)}),\n' for k, (a, t) in v.V.items())
ind = ''.join(f'        {lit(k)} to listOf({", ".join(lit(x) for x in t)}),\n' for k, t in v.INDEP_SYL.items())
rs = ''.join(f'        {lit(k)} to listOf({", ".join(lit(x) for x in t)}),\n' for k, t in char_map.RHYME_SPLIT.items())
places = ''.join(f'        {k} to {lit(u)},\n' for k, u in my_numbers.PLACES.items())

out = f'''package io.github.alalkipgen.autoflow.core.voice.nara

// Written by tools/nara-frontend-tables.py from Nara Mini v1's published frontend (Apache-2.0, YeeNyunn/nara-mini-v1
// revision 3bb67349): do not edit by hand.

internal object NaraTables {{
    val INDEP_TO_A: List<Pair<String, String>> = listOf({", ".join(f"Pair({lit(a)}, {lit(b)})" for a, b in v.INDEP_TO_A)})
    val ONSET: Map<String, String> = {smap(v.ONSET)}
    val VELAR_PAL: Map<String, String> = {smap(v.VELAR_PAL)}
    val ASPIRATE: Map<String, String> = {smap(v.ASPIRATE)}
    val INDEP_SYL: Map<String, List<String>> = mapOf(
{ind}    )
    val V: Map<String, Pair<String, String>> = mapOf(
{vv}    )
    const val F_K = {lit(v.F_K)}
    const val F_S = {lit(v.F_S)}
    const val F_T = {lit(v.F_T)}
    const val F_N = {lit(v.F_N)}
    const val F_NG = {lit(v.F_NG)}
    const val F_NY = {lit(v.F_NY)}
    val RHYME_CLOSED: Map<Pair<String, String>, String> = mapOf(
{rc}    )
    val PUNCT: Map<String, String> = {smap(v.PUNCT)}
    val VOICE_MAP: Map<String, String> = {smap(v.VOICE_MAP)}
    val CLASSIFIERS: Set<String> = {sset(sorted(v.CLASSIFIERS))}
    val TONES: Set<String> = {sset(sorted(v._TONES))}

    val CHAR: Map<String, String> = {smap(char_map.CHAR)}
    val RHYME_SPLIT: Map<String, List<String>> = mapOf(
{rs}    )

    val DIGITS: List<String> = listOf({", ".join(lit(d) for d in my_numbers.DIGITS)})
    val PLACES: Map<Int, String> = mapOf(
{places}    )
    val CREAKY: Map<String, String> = {smap(my_numbers.CREAKY)}

    val NAME_MAP: Map<String, String> = {smap(nara_names.NAME_MAP)}
    val AMBIG: Set<String> = {sset(sorted(nara_names.AMBIG))}

    /** frontend/lexicon_exceptions.tsv, line by line. */
    val LEXICON_TSV: List<String> = {tsv('lexicon_exceptions.tsv')}

    /** frontend/mined_rules.tsv, line by line. */
    val MINED_TSV: List<String> = {tsv('mined_rules.tsv')}
}}
'''
Path(sys.argv[2]).write_text(out, encoding='utf-8')
print(f'wrote {sys.argv[2]}: {len(out)} characters')
