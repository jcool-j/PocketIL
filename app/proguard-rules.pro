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
