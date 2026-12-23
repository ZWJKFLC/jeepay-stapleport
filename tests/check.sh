#!/bin/sh
set -eu
umask 077
cd "$(dirname "$0")/.."
: "${CP:?Set CP to the Jeepay runtime classpath with this channel compiled}"
d=$(mktemp -d "${TMPDIR:-/tmp}/spXXXXXX")
trap 'rm -rf "$d"' EXIT
cp -R bridge/lib bridge/order.php bridge/stapleport-preflight.php "$d/"
cp tests/Collect.php "$d/lib/"
cp tests/guard.php tests/deadline.php "$d/"
php "$d/deadline.php"
php tests/collect.php
mkdir "$d/stapleport-private"
javac -proc:none -cp "$CP" -d "$d" $(find jeepay-payment jeepay-core -name "*.java") tests/HostCheck.java
for mode in test bsc; do
    touch "$d/stapleport-private/$mode.sqlite"
    echo "<?php return ['origin'=>'https://example.org','mode'=>'$mode'];" >"$d/stapleport-private/settings.php"
    java -cp "$d:$CP" HostCheck "$d/order.php" "$(command -v php)" "$mode"
done
