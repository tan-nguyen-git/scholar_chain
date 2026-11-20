#!/bin/bash
R=/Users/roserobot456/Projects/scholar_chain
W=$R/target/phase15-logs/exp-b-cloud-diag/cmp
CP=$(cat $R/target/phase15-logs/cp.txt)
if ps -axo pid,command | grep "[j]ava.*sbt" >/dev/null; then echo "sbt running, abort"; echo EXIT=9; exit 9; fi
mkdir -p $W/classes
true
OPENS=(-XX:+IgnoreUnrecognizedVMOptions --add-modules=jdk.incubator.vector
  --add-opens=java.base/java.lang=ALL-UNNAMED --add-opens=java.base/java.lang.invoke=ALL-UNNAMED
  --add-opens=java.base/java.lang.reflect=ALL-UNNAMED --add-opens=java.base/java.io=ALL-UNNAMED
  --add-opens=java.base/java.net=ALL-UNNAMED --add-opens=java.base/java.nio=ALL-UNNAMED
  --add-opens=java.base/java.util=ALL-UNNAMED --add-opens=java.base/java.util.concurrent=ALL-UNNAMED
  --add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED --add-opens=java.base/jdk.internal.ref=ALL-UNNAMED
  --add-opens=java.base/sun.nio.ch=ALL-UNNAMED --add-opens=java.base/sun.nio.cs=ALL-UNNAMED
  --add-opens=java.base/sun.security.action=ALL-UNNAMED --add-opens=java.base/sun.util.calendar=ALL-UNNAMED
  --add-opens=java.security.jgss/sun.security.krb5=ALL-UNNAMED --enable-native-access=ALL-UNNAMED
  -Djdk.reflect.useDirectMethodHandle=false -Dio.netty.tryReflectionSetAccessible=true -Dio.netty.allocator.type=pooled)
LOC=$R/target/phase15-runs/exp-b-local-repro
CLOUD=$R/target/phase15-runs/exp-b-scaled-cloud-out/out
for name in AFTER3-evlog-4g; do
  echo "=== local ref $name vs cloud"
  java -Xmx3g "${OPENS[@]}" -cp "$CP:$W/classes" CmpNorm $LOC/$name/out $CLOUD 2>&1 | grep -v -E "^WARNING|^SLF4J|^Using Spark|^Setting default"
done
echo EXIT=0
