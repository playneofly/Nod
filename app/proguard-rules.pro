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
