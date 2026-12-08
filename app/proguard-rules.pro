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
-dontwarn com.fasterxml.jackson.**
