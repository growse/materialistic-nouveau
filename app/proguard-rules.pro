# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in /Users/trung/dev/android/android-sdk-macosx/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
-keepclassmembers class fqcn.of.javascript.interface.for.webview {
   public *;
}

-dontobfuscate
-keep class com.growse.android.io.github.hidroh.materialistic.** { *; }
-keep interface com.growse.android.io.github.hidroh.materialistic.** { *; }

-dontwarn com.google.j2objc.annotations.**

# Readability4J brings in slf4j-api, which refers to a logging backend (org.slf4j.impl)
# the app does not ship; without one, slf4j logs nothing
-dontwarn org.slf4j.**
