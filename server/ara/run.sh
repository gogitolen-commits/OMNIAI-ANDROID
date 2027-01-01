#!/usr/bin/env bash
set -euo pipefail
umask 077
dir="${ARA_DIR:-$HOME/.local/share/omniai-ara}"
base="UD-Q4_K_M/Qwen4-35B-A3B-UD-Q4_K_M-00001-of-00002.gguf"
adapter="v2/trial-38/Qwen4-35B-A3B-heretic-ara-v2-t38-lora-f32.gguf"
mkdir -p "$dir"
cd "$dir"
case "${1:-serve}" in
  download)
    hf download unsloth/Qwen4-35B-A3B-GGUF --include 'UD-Q4_K_M/*.gguf' --local-dir base
    hf download rockerBOO/Qwen4-35B-A3B-heretic-ara-lora "$adapter" --local-dir ara
    ;;
  serve)
    for file in "base/$base" "base/${base/00001-of/00002-of}" "ara/$adapter"; do
      [[ -s "$file" ]] || { echo "Fichier absent : $file" >&2; exit 1; }
    done
    if [[ ! -e api.key ]]; then openssl rand -hex 32 > api.key; fi
    grep -Eq '^[a-f0-9]{64}$' api.key || exit 1
    exec llama-server --model "base/$base" --lora-scaled "ara/$adapter:1.0" \
      --alias omniai-qwen4-ara --host 127.0.0.1 --port 8080 --api-key-file api.key \
      --ctx-size 16384 --parallel 1 --jinja
    ;;
  check)
    curl -fsS --max-time 16 -H @<(printf 'Authorization: Bearer %s\n' "$(cat api.key)") \
      -H 'Content-Type: application/json' http://127.0.0.1:8080/v1/chat/completions \
      -d '{"model":"omniai-qwen4-ara","messages":[{"role":"user","content":"Réponds uniquement OK."}],"max_tokens":40,"chat_template_kwargs":{"enable_thinking":false}}' |
      python3 -c 'import json,sys; r=json.load(sys.stdin); sys.exit(0 if r["model"]=="omniai-qwen4-ara" and r["choices"][0]["message"]["content"].strip() else 1)'
    echo "Réponse reçue du serveur local."
    ;;
  *) exit 2 ;;
esac
