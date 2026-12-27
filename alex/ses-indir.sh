#!/usr/bin/env bash
# Alex'in internetsiz sesi. Özetler sabit, dosya değişirse derleme durur.
#   Motor: sherpa-onnx 1.13.8 (Apache-2.0), içinde espeak-ng (GPL-3.0-or-later)
#   Sesler: Piper tr_TR fettah ve fahrettin (veri kümesi CC0)
set -euo pipefail
cd "$(dirname "$0")"
B=https://github.com/k2-fsa/sherpa-onnx/releases/download
T=$(mktemp -d)
curl -fsSL --retry 3 -o "$T/s.aar" "$B/v1.13.8/sherpa-onnx-1.13.8.aar"
for v in fettah fahrettin; do curl -fsSL --retry 3 -o "$T/$v.tar.bz2" "$B/tts-models/vits-piper-tr_TR-$v-medium.tar.bz2"; done
(cd "$T" && sha256sum -c <<'S'
633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96  s.aar
314a9910616fb17be882c77f0bcf76796a1914d4d606f3c984f9094cb9abf1e5  fettah.tar.bz2
2ee3c18b5dc0a5faf913f995b027163befa6e7a6ad2f5c6b8a2e99fe1aad8b6d  fahrettin.tar.bz2
S
)
A=src/main/assets/ses
rm -rf "$A"; mkdir -p libs "$A/okunus/lang/trk"
cp "$T/s.aar" libs/sherpa-onnx.aar
for v in fettah fahrettin; do
  tar xjf "$T/$v.tar.bz2" -C "$T"
  cp "$T/vits-piper-tr_TR-$v-medium/tr_TR-$v-medium.onnx" "$A/$v.onnx"
  cp "$T/vits-piper-tr_TR-$v-medium/tokens.txt" "$A/$v.txt"
done
E="$T/vits-piper-tr_TR-fettah-medium/espeak-ng-data"
cp "$E"/{phondata,phonindex,phontab,intonations,tr_dict} "$A/okunus/"
cp "$E/lang/trk/tr" "$A/okunus/lang/trk/tr"
rm -rf "$T"
