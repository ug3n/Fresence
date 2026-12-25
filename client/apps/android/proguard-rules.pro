# work-runtime 2.7 (via Glance) and ML Kit ship class-only keep rules, which R8 full mode
# no longer reads as keeping the no-arg constructor they instantiate reflectively.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class * extends androidx.work.InputMerger { <init>(); }
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }

# Log fields and crash reports name exceptions by class, which R8 would shorten to "c48".
-keepnames class * extends java.lang.Throwable

# Logs and crash reports pick app frames by the "app.fresence." prefix.
-keeppackagenames app.fresence.**

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Glance creates action callbacks by reflection from the class name stored in the widget intent.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }

# Wire's GrpcClient.create loads Grpc<Name> next to the service interface <Name> by class name.
-keep class * implements com.squareup.wire.Service { <init>(com.squareup.wire.GrpcClient); }

# JNA native code finds its classes and fields by name, and the uniffi bindings of the MLS core call through it.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * implements com.sun.jna.Callback { *; }
-keep class * extends com.sun.jna.Structure { *; }
-dontwarn java.awt.**

# The tile engine: Endive's default logger uses a class Android lacks (the engine brings its own), and its host
# functions carry annotations that only its build reads.
-dontwarn java.lang.System$Logger*
-dontwarn run.endive.annotations.**
# Its compiled module reads JavyPluginModule.meta next to this class by a relative name.
-keepnames class io.roastedroot.quickjs4j.core.JavyPluginModule
