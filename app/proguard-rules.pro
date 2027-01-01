-keep class libv2ray.** { *; }
-keep class go.** { *; }
-dontwarn go.**

-keep class hev.htproxy.TProxyService { *; }

-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.nod.vpn.**$$serializer { *; }
-keepclassmembers class com.nod.vpn.** {
    *** Companion;
}

# Keep ZXing QR code encoder/decoder
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**

# Keep CameraX internal descriptors
-keep class androidx.camera.** { *; }
-dontwarn androidx.camera.**
