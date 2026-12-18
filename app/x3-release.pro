# Keep stack traces readable during real-phone trials. R8 still removes
# unused protocol and Kotlin code. No debug source set goes into release.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
-keep class dev.headbridge.pocket.EarSetupService { *; }
-keep class dev.headbridge.pocket.IEarSetup** { *; }

-keep class dev.headbridge.pocket.IEarProgress** { *; }
