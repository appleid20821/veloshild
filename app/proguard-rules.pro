# Keep Kotlinx Serialization generated serializers & Navigation Compose type-safe routes
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.hiddify.app.**$$serializer { *; }
-keepclassmembers class com.hiddify.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.hiddify.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.hiddify.app.model.** { *; }
-keep class com.hiddify.app.ui.*Route { *; }
-keep class com.hiddify.app.ui.*Route$* { *; }

# Keep Android Service & Activity entry points
-keep class com.hiddify.app.MainActivity { *; }
-keep class com.hiddify.app.vpn.HiddifyVpnService { *; }
