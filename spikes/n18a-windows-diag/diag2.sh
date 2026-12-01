#!/bin/bash
# N-18a Windows diagnosis 2 (D-193): ffmpeg's vibrato reads its 5 ms delay line before writing it (av_malloc_array, not
# zeroed). 10 runs each: vibrato on silence, then the same with a 10 ms lead + trim; the elder-strong chain old vs new.
set -u
FF=${FF:-ffmpeg}; PY=${PY:-python3}; D=${D:-diag2-out}
mkdir -p "$D"; cd "$D"
"$FF" -hide_banner -version | head -1
"$FF" -hide_banner -y -f lavfi -i anullsrc=r=24000:cl=mono -t 0.5 -c:a pcm_s16le silence.wav 2>/dev/null
"$FF" -hide_banner -y -f lavfi -i "aevalsrc='if(lt(mod(t,1),0.6),1.3*(0.25*sin(2*PI*180*t)+0.3*sin(4*PI*180*t)+0.12*sin(6*PI*180*t)+0.05*sin(8*PI*180*t)),0)':s=24000:d=4" -c:a pcm_s16le take.wav 2>/dev/null
cat > nz.py <<'PY'
import sys, wave, array
w = wave.open(sys.argv[1]); r = w.getframerate(); a = array.array('h'); a.frombytes(w.readframes(w.getnframes()))
nz = [i for i in range(len(a)) if a[i] != 0]
print("n=%d nonzero=%d last_nonzero=%s max=%.4f" % (len(a), len(nz), ("%d" % nz[-1]) if nz else "-", max(abs(x) for x in a) / 32768))
PY
OLD_V="aresample=48000,vibrato=f=5:d=0.06"
NEW_V="aresample=48000,adelay=10:all=1,vibrato=f=5:d=0.06,atrim=start_sample=480,asetpts=PTS-STARTPTS"
PRE="aresample=48000,asetrate=42720,aresample=48000,atempo=0.9551,highpass=f=90,volume=-1.5dB,equalizer=f=200:t=q:w=1:g=3,lowpass=f=5000"
LIM="alimiter=limit=0.7943:level=0:latency=1"
OLD_S="$PRE,vibrato=f=5:d=0.06,$LIM"
NEW_S="$PRE,adelay=10:all=1,vibrato=f=5:d=0.06,atrim=start_sample=480,asetpts=PTS-STARTPTS,$LIM"
for label in OLD_V NEW_V; do
  for i in $(seq 1 10); do
    "$FF" -hide_banner -y -nostdin -i silence.wav -vn -af "${!label}" -ac 1 -c:a pcm_s16le -f wav o.wav 2>/dev/null
    echo "$label run $i: $("$PY" nz.py o.wav)"
  done
done
for label in OLD_S NEW_S; do
  for i in $(seq 1 10); do
    "$FF" -hide_banner -y -nostdin -i take.wav -vn -af "${!label}" -ac 1 -c:a pcm_s16le -f wav o.wav 2>/dev/null
    echo "$label run $i: $("$FF" -hide_banner -i o.wav -af loudnorm=print_format=summary -f null - 2>&1 | grep -E 'Input (Integrated|True)' | tr -s ' ' | tr '\n' ' ') $("$PY" nz.py o.wav | cut -d' ' -f1)"
  done
done
