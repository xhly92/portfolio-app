# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.pfapp.portfolio.**$$serializer { *; }
-keepclassmembers class com.pfapp.portfolio.** { *** Companion; }
-keepclasseswithmembers class com.pfapp.portfolio.** { kotlinx.serialization.KSerializer serializer(...); }

# OkHttp / Retrofit
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-keepattributes Signature, Exceptions

# Tink（androidx.security:security-crypto 的加密备份依赖）编译期注解，运行时不存在
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.concurrent.**