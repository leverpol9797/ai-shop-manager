# Agent runtime (pinned snapshot) and serialization
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisibleAnnotations
-dontwarn org.slf4j.**
# EncryptedSharedPreferences -> Tink references optional classes not shipped in the APK
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.api.client.**
-dontwarn org.joda.time.**
