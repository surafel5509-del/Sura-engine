# libGDX & Controllers keep rules
-keep class com.badlogic.gdx.controllers.android.** { *; }
-keep class com.badlogic.gdx.backends.android.** { *; }
-keep class com.badlogic.gdx.physics.box2d.** { *; }
-keep class com.badlogic.gdx.graphics.g2d.freetype.** { *; }
-dontwarn com.badlogic.gdx.**
-dontwarn com.badlogic.ashley.**

# SURA Engine core data classes
-keep class com.suraengine.core.** { *; }
