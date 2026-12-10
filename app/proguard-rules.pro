# Nexus Synapse v1.3.2 Production R8 / ProGuard Rules
-keepattributes *Annotation*,InnerClasses,EnclosingMethod,Signature,SourceFile,LineNumberTable

# 1. Sherpa-ONNX Native JNI Runtime (CRITICAL: C++ JNI resolves exact Java/Kotlin class & field names)
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclassmembers class com.k2fsa.sherpa.onnx.** { *; }

# 2. AndroidX Security Crypto & Google Tink (EncryptedSharedPreferences / EncryptedFile reflection)
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# 3. Apache Commons Compress (tar.bz2 ONNX voice pack extractor) & OkHttp/Okio
-keep class org.apache.commons.compress.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn okhttp3.**
-dontwarn okio.**

# 4. Keep Nexus Synapse domain models & entrypoints crash-free
-keep class id.gayuh.nexus.synapse.** { *; }
