#!/bin/bash
# usage: decrypt.sh LOG OUTDIR
set -e
LOG=$1; OUT=$2; mkdir -p "$OUT"
sed -E 's/^[0-9T:.Z-]+ //' "$LOG" > "$OUT/clean.log"
sed -n '/^BEGIN-KEY$/,/^END-KEY$/p' "$OUT/clean.log" | grep -v -E '^(BEGIN|END)-KEY$' | base64 -d > "$OUT/k.enc"
sed -n '/^BEGIN-CORPUS$/,/^END-CORPUS$/p' "$OUT/clean.log" | grep -v -E '^(BEGIN|END)-CORPUS$' | base64 -d > "$OUT/corpus.enc"
openssl pkeyutl -decrypt -inkey "${MEASURE_KEY:?set MEASURE_KEY to the private key matching scripts/measure-key.pub.pem}" -pkeyopt rsa_padding_mode:oaep -in "$OUT/k.enc" -out "$OUT/k"
openssl enc -d -aes-256-cbc -pbkdf2 -pass file:"$OUT/k" -in "$OUT/corpus.enc" | gunzip > "$OUT/corpus.jsonl"
rm -f "$OUT/k" "$OUT/k.enc" "$OUT/corpus.enc" "$OUT/clean.log"
wc -l "$OUT/corpus.jsonl"
