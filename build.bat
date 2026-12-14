@echo off
rem Compile the engine and tests into .\build (needs JDK 17+).
if exist build rmdir /s /q build
dir /s /b src\*.java > sources.txt
javac -d build @sources.txt
del sources.txt
echo Built. Run the engine:  java -cp build chess.Uci
echo Run the tests:          java -cp build chess.EngineTest
