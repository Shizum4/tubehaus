-keepattributes *Annotation*, InnerClasses
-keepclassmembers class app.tubehaus.data.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.tubehaus.data.**$$serializer { *; }

-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

-keep class app.tubehaus.android.V8Runtime { *; }
