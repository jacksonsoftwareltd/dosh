# UniFFI bindings (Bark, CDK) are called through JNA reflection.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class uniffi.bark.** { *; }
-keep class tech.second.bark.** { *; }
-keep class org.cashudevkit.** { *; }
-dontwarn java.awt.**

# SUNMI printer AIDL interfaces
-keep class com.sunmi.peripheral.printer.** { *; }
-keep class woyou.aidlservice.jiuiv5.** { *; }
