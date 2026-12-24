# Native code looks these classes and members up by name
-keep class org.videolan.libvlc.** { *; }
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class org.jellyfin.media3.** { *; }

# Readable crash reports; names are still shortened
-keepattributes SourceFile,LineNumberTable
