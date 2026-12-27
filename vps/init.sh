#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
umask 077
if [[ -e .env ]]; then echo 'Keeping existing .env'; exit 0; fi
read -rp 'Public DNS hostname (without https://): ' site
[[ $site =~ ^[a-zA-Z0-9.-]+\.[a-zA-Z]+$ ]] || exit 1
read -rsp 'Contest webhook secret from brief: ' hook
echo
read -rsp 'Groq API key: ' groq
echo
[[ $hook =~ ^[a-zA-Z0-9_-]+$ && $groq =~ ^[a-zA-Z0-9_-]+$ ]] || exit 1
set -C
{
  echo "SITE=$site"
  echo "WEBHOOK_SECRET=$hook"
  echo "GROQ_API_KEY=$groq"
  for k in POSTGRES_PASSWORD RABBITMQ_DEFAULT_PASS JWT_SECRET; do
    value=$(openssl rand -hex 32)
    echo "$k=$value"
  done
} > .env
