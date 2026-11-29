# JNI binds by symbol name: Java_com_turntablet_dvs_NativeEngine_<method>.
# If R8 renames the class or its methods the native lookup fails at
# runtime with UnsatisfiedLinkError, so pin both.
-keep class com.turntablet.dvs.NativeEngine { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Called from native via JNI field/array access only.
-keep class com.turntablet.dvs.DeckUi { *; }

# nativeDecodeFile looks up onProgress(I)Z by name on whatever it is handed.
-keep class com.turntablet.dvs.NativeEngine$DecodeListener { *; }
-keepclassmembers class * implements com.turntablet.dvs.NativeEngine$DecodeListener {
    boolean onProgress(int);
}

# Compose and AndroidX ship their own rules; nothing else here needs
# reflection. Keep line numbers so a crash report is still readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
