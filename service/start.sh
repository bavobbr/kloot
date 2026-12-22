#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
home="$HOME/.config/kloot"
dir="$home/service"
test -s "$home/client.properties"
java="$home/jre/bin/java"
if [[ ! -x "$java" ]]; then java=$(command -v java); fi
test -f ../kloot.jar
mkdir -p "$dir" "$HOME/.config/systemd/user"
if systemctl --user is-active --quiet kloot.service; then
    test -f "$dir/kloot.jar" || exit 1
    systemctl --user stop kloot.service
fi
cp -R ../lib ../kloot.jar "$dir/"
install -m 700 bin/kloot-linux "$dir/kloot-hook"
if [[ "$java" == "$home/jre/bin/java" ]]; then
    install -m 600 kloot.service "$HOME/.config/systemd/user/kloot.service"
else
    test "$java" = /usr/bin/java
    sed 's@%h/.config/kloot/jre/bin/java@/usr/bin/java@' kloot.service > "$HOME/.config/systemd/user/kloot.service"
fi
systemctl --user daemon-reload
systemctl --user enable --now kloot.service
for i in {1..30}; do
    if "$dir/kloot-hook" --status | grep '^pid='; then exit 0; fi
    sleep 0.5s
done
exit 1
