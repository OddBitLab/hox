# libhexspeech and libhexenglish resolve these classes and methods by their JNI names.
-keep class com.oddbitlab.hox.speech.Whisper {
    native <methods>;
}
-keep class com.oddbitlab.hox.speech.Parakeet {
    native <methods>;
}

# ONNX Runtime's native code resolves its Java classes by name; a build without the fixer model leaves it out.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Drop diagnostic calls from managed release code, including dependencies.
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int) return false;
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(...);
}
