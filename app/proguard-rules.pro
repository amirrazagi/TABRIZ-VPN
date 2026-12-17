# --- libbox (sing-box core, gomobile) ---
# gomobile generates proxies that are instantiated reflectively / via JNI.
-keep class io.nekohasekai.libbox.** { *; }
-keep class go.Seq { *; }
-keep interface io.nekohasekai.libbox.** { *; }
-dontwarn io.nekohasekai.libbox.**
-dontwarn go.Seq

# --- Room ---
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# --- OkHttp ---
-dontwarn okhttp3.**
-dontwarn okio.**

# Keep enum / parcelable bits used by workmanager
-keepattributes Signature, InnerClasses, EnclosingMethod
