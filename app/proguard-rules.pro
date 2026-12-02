# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Preserve generic signatures, annotations, and enclosing info required by
# Firestore, Gson TypeToken, Room, and reflection.
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes EnclosingMethod
-keepattributes InnerClasses

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Preserve @Keep annotated classes and members
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Preserve Firestore, Gson, and data models
-keep class com.gravo.Meher.models.** {
    public <init>();
    public <init>(...);
    <fields>;
    *** get*();
    boolean is*();
    void set*(...);
}

# Preserve Room entities, DAOs, databases, and TypeConverters
-keep class com.gravo.Meher.data.local.** {
    public <init>();
    public <init>(...);
    <fields>;
    *** get*();
    boolean is*();
    void set*(...);
}

# Preserve Gson TypeToken and anonymous subclasses (critical for Room TypeConverters)
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken {
    <init>();
}
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# Preserve Razorpay Checkout SDK and WebView JavaScript interfaces
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
-keep class com.razorpay.** { *; }
-dontwarn com.razorpay.**

# Preserve Glide AppGlideModule
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule {
    <init>(...);
}

# Preserve Parcelable creators and Enum methods
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}