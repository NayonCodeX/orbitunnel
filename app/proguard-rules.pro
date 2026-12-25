# JSch uses reflection for crypto implementations.
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
# Native cores (gomobile/JNI)
-keep class libv2ray.** { *; }
-keep class go.** { *; }
-keep class hev.htproxy.** { *; }
-dontwarn libv2ray.**
-dontwarn go.**
