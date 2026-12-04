#!/usr/bin/env bash
# JVM smoke tests of the exact production node sources, independent of Android SDK/Gradle.
set -euo pipefail
cd "$(dirname "$0")/.."
compiler="$(command -v kotlinc)"
kotlin_home="${KOTLIN_HOME:-$(dirname "$(dirname "$(readlink -f "$compiler")")")}"
coroutines="${COROUTINES_JAR:-$kotlin_home/lib/kotlinx-coroutines-core-jvm.jar}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
p=app/src/main/java/org/opentrafficmap/citstogo
kotlinc -cp "$coroutines" "$p/data/"{SinkState,PipelineState}.kt \
  "$p/engine/"{FrameGraph,NodeProbe,ConnectionNode,ReplayNode,RecorderNode,MqttPublisherNode}.kt \
  "$p/transport/"{CtgByteTransport,LinkFailure}.kt "$p/pcap/"{PcapReader,PcapReplay,PcapWriter,Radiotap}.kt \
  "$p/mqtt/MiniMqttClient.kt" "$p/protocol/"*.kt \
  app/src/test/java/org/opentrafficmap/citstogo/engine/EngineScenarios.kt -d "$tmp/tests.jar"
kotlin -cp "$tmp/tests.jar:$coroutines" org.opentrafficmap.citstogo.engine.EngineScenariosKt
