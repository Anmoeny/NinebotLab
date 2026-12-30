#!/usr/bin/env bash
# JVM 自检：不需要模拟器/真机，直接跑纯逻辑与协议层。
# 用法：bash test/run.sh
set -u
cd "$(dirname "$0")/.."

JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}
ANDROID_JAR=${ANDROID_JAR:-/home/user/android-sdk/platforms/android-34/android.jar}
OUT=$(mktemp -d)
FAIL=0

run() {
  local name=$1; shift
  echo "== $name =="
  if ! "$JAVA_HOME/bin/javac" -encoding UTF-8 -nowarn -cp "$ANDROID_JAR" -d "$OUT" "$@" \
      "test/com/ninebot/lab/LightingTest.java" 2>/dev/null; then :; fi
  echo
}

echo "== 1/5 加解密往返（NinebotTea + NinebotEncryption2）=="
"$JAVA_HOME/bin/javac" -encoding UTF-8 -nowarn -d "$OUT" \
  app/src/main/java/com/ninebot/lab/NinebotTea.java \
  app/src/main/java/com/ninebot/lab/NinebotEncryption2.java \
  test/com/ninebot/lab/SmokeTest.java || FAIL=1
"$JAVA_HOME/bin/java" -cp "$OUT" com.ninebot.lab.SmokeTest || FAIL=1

echo
echo "== 2/5 灯效工坊端到端（真实底包 buildFromBase → readConfig → 幂等）=="
"$JAVA_HOME/bin/javac" -encoding UTF-8 -nowarn -cp "$ANDROID_JAR" -d "$OUT" \
  app/src/main/java/com/ninebot/lab/NinebotTea.java \
  app/src/main/java/com/ninebot/lab/LightingStudioConfig.java \
  app/src/main/java/com/ninebot/lab/LightingFirmwareBuilder.java \
  test/com/ninebot/lab/LightingTest.java || FAIL=1
"$JAVA_HOME/bin/java" -cp "$OUT:$ANDROID_JAR" com.ninebot.lab.LightingTest || FAIL=1

echo
echo "== 3/5 协议帧健壮性（畸形包不得崩溃）=="
"$JAVA_HOME/bin/javac" -encoding UTF-8 -nowarn -cp "$ANDROID_JAR" -d "$OUT" \
  app/src/main/java/com/ninebot/lab/DisplayCapProtocol.java \
  app/src/main/java/com/ninebot/lab/PBreathProtocol.java \
  app/src/main/java/com/ninebot/lab/PowerPeakProtocol.java \
  app/src/main/java/com/ninebot/lab/ThrottleLightingProtocol.java \
  app/src/main/java/com/ninebot/lab/LightingProtocol.java \
  test/com/ninebot/lab/ProtocolTest.java || FAIL=1
"$JAVA_HOME/bin/java" -cp "$OUT:$ANDROID_JAR" com.ninebot.lab.ProtocolTest || FAIL=1

echo
echo "== 4/5 手填密钥解析（Hex / base64 收紧）=="
"$JAVA_HOME/bin/javac" -encoding UTF-8 -nowarn -cp "$ANDROID_JAR" -d "$OUT" \
  app/src/main/java/com/ninebot/lab/PairKeyText.java \
  app/src/main/java/com/ninebot/lab/PairKeyStore.java \
  test/com/ninebot/lab/PairKeyTextTest.java || FAIL=1
"$JAVA_HOME/bin/java" -cp "$OUT:$ANDROID_JAR" com.ninebot.lab.PairKeyTextTest || FAIL=1

echo
echo "== 5/5 固件头 0x10 CRC 校验（真实底包通过 / 篡改拒绝 / TFT 采样 CRC）=="
"$JAVA_HOME/bin/javac" -encoding UTF-8 -nowarn -cp "$ANDROID_JAR" -d "$OUT" \
  app/src/main/java/com/ninebot/lab/NinebotTea.java \
  app/src/main/java/com/ninebot/lab/FirmwareHeaderCrc.java \
  test/com/ninebot/lab/FirmwareHeaderCrcTest.java || FAIL=1
"$JAVA_HOME/bin/java" -cp "$OUT:$ANDROID_JAR" com.ninebot.lab.FirmwareHeaderCrcTest || FAIL=1

rm -rf "$OUT"
echo
if [ $FAIL -eq 0 ]; then echo "全部通过"; else echo "有失败项"; fi
exit $FAIL
