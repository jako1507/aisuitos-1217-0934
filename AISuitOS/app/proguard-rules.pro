# AI Suit OS - keep JNI bridge and JS interface
-keep class com.aisuit.os.NativeBridge { *; }
-keepclassmembers class com.aisuit.os.StudioEngine$Bridge { @android.webkit.JavascriptInterface <methods>; }
