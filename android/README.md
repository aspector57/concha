# android/

Concha for Android (Samsung Galaxy). Plain Android views, Kotlin, no extra libraries yet.

Plan, in small steps:
1. Record from the microphone and show it worked (done).
2a. Speech-to-text on the phone with Whisper (done; model downloads on first launch).
2b. Claude cleanup, then copy to clipboard (done; key typed into the app).
3. Floating button that types into any app (this step; Accessibility), keeping the Google keyboard.
3b. Floating button follows the keyboard, logo icon (done).
4. Settings: speech model (base or small), language, word list, corrections (this step). Light/dark later.

Build a test app file (needs the Android SDK; set ANDROID_HOME):

    cd android && gradle :app:assembleDebug

The result is `app/build/outputs/apk/debug/app-debug.apk`.
