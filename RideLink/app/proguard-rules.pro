# RideLink R8 Full-Mode Hardening Rules
-renamesourcefileattribute SourceFile
-keepattributes SourceFile,LineNumberTable,*Annotation*,InnerClasses

# Strip verbose/debug/info logs completely from Release bytecode
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Preserve package locality for pre-obfuscated Google Navigation SDK internals.
# AGP 9.x R8 full mode + proguard-android-optimize.txt (-allowaccessmodification) repackages
# non-kept classes to the root package, which moves reflective callers (e.g., internal.anr.av)
# out of the package of @UsedByReflection package-private classes (e.g., internal.anr.k) and
# causes runtime IllegalAccessException. Omitting allowobfuscation keeps classes in their
# original packages, while allowaccessmodification lets R8 widen package-private superclasses
# (e.g., internal.afe.ai) to public when devirtualizing cross-package calls, preventing
# runtime IllegalAccessError.
-keep,allowshrinking,allowoptimization,allowaccessmodification class com.google.android.libraries.navigation.** {
    *;
}
-keep,allowshrinking,allowoptimization,allowaccessmodification class com.google.android.apps.gmm.** {
    *;
}

# Preserve kotlinx.serialization generated serializers for wire, REST, navigation routes, and trust-store DTOs
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class com.ridelink.core.protocol.** {
    *** Companion;
}
-keepclasseswithmembers class com.ridelink.core.protocol.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class com.ridelink.data.network.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.ridelink.data.network.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class com.ridelink.core.model.TrustedPeer {
    *** Companion;
}
-keepclasseswithmembers class com.ridelink.core.model.TrustedPeer {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.ridelink.navigation.** { *; }
