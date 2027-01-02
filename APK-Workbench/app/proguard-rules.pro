# Optimise, but keep names readable and keep everything that is reached by reflection.
-dontobfuscate
# Keep line numbers so fault reports point at the exact line.
-keepattributes SourceFile,LineNumberTable
-keep class dev.** { *; }
-keep class com.apkforge.** { *; }
-keep class org.jf.** { *; }
-keep class com.android.apksig.** { *; }
-keep class net.dongliu.** { *; }
-dontwarn **
