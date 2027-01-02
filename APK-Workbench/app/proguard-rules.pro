# Optimise, but keep names readable and keep everything that is reached by reflection.
-dontobfuscate
-keep class dev.** { *; }
-keep class com.apkforge.** { *; }
-keep class org.jf.** { *; }
-keep class com.android.apksig.** { *; }
-keep class net.dongliu.** { *; }
-dontwarn **
