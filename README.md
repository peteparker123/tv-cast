# TV Cast

**Cast to your TV with just your phone and TV.** Many casting setups ask both devices to join an existing Wi-Fi network. With TV Cast, your phone creates the hotspot and shares its screen at the same time. Connect the TV to the phone's hotspot and start casting, with no separate router or extra phone needed.

Scan the QR code on the TV to connect without typing an IP address or pairing code. The video and sound travel directly over your hotspot.

**[Download TV Cast v0.2.2 for Android phone and Android TV](downloads/TV-Cast-v0.2.2.apk?raw=true)**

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
