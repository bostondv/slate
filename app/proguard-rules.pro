# Native code looks these classes and members up by name
-keep class org.videolan.libvlc.** { *; }
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class org.jellyfin.media3.** { *; }

# SMBJ (LAN DVR) uses reflective @Handler event bus and optional desktop-only EL/GSSAPI classes
-keepclassmembers class com.hierynomus.** {
    @net.engio.mbassy.listener.Handler <methods>;
}
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**

# Readable crash reports; names are still shortened
-keepattributes SourceFile,LineNumberTable

# The source is public, so renaming hides nothing. Keeping names lets the baseline profile match the
# shipped code and makes crash reports readable. Unused code is still removed.
-dontobfuscate
