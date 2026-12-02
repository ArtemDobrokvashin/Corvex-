# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class com.corvex.mobile.**$$serializer { *; }
-keepclassmembers class com.corvex.mobile.** {
    *** Companion;
}
-keepclasseswithmembers class com.corvex.mobile.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Retrofit
-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn javax.annotation.**

# Методы моста WebView (ShellDownloadBridge, WebShellBridge) вызываются из
# JavaScript по имени. В release включены minify и shrinkResources: без этого
# правила R8 переименовал бы begin/chunk/finish/downloadUrl, и скачивание
# вложений в собранном APK молча перестало бы работать — при том, что в
# debug-сборке всё в порядке.
-keepclassmembers class com.corvex.mobile.ui.shell.ShellDownloadBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class com.corvex.mobile.ui.shell.WebShellBridge {
    @android.webkit.JavascriptInterface <methods>;
}
