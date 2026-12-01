# TouchBridge — Privacy Policy

**Last updated: December 1, 2026**

This privacy policy explains how the TouchBridge app for Android ("TouchBridge", "the app") handles your information. TouchBridge is developed by an independent developer in Ukraine ("we", "us"), the same developer named on the app's Google Play page. If you have any question about privacy, open an issue at https://github.com/postsich-beep/touchbridge/issues.

## Summary

- **We do not collect any personal data.** TouchBridge has no servers, no user accounts, no analytics, no advertising and no crash-reporting code.
- Your two devices talk **directly to each other** over Bluetooth or your local Wi-Fi network. The connection is **end-to-end encrypted**, and only your two paired devices hold the keys.
- Nothing the app reads on your devices is sent to us or to anyone else.

## How TouchBridge works

You install TouchBridge on two Android devices that you own or use:

- **Screen**: the device being controlled.
- **Touchpad**: the device in your hand that sends commands.

The devices find each other over Bluetooth or the local Wi-Fi network. The first time you connect them, you enter a 6-digit code that the Screen displays. After that, the devices reconnect automatically.

## What the app accesses on your devices, and why

### On the Screen device (Accessibility Service)

TouchBridge uses the Android Accessibility Service API so that your Touchpad can control the Screen. Before you enable the service, the app shows a full explanation and asks for your consent. The service acts **only on commands you send** from your paired Touchpad. It never acts on its own.

With your consent, the service:

- **Performs actions you request**: taps, swipes, scrolling, long presses, pinch gestures and drag; system actions (Back, Home, Recent apps, notifications, quick settings, power menu, lock screen, system screenshot); volume and media keys; waking the screen; and, if you turn it on, a swipe up on the lock screen. It cannot enter a PIN, pattern, password or fingerprint.
- **Reads the text field you are typing in** (its text, cursor position and hint) and sends it to your Touchpad, so that you can see and edit the field and insert typed or dictated text. Password fields are not read. If a field does not accept text directly, the text you send may be placed on the clipboard to paste it. The app writes to the clipboard in this case but never reads it.
- **Reads the list of installed apps** (names and icons) when you open the app list on your Touchpad, so you can launch an app. The list is sent only to your Touchpad.
- **Reads text visible on the screen** for a moment after a "next/previous" step in Feed mode, to check whether the page actually moved. This text is processed in memory on the Screen device only. It is never sent, saved or shared.
- **Reads basic device status** (battery level, charging, screen on/off, media volume) to show it on your Touchpad.
- *(Only in the version from GitHub; the Google Play version has no Mini screen.)* **Captures images of the screen**, only while you have Mini screen turned on (Android 11 or newer): about one small, low-resolution picture per second, sent to your Touchpad and not saved. Android does not provide images of protected windows, such as banking apps or password screens.

### On the Touchpad device

- **Microphone (optional).** When you tap the microphone button, TouchBridge asks the speech recognition service installed on your device (for example, the Google app) to turn your speech into text. The app needs the Microphone permission for this. **TouchBridge itself does not record, receive or store audio.** It only receives the recognized text and sends it to your Screen. The speech recognition service may process audio on the device or on its provider's servers, depending on its settings. That processing is governed by the provider's own privacy policy.
- **Touches on the touchpad** are turned into commands and sent to your Screen. They are not stored, except for the optional gesture recording described below.

### Bluetooth, Wi-Fi and "Location"

- **Bluetooth** and **Nearby devices** permissions are used to find, connect to and talk to your other device. In **Trackpad for a computer** mode, they also let your phone work as a Bluetooth mouse and keyboard for a computer, Mac or TV. In that mode the phone only sends pointer movements, clicks and the keys or text you type to the computer you connected; nothing is read from the computer, and the Accessibility Service is not used.
- On **Android 6 to 11 only**, Android requires the **Location** permission before an app can search for Bluetooth devices. TouchBridge requests it only for this search. **The app never reads or uses your location.** On Android 12 and newer, the app does not request Location.
- **Wi-Fi / local network** access is used to connect the two devices when they are on the same network. Nothing is sent to the internet.
- Your device's **name** (for example, "Galaxy A54") is visible to nearby devices during search and pairing, as it is for any Bluetooth device. On a local Wi-Fi network it is announced so that your Touchpad can find the Screen.

### Notifications, battery and background operation

- **Notifications** show that a Touchpad is connected and give you a Disconnect button.
- While connected, the Touchpad runs a foreground service with a visible notification. This keeps the connection open when its screen is off, so the volume keys can control the Screen. The service stops when you disconnect, leave the app, or after 20 minutes without key presses.

## Encryption

Every connection between your devices is encrypted with fresh keys (ECDH P-256 key agreement and AES-256-GCM). The permanent pairing key is created during pairing and stored only on your two devices. We never have access to these keys or to the data exchanged between your devices.

## Data stored on your devices

TouchBridge stores the following **only on your devices**, in the app's private storage:

- your settings;
- the list of paired devices (name, identifier, pairing key);
- *optional:* the **gesture recording**. It is off by default. When you turn it on in Settings, the Touchpad keeps the touch coordinates of the last 60 seconds **in memory**.

The app does not use Android backup. All this data is deleted when you uninstall the app or clear its data. You can also remove a paired device with **Forget**.

## Data you choose to send us

We receive information only if you decide to send it, for example:

- if you open an issue on our public GitHub page or write to us;
- if you use **Send gesture recording** to send a gesture recording. It contains only touch coordinates and timings, the app version, the device model, the Android version and the screen size. It is sent by the app you pick in the Android share menu, such as your email app.

We use such information only to answer you and fix problems. We do not share it with anyone. We delete it when it is no longer needed, and at the latest 12 months after the issue is resolved, or sooner if you ask. Information you post publicly on GitHub is subject to GitHub's terms.

## Purchases through Google Play

TouchBridge Pro is a one-time in-app purchase through Google Play (the GitHub version has no purchases). Google processes your payment under Google's own privacy policy. The app checks whether you own Pro through Google Play on your device; we have no server and keep no purchase records of our own. We do not receive your payment card details. Google provides us with limited order information, such as an order number, date, price and country, which we use only for accounting and to handle refunds. Google Play may also give us aggregated, anonymous statistics (for example, number of installs) and crash reports from users who allowed Google to collect them. That data is collected by Google, not by TouchBridge.

## Sharing with third parties

We do not sell, rent or share any personal data. The app contains **no advertising, analytics, tracking or crash-reporting libraries**. The Google Play version includes Google's Play Billing Library, used only to make and check the Pro purchase.

## Children

TouchBridge is not directed at children under 13. It does not knowingly collect any data from anyone, including children.

## Your rights

Because we do not collect or hold personal data about you through the app, there is usually nothing for us to access, correct or delete. If you have sent us something (see "Data you choose to send us"), you can ask us (see Contact) to access or delete it. You may also have the right to lodge a complaint with your local data protection authority.

## Changes to this policy

If the way the app handles data changes, we will update this page and the "Last updated" date before releasing that version. If a change affects what the Accessibility Service reads, the app will ask for your consent again.

## Contact

TouchBridge developer, Ukraine
Questions and requests: https://github.com/postsich-beep/touchbridge/issues
Source code: https://github.com/postsich-beep/touchbridge
