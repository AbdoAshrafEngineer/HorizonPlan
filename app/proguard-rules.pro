# JNI entry points are looked up by name from libhorizon_solver.so.
-keep class com.abdelrahmanashraf.horizonplan.data.solver.NativeSchedulerBridge {
    native <methods>;
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# kotlinx.serialization (navigation routes + stored diagnostics)
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

