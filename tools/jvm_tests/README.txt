JVM tests of the pure-Kotlin logic (TagParser, gesture registry, animation driver, math).
Run (needs kotlinc + kotlinx-coroutines-core-jvm.jar):
  kotlinc AssistantLogicTests.kt ../../app/src/main/java/com/mita/ai/gesture/*.kt \
          ../../app/src/main/java/com/mita/ai/avatar/Avatar.kt ../../app/src/main/java/com/mita/ai/avatar/Math3D.kt -d out
  java -cp out:kotlin-stdlib.jar:kotlinx-coroutines-core-jvm.jar AssistantLogicTestsKt
