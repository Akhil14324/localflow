# JNI bridge: native code looks up these methods by name.
-keep class com.localflow.stt.WhisperJni { *; }
-keepclasseswithmembernames class * { native <methods>; }
