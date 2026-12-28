#!/bin/sh
# Generate a self-signed TLS certificate pinned by SHA-256 fingerprint on clients.
# Usage: ./make-cert.sh <server-public-ip>  (e.g. ./make-cert.sh 203.0.113.10)
set -e
cd "$(dirname "$0")"
[ -n "$1" ] || { echo "Usage: ./make-cert.sh <server-public-ip>"; exit 1; }
[ ! -f key.pem ] || { echo "key.pem already exists; remove it manually before regenerating."; exit 1; }
umask 077
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes \
  -keyout key.pem -out cert.pem -days 3650 \
  -subj "/CN=partita-relay" -addext "subjectAltName=IP:$1"
chmod 600 key.pem
chmod 644 cert.pem
echo "Certificate SHA-256 fingerprint:"
openssl x509 -in cert.pem -outform der | sha256sum | cut -d' ' -f1
