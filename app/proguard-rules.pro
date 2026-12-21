# Agent runtime (pinned snapshot) and serialization
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisibleAnnotations
-dontwarn org.slf4j.**
# EncryptedSharedPreferences -> Tink references annotations not shipped in the APK
-dontwarn com.google.errorprone.annotations.**
-keep class com.google.crypto.tink.** { *; }
