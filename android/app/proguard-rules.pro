# Keep Gson-serialized models and fields
-keep class com.tikvault.app.data.VideoItem { *; }
-keep class com.tikvault.app.data.ResolvedTikTok { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod

# OkHttp / Gson
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
