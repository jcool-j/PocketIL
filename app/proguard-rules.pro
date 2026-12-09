# GraphHopper routing engine (offline navigation): constructed through config
# strings and loaded via its own graph format, so keep it whole.
-keep class com.graphhopper.** { *; }
# Jackson annotations/signatures on the kept classes must survive for
# CustomModel parsing.
-keepattributes *Annotation*,Signature,Exceptions
# JDK compiler-API stub the app ships so graphhopper-core runs on ART.
-keep class javax.lang.model.** { *; }
# Optional GraphHopper dependency excluded in gradle (custom-weighting only).
-dontwarn org.codehaus.janino.**
-dontwarn org.codehaus.commons.compiler.**
-dontwarn com.fasterxml.jackson.**
# Dead code on device (kept transitively): the OSM reader needs StAX, which
# Android lacks; the app never imports OSM on-device.
-dontwarn javax.xml.stream.**
-dontwarn com.ctc.wstx.**
-dontwarn aQute.bnd.**
# Elevation/DEM readers (java.awt, imageio, xmlgraphics): desktop-only code
# paths, never executed on device.
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn org.apache.xmlgraphics.**
# slf4j 1.7 probes for a binder that the app does not ship.
-dontwarn org.slf4j.impl.StaticLoggerBinder

# MapLibre GL + GeoJSON: clustered markers serialize Feature/FeatureCollection
# through Gson into generated AutoValue models. Full-mode R8 strips the
# generated adapters without these keeps -> crash on the first marker update
# (my-location zoom refresh, map tap select).
-keep class org.maplibre.** { *; }
-keep class com.google.gson.** { *; }
-keep class * implements com.google.gson.TypeAdapterFactory { *; }
-keep class * extends com.google.gson.TypeAdapter { *; }
-keepclassmembers class * { @com.google.gson.annotations.SerializedName <fields>; }
-dontwarn com.google.auto.value.**
-dontwarn org.maplibre.**

# Bundled SQLite (androidx.sqlite): JNI-bound classes must survive R8.
-keep class androidx.sqlite.** { *; }
-dontwarn androidx.sqlite.**
