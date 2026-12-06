#!/bin/sh
# Checks the Java SRP/plist code used for Apple sign-in against an independent Python implementation.
set -e
cd "$(dirname "$0")"
SRC=../../app/src/main/java/com/droidsign/app/authentication/gsa
OUT=$(mktemp -d)
python3 gen.py
if command -v javac >/dev/null 2>&1; then
  javac -d "$OUT" $SRC/GsaSrp.java $SRC/PlistCodec.java GsaTest.java
else
  java --module jdk.compiler/com.sun.tools.javac.Main -d "$OUT" $SRC/GsaSrp.java $SRC/PlistCodec.java GsaTest.java
fi
java -cp "$OUT" GsaTest
