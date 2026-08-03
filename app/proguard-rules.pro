# Keep enough of the stack trace to make Play Console crash reports readable.
# The mapping file is uploaded by the bundle task, so names stay obfuscated.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- Gson ---------------------------------------------------------------
# Data classes are only ever constructed reflectively from JSON, so R8 sees no
# callers and would otherwise strip the fields it needs to populate.
-keep class com.radixtrator.wall_e.data.** { *; }

-keepattributes Signature
-keepattributes *Annotation*
-dontwarn sun.misc.**

# TypeToken subclasses carry the generic type in their signature.
-keep,allowobfuscation,allowshrinking class com.google.gson.reflect.TypeToken
-keep,allowobfuscation,allowshrinking class * extends com.google.gson.reflect.TypeToken

-keepclassmembers,allowobfuscation class * {
  @com.google.gson.annotations.SerializedName <fields>;
}

# --- Glide --------------------------------------------------------------
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule {
  <init>(...);
}
-keep public enum com.bumptech.glide.load.ImageHeaderParser$** {
  **[] $VALUES;
  public *;
}

# --- WorkManager --------------------------------------------------------
# Workers are instantiated by name from the WorkManager database.
-keep class * extends androidx.work.ListenableWorker {
  public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# --- osmdroid -----------------------------------------------------------
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**

# --- App components referenced only from the manifest / system ----------
-keep class com.radixtrator.wall_e.MyWallpaperService { *; }
-keep class com.radixtrator.wall_e.WallpaperAlarmReceiver { *; }
-keep class com.radixtrator.wall_e.GeofenceBroadcastReceiver { *; }
-keep class com.radixtrator.wall_e.BootReceiver { *; }
