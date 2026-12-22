#!/usr/bin/env bash
set -euo pipefail
umask 077
cd -- "$(dirname -- "$0")"
home="$HOME/.config/kloot"
mkdir -p "$home"
java -jar kloot.jar --self-test
if [[ ${1:-} == --check ]]; then exit 0; fi
command -v gcloud > "$home/gcloud.path"
if [[ $# == 3 ]]; then
    java -jar kloot.jar --pair "$1" "$2" "$3"
    sleep 5s
elif [[ $# != 0 || ! -f "$home/client.properties" ]]; then
    echo "Usage: bash install.sh ADB_DEVICE COMPUTER_NAME FIREBASE_PROJECT" >&2
    exit 1
fi
echo "Tap either reply on the Kloot theme test to activate."
java -jar kloot.jar --test
mkdir -p "$home/app"
cp -R lib kloot.jar "$home/app/"
java -jar "$home/app/kloot.jar" --install
if [[ ${KLOOT_SERVICE:-0} == 1 ]]; then
    bash service/start.sh
    java -jar "$home/app/kloot.jar" --install-service
fi
