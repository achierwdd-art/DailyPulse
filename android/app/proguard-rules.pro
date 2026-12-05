# Keep kotlinx.serialization generated serializers if R8 is enabled in future builds
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.achierwdd.dailypulse.data.model.**$$serializer { *; }
-keepclassmembers class io.github.achierwdd.dailypulse.data.model.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.achierwdd.dailypulse.data.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
