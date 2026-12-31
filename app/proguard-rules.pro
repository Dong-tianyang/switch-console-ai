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
