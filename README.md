# flockswitch for Android

**English** · [한국어](README.ko.md)

Press one mouse button and move your Logitech mouse **and** keyboard to another computer together - with an Android tablet or phone as one of the computers.

flockswitch turns buttons of an MX Master mouse - the wheel mode-shift button, the gesture button and/or the wheel click (pressing the wheel) - into an Easy-Switch key. When you press one, every device in your group (keyboard, other mice) switches to the same Easy-Switch channel, then the mouse follows. It needs no network between the computers.

This repository is the Android version. The others live in [flockswitch-mac](https://github.com/WWhaleFe/flockswitch-mac), [flockswitch-windows](https://github.com/WWhaleFe/flockswitch-windows) and [flockswitch-linux](https://github.com/WWhaleFe/flockswitch-linux); all of them switch the same way and can be mixed.

> Not affiliated with Logitech. "Logitech", "MX Master", "Easy-Switch", "Bolt" and "Unifying" are trademarks of Logitech.

## Supported mice

flockswitch was built and tested with the **MX Master 3** and **MX Master 4**. Other Logitech mice with the same buttons (HID++ 2.0 *Change Host* and reprogrammable controls) may work but have **not been tested yet**.

## Tested on

Checked on a real phone, a Samsung Galaxy Z Flip4: connecting through a Logitech USB receiver and over Bluetooth, and the 0.9.0 features (each countdown effect's own settings, Random, and settings backup with Manage).

## How it connects

- **Logi Bolt or Unifying receiver on USB** (recommended): plug the receiver into the tablet or phone, through a USB-C or OTG adapter if needed. A receiver has three parts: keyboard, mouse and a settings channel (HID++). flockswitch takes only the settings channel, so typing and pointing keep working through Android as usual. Android asks once whether flockswitch may use the receiver; tick *Always open flockswitch* so it does not ask again.
- **Bluetooth** (off by default): Logitech devices connected to Android over Bluetooth offer HID++ in a Logitech service of their own. Turn on *Find Bluetooth devices too* on the Logitech tab and allow *Nearby devices*.

If Android's own Logitech driver turns out to be using a receiver (seen with Unifying receivers on some devices), flockswitch hands it back at once so the mouse and keyboard keep working, and says so on the Home tab.

## Install

Download `flockswitch-android-<version>.apk` from [Releases](../../releases) on the tablet or phone and open it. Android asks to allow installing apps from your browser or file manager the first time.

After that flockswitch keeps itself up to date: it looks for a new version on GitHub as it starts and once a day, downloads it, checks it against the release's `SHA256SUMS.txt` (a file that does not match is never installed) and installs it. The first time, Android asks you to allow flockswitch to install apps. On Android 12 and later it can then update without a question where Android allows an app to update itself; when Android still wants a confirmation, its prompt opens, or a notification *New version ready to install - tap to install* if the app is in the background. Both *Check for a new version* and *Install updates automatically* can be turned off on the General tab (installing automatically needs the checks, so it is greyed out while they are off). **Check now** only looks; when it finds a new version, **Update now** downloads, checks and installs it whatever *Install updates automatically* says. The Google Play version is updated by Play and has none of this.

Install flockswitch on **every** computer you switch between, and pair each device to the same channel number on each (e.g. channel 1 = Windows PC, channel 2 = Mac, channel 3 = Android tablet).

## Use

The app has five tabs (Home, Network, Logitech, Effects, General); every change applies at once (in the haptics dialog, on Apply or OK):

- **Home**: what is going on, switching on or off, and *Switch now* buttons that send the group and the master mouse to a channel.
- **Logitech > Buttons**: per button (wheel mode-shift, gesture, wheel click - several can be on), the channel it goes to. Settings are kept per computer, so choose on each one; this device's own channel is shown but cannot be chosen. The gesture button can also switch by holding it and moving the mouse up, down, left or right, each direction with its own channel. With the wheel mode-shift button switching, **Restore the wheel mode on return** (on by default) puts the wheel back to the ratchet or free-spinning mode it had on this device when the mouse comes back: just after the mouse arrives, before flockswitch has taken the button, a press flips the wheel instead.
- **Edges** (on the Logitech tab): rest the pointer against the left or right edge of the screen for a moment (0.3 to 2 s, your choice) and the group and the master mouse go to the channel set for that side. No network: each device watches its own screen, so set it up on every computer. Needs *Display over other apps*: thin invisible strips along the edges notice the pointer. The top and bottom edges sit under the status bar and the navigation bar, so they rarely work. A countdown near the pointer shows the wait (eight effects, each with its own colour and size - and the ring, semicircle and bar their own direction - with a preview; or a random one each time, also with a random direction and shrink-away; or none), and the switch can be limited to while Control is held.
- **Logitech > Devices**: the master mouse, and the devices that move along (devices on another computer are listed too). Bluetooth devices can be switched on here too.
- **Network** (2.1.0, touch and Korean in 2.2.0): use this device with the mouse and keyboard of a computer running flockswitch 2.x. Android only receives, so keep a computer as the master: turn on *Receive mouse and keyboard over the network*, pair the computer (compare the 6-digit code), and its pointer, clicks, scrolling, keys and copied text reach this device. *Find connection again* redials the master; it also reconnects by itself when the screen turns on, the phone is unlocked or the network changes. *Pause connection* (per computer) keeps it paired but disconnected until turned off. *Mouse as touch*: a click is a short tap at the pointer with no drift, press-and-move is one drag, a still press is a long press, the wheel scrolls at the pointer, the middle button is Home (or nothing). The left double-click (two taps by default), right click (Back by default) and right double-click (nothing by default) each take Back, Home, a long press, Recent apps or nothing, and an action can be on only one of the three (2.6.1); with a right double-click set, a right click waits about 0.3 s for a second click. *When switching OS* sets how Mac, Windows and Linux modifier keys and the Korean/English key become Android's (the same values as on the master; changes here go to the master). The keyboard guide there lists what works between which systems. Needs the accessibility service. **Korean/English**: Shift+Space (or Control+Space, as set) from the computer switches flockswitch's own Korean mode, shown as 한/A in the notification; letters are then composed with a 2-set layout (Shift: ㅃ ㅉ ㄸ ㄲ ㅆ ㅒ ㅖ, Backspace edits the syllable, any other key ends it). The on-screen keyboard's language is not changed. On Android 13+ keys go through the service's own input connection, which has no composing text, so the syllable being typed is deleted and written again; on Android 8-12L supported editable fields allow letters, numbers, editing, cursor movement and Korean the same way through accessibility actions. Password fields, general app shortcuts and the Hanja, media and brightness keys are not carried. Clipboard & files (2.10.0): text, images and files have independent permissions. Turning on confirms the screen lock (no prompt without a screen lock); turning off is immediate. The master must enable each kind too. Working clipboard users keep text permission once on upgrade; new installs start with text off. Text, images and files come from the computer, and text, images and files copied or shared here go to the master. Android lets only an app on screen read the clipboard, so a see-through screen opens for a moment when the pointer goes back to the computer (*Send clipboard when the pointer leaves*), or use *Send to computer (flockswitch)* in the share menu or *Send clipboard* in the notification. *Pointer speed from computers* (50% to 300%) is set on this device.
- **Effects**: the countdown effect at the edges, find the cursor (a highlight around the pointer when the mouse arrives, on Ctrl+Alt+L or from the notification; in the effect, colour and size you choose; needs Android 14 and the accessibility service, and appears at the next mouse movement), and haptics on a mouse with a motor such as the MX Master 4 (*Haptics Settings…*: strength, and for leaving, arriving and waiting at an edge each on or off with its pulse - one of 16, or a random one each time - or, at an edge, rising or even pulses; **Test** plays a choice on the mouse at once).
- **General**: permissions, start when the device starts, updates (found, checked and installed automatically, or with **Update now**), settings backup, report to the developer (the mail carries the recent log), and resetting the settings.
- **Received files folder** (Network tab): defaults to `Download/flockswitch`. **Change…** picks another folder; **Use default** restores the default. Lost access falls back to the default with one notice. The app records only URIs it created and keeps the last 20 received batches, deleting older recorded files across folder changes. Changing folders affects future receipts. These are temporary copies; move files you want to keep elsewhere. On Android 8-9 the default is the app-specific Downloads folder.
- **Theme** (General tab): System (default), Light and Dark apply immediately and are saved on this device.
- **Settings backup** (General tab): **Save** writes every setting to a JSON file you place with Android's file picker (named `flockswitch-settings-<model>-<date-time>.json`, starting in Downloads), **Load** reads one back - on another phone or tablet, or here - after asking, **Manage** lists the files saved from here (up to 10, newest first) to rename or delete them, and **Open folder** shows Downloads, or, for a file saved elsewhere, the file picker in its folder. With 10 saved, delete or tidy some up in Manage before saving again; a file can also be copied to another Android device and loaded there. A file that is not flockswitch settings for Android, or holds settings that cannot be used, is refused with the reason; settings from the computer versions are kept differently and cannot be loaded. Channels are per device: after loading on another device, check them on the Buttons tab.

While switching is on, flockswitch runs in the background with a notification that shows the master mouse and this device's channel, with a button for each other channel. Android lets no app take keyboard shortcuts for the whole system, so instead of the computers' channel shortcuts there is a **Quick Settings tile**: add *flockswitch* to Quick Settings and tap it to switch like a press of the wheel mode-shift button would. The one key combination flockswitch sees is Ctrl+Alt+L, through its accessibility service and on a hardware keyboard only; the round **i** beside the shortcut settings says what works on Android (hover over it with the mouse, or tap or long-press it).

When switching is turned off or a button is turned off, the button is put back exactly as it was.

## Permissions

- **USB device access** (asked by Android when the receiver is plugged in): to talk to the receiver.
- **Notifications**: for the background notification with the channel buttons.
- **Nearby devices**: only for Bluetooth devices, or if Android insists on it before letting flockswitch run in the background.
- **Display over other apps**: only for switching at the screen edge. The strips along the edges are invisible and take no input, and the countdown drawn during a wait takes none either.
- **Accessibility service** (off until you turn it on; only for the settings that use it): reads Control and catches Ctrl+Alt+L (other keys pass through untouched), and reads the pointer's position once per find-the-cursor. Android may ask you to allow restricted settings first, in the app's App info page.
- **Internet**: only to ask GitHub whether a newer version exists and to download it (can be turned off). Nothing else is sent anywhere.
- **Install apps** (GitHub version only; Android asks the first time an update is installed): to install an update after its SHA-256 has matched, and, from Android 12, to update itself without a confirmation each time (*update packages without user action*, from 0.8.0 on, so the update from 0.7.0 still asks). The Google Play version asks for neither.
- **Files**: none. Settings files are saved and loaded through Android's file picker, which gives flockswitch only the one file you choose; it keeps access to the files it saved (at most 10) so Manage can rename or delete them.

## Build

JDK 17 and the Android SDK (platform 37):

```sh
./gradlew testDebugUnitTest assembleDebug
```

A signed release build reads its key from `FLOCKSWITCH_KEYSTORE`, `FLOCKSWITCH_KEYSTORE_PASSWORD`, `FLOCKSWITCH_KEY_ALIAS` and `FLOCKSWITCH_KEY_PASSWORD`.

## Before you push

The pre-push hook (`.git/hooks/pre-push`, which calls `scripts/pre-push.sh`) runs what CI can run on a Mac: `cargo test` for flocknet-jni and netcore, and `./gradlew testDebugUnitTest` (JDK 17; the NDK build of `assembleDebug` is left to CI). Pushing tags runs nothing. In an emergency, `FLOCKSWITCH_SKIP_PREPUSH=1 git push`.

## License

MIT
