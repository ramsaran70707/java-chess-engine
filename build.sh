#!/usr/bin/env sh
# Compile the engine and tests into ./build (needs JDK 17+).
set -e
rm -rf build
javac -d build $(find src -name "*.java")
echo "Built. Run the engine:  java -cp build chess.Uci"
echo "Run the tests:          java -cp build chess.EngineTest"
