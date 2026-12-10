#!/usr/bin/env bash
# Install Piper (a small offline text-to-speech program) and one male English voice, plus lame (MP3 encoder), so the mock interviewer
# can speak with the same voice for every learner. Nothing is sent to an outside service and no audio is stored: the backend makes each
# line in memory and returns it. Safe to re-run.
#   sudo bash piper.sh
# It also adds the three INTERVIEW_VOICE_* lines to /opt/codeway/codeway.env and restarts the backend. Remove them to go back to the
# browser's own voice. The Piper version is pinned and the voice file is checked against a SHA-256 sum (bump them deliberately).
set -euo pipefail
PIPER_PKG="${PIPER_PACKAGE:-piper-tts==1.9.0}"           # the pip package (bundles its own speech data); the standalone 2023 build crashes on Ubuntu 24.04
VOICE="en_US-ryan-medium"                                  # a male US English voice, ~60 MB
ONNX_SUM=33b53106e049f68a51f014e4fa10bf5a04e0f7d6668692dc05228cc4554c1d71
JSON_SUM=d29061675e660113d51f81650e922134d94cab750271f9ce2bcb05121f925a60
HF="https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_US/ryan/medium"

echo "==> lame (MP3 encoder: a tenth of the bandwidth of raw sound) and python venv"
apt-get install -y -qq lame python3-venv >/dev/null

echo "==> Piper ($PIPER_PKG)"
mkdir -p /opt/piper/voices
rm -rf /opt/piper/venv && python3 -m venv /opt/piper/venv
/opt/piper/venv/bin/pip install -q "$PIPER_PKG"
PIPER=/opt/piper/venv/bin/piper

echo "==> Voice $VOICE"
curl -fsSL -o "/opt/piper/voices/$VOICE.onnx" "$HF/$VOICE.onnx"
curl -fsSL -o "/opt/piper/voices/$VOICE.onnx.json" "$HF/$VOICE.onnx.json"
echo "$ONNX_SUM  /opt/piper/voices/$VOICE.onnx" | sha256sum -c -
echo "$JSON_SUM  /opt/piper/voices/$VOICE.onnx.json" | sha256sum -c -
chmod -R a+rX /opt/piper

echo "==> Test: one sentence"
LAME=$(command -v lame)
echo "Hi, I am Sam. Walk me through your plan." | $PIPER --model "/opt/piper/voices/$VOICE.onnx" --output-raw 2>/dev/null \
  | "$LAME" -r -s 22.05 --bitwidth 16 --signed --little-endian -m m -b 32 --quiet - - | wc -c | awk '{ if ($1 < 2000) { print "Piper made no sound"; exit 1 } else print "   ok, " $1 " bytes of MP3" }'

ENVF=/opt/codeway/codeway.env
if [ -f "$ENVF" ]; then
  echo "==> Turning the server voice on in $ENVF"
  sed -i '/^INTERVIEW_VOICE_\(BIN\|MODEL\|ENCODER\)=/d' "$ENVF"
  { echo "INTERVIEW_VOICE_BIN=$PIPER"; echo "INTERVIEW_VOICE_MODEL=/opt/piper/voices/$VOICE.onnx"; echo "INTERVIEW_VOICE_ENCODER=$LAME"; } >> "$ENVF"
  systemctl restart codeway 2>/dev/null || true
else
  echo "No $ENVF yet: add INTERVIEW_VOICE_BIN, INTERVIEW_VOICE_MODEL and INTERVIEW_VOICE_ENCODER from codeway.env.example once it exists."
fi
echo "==> Piper ready"
