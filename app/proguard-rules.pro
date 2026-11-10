# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in C:\tools\adt-bundle-windows-x86_64-20131030\sdk/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

-dontobfuscate

# commons-compress instantiates ZIP extra fields reflectively (ExtraFieldUtils.register -> newInstance).
# Without this R8 drops their no-arg constructors / makes them abstract, and opening any ZIP whose
# central directory carries an extra field dies with "AsiExtraField is not a concrete class".
-keep class * implements org.apache.commons.compress.archivers.zip.ZipExtraField { <init>(); }
