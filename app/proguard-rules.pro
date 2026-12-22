# Keep generic signatures and annotations for Gson & Room
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes InnerClasses

# Gson reflective models used by JSON catalog sync
-keep class com.quickpos.app.sync.SyncPayload { *; }
-keep class com.quickpos.app.sync.SyncProduct { *; }
-keep class com.quickpos.app.sync.SyncDeletedProduct { *; }
-keep class com.quickpos.app.sync.SyncQuickItem { *; }
-keep class com.quickpos.app.sync.SyncDeletedQuickItem { *; }
-keep class com.quickpos.app.sync.SyncBarcodeCache { *; }
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.TypeAdapter

# Room entities, query projections, and database
-keep class com.quickpos.app.data.db.** { *; }
