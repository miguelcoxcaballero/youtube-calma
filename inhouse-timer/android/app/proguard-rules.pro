# The page talks to the app through an origin-restricted WebMessageListener
# (MainActivity), so the app itself needs no reflection rules.

# Inhouse services updater (UPDATER.md): keep its classes exactly as compiled.
# The frozen installer was verified on a real phone without shrinking, and its
# WebView bridges are called by name from the bundled updater page.
-keep class com.inhouse.services.updater.** { *; }
