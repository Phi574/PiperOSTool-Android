# Background execution

The phone assistant runs only after the signed-in user enables it. Notification access is provided by Android's `NotificationListenerService`. The listener requests a rebind on disconnect and forwards selected notifications through the signed Services and SDK authorization path. Call, SMS and calendar providers are observed while the assistant foreground service is active. The service uses `specialUse` with a declared subtype and a visible ongoing notification. It returns `START_STICKY` while enabled.

Each captured notification gets delayed, unique WorkManager work. The optional **Exact reminder timing** setting schedules a user-visible reminder with `setExactAndAllowWhileIdle` when exact-alarm access is available. WorkManager remains the fallback. Android can still delay execution, especially in Doze. A 15-minute periodic WorkManager job recovers missed work. Boot and package replacement restore scheduling. Quiet hours remain respected.

The optional system assistant entry point is selected through Android's role picker. It opens the phone assistant and offers a one-shot voice command with microphone permission and on-device recognition on supported devices. It does not listen continuously. Notification access works without selecting the default assistant.

On HyperOS, use the settings buttons to review battery restrictions and autostart. The app provides recent-app locking instructions and an optional overlay settings link. Overlay access is not required for notification reminders.

## Runtime boundaries

SDK and Services remain separate signed Binder endpoints. Their health checks add optional fields, while existing AIDL methods, transaction order, API version and signing pins remain unchanged. Their boot receivers restore local WorkManager health audits. Older callers can ignore the new fields. Keep the existing APK signing lineages when building releases.

The Tool's foreground observer runs in `:core`. It reads activation state through a private main-process content provider and forwards provider changes through an explicit private broadcast. Preferences, Firebase, WorkManager and reminder storage remain in the main process. The periodic recovery job checks the core service and attempts a restart when Android permits it. SDK and Services run in their own app processes and bind on demand. A mutual process restart loop and exact periodic heartbeat are intentionally omitted. Android restricts background starts and reserves exact alarms for precisely timed user-facing actions. No permanent wake lock or silent playback is used. Other features retain their existing foreground types while actively running.

FCM messages with data `type=phone_assistant_refresh` enqueue a local refresh only when the user is signed in and the assistant is enabled. Existing user-visible FCM notifications continue to use the normal notification path. A server must send messages through FCM and use high priority only for time-sensitive user-visible notifications. No server credentials or notification contents are sent by this change.

## Verification

1. Install compatible signed SDK and Services, then the Tool. Repeat with the older Tool and upgraded SDK/Services to verify the existing Binder contract.
2. Enable notification access and the assistant, select an app, set a reminder interval, and post then dismiss a notification. Verify that dismissal cancels its reminder.
3. Test quiet hours, reboot, app replacement, revoked permissions and missing SDK or Services. Check the ongoing notification and the core status in the assistant settings.
4. Test optional exact-alarm access and the fallback with access denied. Test Doze on a device using Android's documented `adb shell dumpsys deviceidle` commands. Manufacturer power management can still delay delivery.

Android references: [foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types), [alarms](https://developer.android.com/develop/background-work/services/alarms), [notification listener](https://developer.android.com/reference/android/service/notification/NotificationListenerService), [FCM priority](https://firebase.google.com/docs/cloud-messaging/android-message-priority).
