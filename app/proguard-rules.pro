# Native code looks these classes and members up by name
-keep class org.videolan.libvlc.** { *; }
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class org.jellyfin.media3.** { *; }

# Readable crash reports; names are still shortened
-keepattributes SourceFile,LineNumberTable

# The source is public, so renaming hides nothing. Keeping names lets the baseline profile match the
# shipped code and makes crash reports readable. Unused code is still removed.
-dontobfuscate
