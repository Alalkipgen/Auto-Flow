#!/bin/bash
# N-18a Windows diagnosis (D-193): where the elder-strong take's peak comes from. Prints per-stage md5, peaks, loudnorm.
set -u
FF=${FF:-ffmpeg}
PY=${PY:-python3}
D=${D:-diag-out}
mkdir -p "$D"; cd "$D"
"$FF" -hide_banner -version | head -1
"$FF" -hide_banner -y -f lavfi -i "aevalsrc='if(lt(mod(t,1),0.6),1.3*(0.25*sin(2*PI*180*t)+0.3*sin(4*PI*180*t)+0.12*sin(6*PI*180*t)+0.05*sin(8*PI*180*t)),0)':s=24000:d=4" -c:a pcm_s16le take.wav 2>/dev/null
cat > stats.py <<'PY'
import sys, wave, array, hashlib
f = sys.argv[1]; w = wave.open(f); n = w.getnframes(); r = w.getframerate(); raw = w.readframes(n)
a = array.array('h'); a.frombytes(raw)
m = max(range(len(a)), key=lambda i: abs(a[i]))
over = [i for i in range(len(a)) if abs(a[i]) > 26028]  # 0.7943 * 32768 = 26028
first = ("%.4f" % (over[0] / r)) if over else "-"
print("%s md5=%s rate=%d n=%d max=%.4f at %.4fs over=%d first_over=%s" % (sys.argv[2], hashlib.md5(raw).hexdigest()[:10], r, n, abs(a[m]) / 32768, m / r, len(over), first))
if over:
    print("   over samples (s, value):", [("%.4f" % (i / r), round(a[i] / 32768, 4)) for i in over[:12]])
PY
S=(aresample=48000 asetrate=42720 aresample=48000 atempo=0.9551 highpass=f=90 volume=-1.5dB "equalizer=f=200:t=q:w=1:g=3" lowpass=f=5000 vibrato=f=5:d=0.06 "alimiter=limit=0.7943:level=0:latency=1")
run() { # $1 label, $2 filter
  "$FF" -hide_banner -y -nostdin -i take.wav -vn -af "$2" -ac 1 -c:a pcm_s16le -f wav "$1.wav" 2>/dev/null || echo "$1: ffmpeg failed"
  "$PY" stats.py "$1.wav" "$1"
  echo "   $("$FF" -hide_banner -i "$1.wav" -af loudnorm=print_format=summary -f null - 2>&1 | grep -E 'Input (Integrated|True)' | tr -s ' ' | tr '\n' ' ')"
}
"$PY" stats.py take.wav take
chain=""
for i in "${!S[@]}"; do chain="${chain:+$chain,}${S[$i]}"; run "s$i" "$chain"; done
run full-again "$chain"
run no-latency "aresample=48000,asetrate=42720,aresample=48000,atempo=0.9551,highpass=f=90,volume=-1.5dB,equalizer=f=200:t=q:w=1:g=3,lowpass=f=5000,vibrato=f=5:d=0.06,alimiter=limit=0.7943:level=0"
run no-vibrato "aresample=48000,asetrate=42720,aresample=48000,atempo=0.9551,highpass=f=90,volume=-1.5dB,equalizer=f=200:t=q:w=1:g=3,lowpass=f=5000,alimiter=limit=0.7943:level=0:latency=1"
run light "aresample=48000,asetrate=45120,aresample=48000,atempo=0.9787,highpass=f=90,volume=-1dB,equalizer=f=200:t=q:w=1:g=2,lowpass=f=7000,alimiter=limit=0.7943:level=0:latency=1"
run limiter-only "aresample=48000,alimiter=limit=0.7943:level=0:latency=1"
"$FF" -hide_banner -h filter=alimiter 2>&1 | sed -n '1,40p'
"$FF" -hide_banner -h filter=vibrato 2>&1 | sed -n '1,12p'
