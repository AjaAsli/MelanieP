# Melanie Ecosystem ProGuard / R8 Rules
-keepattributes *Annotation*
-keepattributes Signature,InnerClasses,EnclosingMethod

# Keep Room database entities and DAOs
-keep class com.melanie.ecosystem.core.database.** { *; }

# Keep ZXing core classes
-keep class com.google.zxing.** { *; }
