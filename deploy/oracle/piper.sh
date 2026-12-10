#!/usr/bin/env bash
# Install Piper (a small offline text-to-speech program) and one male English voice, plus lame (MP3 encoder), so the mock interviewer
# can speak with the same voice for every learner. Nothing is sent to an outside service and no audio is stored: the backend makes each
# line in memory and returns it. Safe to re-run.
#   sudo bash piper.sh
# It also adds the three INTERVIEW_VOICE_* lines to /opt/codeway/codeway.env and restarts the backend. Remove them to go back to the
# browser's own voice. Downloads are pinned and checked against SHA-256 sums (bump the versions deliberately).
set -euo pipefail
VER="${PIPER_VERSION:-2023.11.14-2}"
VOICE="en_US-ryan-medium"                                  # a male US English voice, ~60 MB
case "$(uname -m)" in
  aarch64|arm64) ARCH=aarch64; SUM=fea0fd2d87c54dbc7078d0f878289f404bd4d6eea6e7444a77835d1537ab88eb ;;
  x86_64)        ARCH=x86_64;  SUM="" ;;                   # no pinned sum for x86_64: this server is ARM; set PIPER_SHA256 to use another machine
  *) echo "Unsupported CPU $(uname -m)"; exit 1 ;;
esac
SUM="${PIPER_SHA256:-$SUM}"
[ -n "$SUM" ] || { echo "No pinned checksum for $ARCH: set PIPER_SHA256=<sha256 of the piper_linux_$ARCH.tar.gz you trust>"; exit 1; }
ONNX_SUM=33b53106e049f68a51f014e4fa10bf5a04e0f7d6668692dc05228cc4554c1d71
JSON_SUM=d29061675e660113d51f81650e922134d94cab750271f9ce2bcb05121f925a60
HF="https://huggingface.co/rhasspy/piper-voices/resolve/main/en/en_US/ryan/medium"

echo "==> lame (MP3 encoder: a tenth of the bandwidth of raw sound)"
apt-get install -y -qq lame >/dev/null

echo "==> Piper $VER ($ARCH)"
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
curl -fsSL -o "$TMP/piper.tgz" "https://github.com/rhasspy/piper/releases/download/$VER/piper_linux_$ARCH.tar.gz"
echo "$SUM  $TMP/piper.tgz" | sha256sum -c -
rm -rf /opt/piper && mkdir -p /opt/piper/voices
tar -xzf "$TMP/piper.tgz" -C /opt/piper                    # -> /opt/piper/piper/piper, with its libraries and espeak data beside it

echo "==> Voice $VOICE"
curl -fsSL -o "/opt/piper/voices/$VOICE.onnx" "$HF/$VOICE.onnx"
curl -fsSL -o "/opt/piper/voices/$VOICE.onnx.json" "$HF/$VOICE.onnx.json"
echo "$ONNX_SUM  /opt/piper/voices/$VOICE.onnx" | sha256sum -c -
echo "$JSON_SUM  /opt/piper/voices/$VOICE.onnx.json" | sha256sum -c -
chmod -R a+rX /opt/piper

echo "==> Test: one sentence"
LAME=$(command -v lame)
echo "Hi, I am Sam. Walk me through your plan." | /opt/piper/piper/piper --model "/opt/piper/voices/$VOICE.onnx" --output-raw 2>/dev/null \
  | "$LAME" -r -s 22.05 --bitwidth 16 --signed --little-endian -m m -b 32 --quiet - - | wc -c | awk '{ if ($1 < 2000) { print "Piper made no sound"; exit 1 } else print "   ok, " $1 " bytes of MP3" }'

ENVF=/opt/codeway/codeway.env
if [ -f "$ENVF" ]; then
  echo "==> Turning the server voice on in $ENVF"
  sed -i '/^INTERVIEW_VOICE_\(BIN\|MODEL\|ENCODER\)=/d' "$ENVF"
  { echo "INTERVIEW_VOICE_BIN=/opt/piper/piper/piper"; echo "INTERVIEW_VOICE_MODEL=/opt/piper/voices/$VOICE.onnx"; echo "INTERVIEW_VOICE_ENCODER=$LAME"; } >> "$ENVF"
  systemctl restart codeway 2>/dev/null || true
else
  echo "No $ENVF yet: add INTERVIEW_VOICE_BIN, INTERVIEW_VOICE_MODEL and INTERVIEW_VOICE_ENCODER from codeway.env.example once it exists."
fi
echo "==> Piper ready"
