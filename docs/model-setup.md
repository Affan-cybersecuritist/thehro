# Gemma model setup

The Gemma file is intentionally not committed or downloaded by the build agent. LiteRT-LM models are large and must be obtained by the user from the model card after accepting Google's Gemma terms.

The app expects the file to be named `gemma.litertlm` in its private files directory.

## Device install

With a debug APK installed and one Android device connected:

```powershell
$adb = 'C:\Users\hmaaf\.thehro-android-sdk\platform-tools\adb.exe'
& $adb devices
& $adb push 'C:\path\to\gemma.litertlm' /data/local/tmp/gemma.litertlm
& $adb shell run-as app.thehro cp /data/local/tmp/gemma.litertlm files/gemma.litertlm
```

Then open Thehro and press **Load Gemma**. The first load may take time while LiteRT-LM initializes and caches the model. If GPU initialization fails, the implementation should be extended to retry with CPU before recording the demo.

Recommended first model: a small text-only Gemma `.litertlm` build supported by the current LiteRT-LM model card. Do not place it under `app/src/main/assets`, and do not commit it to Git.
