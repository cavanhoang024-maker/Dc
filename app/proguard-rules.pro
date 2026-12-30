# HydroLink Anti-Crack & Release R8 Optimization Rules
-repackageclasses 'h'
-allowaccessmodification
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Strip verbose debug logs in Release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Keep Room generated classes and entities
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-dontwarn androidx.room.**

# Keep DataStore & Kotlinx Coroutines essentials
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}
-dontwarn kotlinx.coroutines.**

# Keep AndroidManifest components
-keep public class com.example.MainActivity
-keep public class com.example.HydroLinkApp
-keep public class com.example.service.** extends android.app.Service
-keep public class com.example.service.** extends android.content.BroadcastReceiver

# Keep ViewModels created via AndroidViewModelFactory
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}
