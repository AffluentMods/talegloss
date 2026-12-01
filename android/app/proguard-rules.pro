# kotlinx.serialization: keep generated serializers for the API models.
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-keepclassmembers @kotlinx.serialization.Serializable class com.talegloss.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.talegloss.app.**$$serializer { *; }
-keepclasseswithmembers class com.talegloss.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Retrofit: keep the API interface and its suspend function signatures.
-keep interface com.talegloss.app.data.api.TaleGlossApi { *; }
-keep interface com.talegloss.app.data.api.RefreshApi { *; }
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
