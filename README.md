# TV Cast

Show your Android phone's screen on an Android TV using your phone's hotspot. The same APK works on both devices. You only need the phone and TV to cast.

## How to cast

1. Install the APK on both devices. You may need to allow installation from your file manager in Android settings.
2. Turn on your phone's hotspot and connect the TV to it.
3. Open **TV Cast** on the TV. It will show a QR code.
4. Open **TV Cast** on the phone, tap **Scan TV QR code**, and point the camera at the TV. The app will test the connection. You can also type in the address and pairing code shown on the TV.
5. Tap **Start casting** and approve screen sharing. Tap **Stop casting** when you're done.

Turn your phone sideways for a wider picture. Press **OK** on the TV remote to switch between **Fit** and **Fill**. Fill can crop the picture. For sound, allow audio permission on the phone. Playback audio needs Android 10 or newer, and some apps block it.

## Build the APK on Windows

Install JDK 17, Android SDK Platform 34, and Android SDK Build-Tools 34.0.0. In PowerShell, run:

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\build.ps1
```

The APK will be at `build/hotspot-cast.apk`. If the script can't find your tools, pass `-JdkRoot` or `-SdkRoot` with the installation path. Both devices need Android 6.0 or newer.
