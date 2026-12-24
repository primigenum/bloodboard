# JNI bridge: libblood_jni.so resolves methods by exact class and method name.
-keep class primigenum.blood.keyboard.BloodNative { *; }

-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Components are instantiated by the framework by name from AndroidManifest.xml.
-keep class primigenum.blood.keyboard.TecladoBloodService { *; }
-keep class primigenum.blood.keyboard.BloodSettingsActivity { *; }
