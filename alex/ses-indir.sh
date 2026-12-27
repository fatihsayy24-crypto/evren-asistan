#!/usr/bin/env bash
# Alex'in internetsiz sesi: sherpa-onnx (Apache-2.0) ve Supertonic 3 modeli (MIT). Özetler sabit, dosya değişirse derleme durur.
set -euo pipefail
cd "$(dirname "$0")"
B=https://github.com/k2-fsa/sherpa-onnx/releases/download
M=sherpa-onnx-supertonic-3-tts-int8-2026-05-11
T=$(mktemp -d)
curl -fsSL --retry 3 -o "$T/s.aar" "$B/v2.0.4/sherpa-onnx-2.0.4.aar"
curl -fsSL --retry 3 -o "$T/m.tar.bz2" "$B/tts-models/$M.tar.bz2"
(cd "$T" && sha256sum -c <<'S'
1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc  s.aar
82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427  m.tar.bz2
S
)
mkdir -p libs src/main/assets/ses
cp "$T/s.aar" libs/sherpa-onnx.aar
tar xjf "$T/m.tar.bz2" -C "$T"
cp "$T/$M"/*.onnx "$T/$M"/*.bin "$T/$M"/tts.json "$T/$M"/LICENSE src/main/assets/ses/
rm -rf "$T"
