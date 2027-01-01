# Keep domain models for Gson serialization/deserialization
-keep class com.switchconsole.ai.model.** { *; }
-keep class com.switchconsole.ai.ai.** { *; }
-keep class com.switchconsole.ai.util.** { *; }

# Keep usb-serial-for-android drivers (instantiated via reflection in ProbeTable)
-keep class com.hoho.android.usbserial.** { *; }
-keep class * implements com.hoho.android.usbserial.driver.UsbSerialDriver {
    public <init>(android.hardware.usb.UsbDevice);
}

# Gson generics & annotations
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# OkHttp & Kotlin
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Native entry points and JNA structures are resolved by name.
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
# JNA's desktop-only window helpers are unused on Android.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window
