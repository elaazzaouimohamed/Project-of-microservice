#!/bin/sh
set -eu
umask 077
if [ -s /server/ca.crt ] && [ -s /server/server.crt ] && [ -s /server/server.key ] &&
   [ -s /client/ca.crt ] && [ -s /client/client.crt ] && [ -s /client/client.key ]; then
    exit 0
fi
apk add --no-cache openssl
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
openssl req -x509 -newkey rsa:2048 -nodes -days 180 -subj /CN=MSOA-Internal-CA \
    -keyout "$tmp/ca.key" -out "$tmp/ca.crt"
for side in server client; do
    if [ "$side" = server ]; then
        dns=inventory
        usage=serverAuth
    else
        dns=order
        usage=clientAuth
    fi
    printf 'subjectAltName=DNS:%s\nextendedKeyUsage=%s\n' "$dns" "$usage" > "$tmp/extension"
    openssl req -newkey rsa:2048 -nodes -subj "/CN=$dns" -keyout "$tmp/$side.key" -out "$tmp/$side.csr"
    openssl x509 -req -days 180 -in "$tmp/$side.csr" -CA "$tmp/ca.crt" -CAkey "$tmp/ca.key" \
        -CAcreateserial -out "$tmp/$side.crt" -extfile "$tmp/extension"
    cp "$tmp/ca.crt" "$tmp/$side.crt" "$tmp/$side.key" "/$side/"
    chown 10001:10001 "/$side/$side.key"
    chmod 400 "/$side/$side.key"
    chmod 444 "/$side/$side.crt" "/$side/ca.crt"
done
