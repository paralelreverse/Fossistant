# Keep readable stack traces and Kotlin reflection/serialization names while shrinking unused code
-dontobfuscate
-keepparameternames
-keepattributes *Annotation*,InnerClasses,EnclosingMethod,Signature,MethodParameters,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# Keep Kotlin reflection metadata used by LiteRT-LM tool inspection
-keep class kotlin.Metadata { *; }

# Keep LiteRT-LM JNI and @Tool / @ToolParam reflection metadata for Gemma 4 E2B QAT tool calling
-keep class com.google.ai.edge.litertlm.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
-keep class org.fossistant.assistant.engine.FossistantGemmaToolSet { *; }
-keep class org.fossistant.assistant.engine.FossistantGemmaToolSet$* { *; }
-keepclassmembers class * {
    @com.google.ai.edge.litertlm.Tool <methods>;
}

# The recovery of tool calls LiteRT couldn't read looks the tools up with Kotlin reflection
-keep class kotlin.reflect.** { *; }
-dontwarn kotlin.reflect.**

# Keep callbacks and native methods called from JNI (libwhisper_jni.so and libsd_jni.so)
-keep class org.fossistant.assistant.engine.ImageGenEngine$StepListener {
    void onStep(int, int);
}
-keepclasseswithmembers class * {
    native <methods>;
}

# Keep all Kotlinx Serialization @Serializable models and generated serializers
-keep @kotlinx.serialization.Serializable class org.fossistant.assistant.** { *; }
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class org.fossistant.assistant.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class org.fossistant.assistant.**$$serializer { *; }
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Optional platform classes queried dynamically on newer Android SDKs
-dontwarn android.health.connect.**
