# Phone automation roadmap: “when X happens, do Y”

## Goal

Let a user describe a phone event and a response in ordinary language. Pocket should create an automation only when it can implement the requested trigger and action. It must not silently replace an unsupported event with a time schedule, invent a trigger, or claim that a permission alone guarantees a background event can be observed.

## What Pocket supports today

### Routine triggers

- Clock time / recurring days.
- Entering or leaving a place (Android geofence; needs a resolvable place, location permissions, Google Play services, and functioning background location).
- A matching notification (notification-listener access).
- Charger, Bluetooth, headset, or Wi-Fi connection state.
- A configured number of minutes before a calendar event that has a location (calendar permission).

### Routine actions

- Show a notification, open an app, or run an AI task.
- The task can use only the phone, connector, and other tools that are available for that run. App operation requires Accessibility and an unlocked device where applicable.
- Routine message sending is not generally pre-approved. The optional send-without-confirm rule is limited to the exact recipient and body selected in the routine; other risky actions retain their confirmations.

### Relevant gap and current work

Pocket can read current device status, including free storage, when a task runs. File access permission is not itself an event subscription. This branch adds a local free-storage-below trigger sampled by the routine scheduler about every 15 minutes (Android may delay it); it fires once on the first below-threshold sample and rearms after storage recovers. The implementation is still awaiting device verification.

## Product behavior to preserve

1. Parse a request into a typed, declarative rule: trigger + optional conditions + action. Never execute model-authored code, shell snippets, or arbitrary scripts as an automation.
2. Before showing a saveable preview, validate that the trigger and action are supported and that their requirements are available. If unsupported, explain that exact limitation and offer a clearly labeled alternative only as a question. Never silently substitute a clock trigger.
3. Show the exact trigger, threshold/units, sampling delay if any, conditions, action, and required permissions on the preview. The user explicitly saves it.
4. At event time, re-check the rule is enabled and conditions still hold. De-duplicate repeats and report a missed/late event honestly.
5. Separate local event detection from AI execution. A local notification can work offline. Calling a cloud model or a cloud connector needs network access; an on-device model is only available when configured and capable.
6. Require confirmation for consequential actions such as sending messages, uploading, moving, or trashing files. Never weaken existing confirmation policies just because a routine was saved.

## Phased implementation

### Phase 0 — Make current behavior truthful

- Inventory each trigger, its Android source, permissions, background behavior, and action limits in the routine builder and preview.
- Add backend validation so a missing or unsupported trigger cannot produce a saveable card. Use the user's original sentence as validation context; do not rely only on prompting the model.
- Add tests for unsupported storage-threshold phrasing: it must not yield a time routine. Test units and threshold wording, and ensure ordinary explicit time requests still work.
- Ensure routine summaries and previews never describe an unimplemented trigger as supported.

### Phase 1 — Storage threshold (first new phone-state trigger)

- Add a typed trigger, e.g. `storage_below(bytes, repeat_policy)`, to the routine model/JSON and preview UI. Parse GB/GiB explicitly; preserve the user's requested unit and threshold.
- Implement a local monitor using Android scheduled background work (WorkManager periodic work has a platform minimum interval, commonly 15 minutes; actual execution can be later under Doze/battery restrictions). Do not promise instant detection.
- Check free bytes from Android storage APIs. Persist the last side of the threshold and only fire on a crossing from at/above to below; avoid a notification on every poll. Define re-arm behavior: re-arm after storage rises above the threshold plus a small configurable hysteresis, or offer once / repeat-after-recovery policies.
- On firing, run a local notification without network. If the user requested an AI analysis/action, launch that task separately and report if network/model access is unavailable.
- Disable/clear worker state when a routine is disabled, removed, or edited. Reconcile workers after reboot, app update, and time-zone changes; log the sampled value and dispatch reason without exposing file names or content.
- Test threshold crossings, already-below-at-save, no-crossing, recover-and-cross-again, unit conversion, disabled/deleted rules, permission/app lifecycle, offline notification, and delayed worker execution.

### Phase 2 — Add high-value local state triggers

Add only after each has a documented Android event source and reliable lifecycle behavior:

- Battery level above/below a threshold (broadcast plus de-bounce; consider Android power-saving restrictions).
- Network/Wi-Fi/Bluetooth state and selected-device/network filters, distinguishing a connection event from a periodic state check.
- Screen/unlock and app-usage events only where Android API and user-granted special access permit them; do not imply these are available from ordinary permissions.
- Storage pressure, charging, and currently supported device states should share the same typed event/worker registration and duplicate suppression.

For each trigger, specify whether it is event-driven or sampled, expected latency, permission/settings access, reboot behavior, locked-device behavior, and whether it works offline.

### Phase 3 — Automation UX and reliability

- Provide a capability check before preview: supported/unsupported, required permissions, expected delay, whether network is needed, and likely Android/OEM restrictions.
- Allow users to inspect, pause, edit, run once, and delete saved routines; expose last checked, last fired, and last result with privacy-safe diagnostics.
- Add a deterministic local rule engine for trigger matching, conditions, cooldown, once-per-day, de-duplication, and queued execution. Keep model planning for “what action to take” separate from event scheduling.
- Add device/API instrumentation tests and a routine test harness so trigger registrations, cancellation, conditions, and event replay can be tested without waiting for real-world events.

## Platform limits that remain

- Permissions expose specific APIs; they do not grant arbitrary monitoring of every app or system event.
- Android and OEM battery management can defer background jobs or geofences. Periodic checks are not exact alarms and cannot honestly promise immediate threshold detection.
- Some operations require the phone unlocked, Accessibility active, a permission not revoked, or network/model access. Work queued behind another task may run later or expire according to its policy.
- Offline guarantees apply only to on-device detection and local actions. Cloud-model and cloud-connector actions are unavailable offline unless a suitable local model/tool is configured.

## Acceptance criteria for “when X happens, do Y”

- A supported request previews the exact event and response; nothing is saved until user approval.
- An unsupported event never turns into an unrelated schedule and never produces a misleading saveable preview.
- Required permissions, monitoring cadence, offline/network behavior, and known delay are visible before saving.
- Local triggers and notifications continue to work without network when Android permits the scheduled work.
- Threshold triggers fire on crossings rather than every check, do not duplicate, can be paused/deleted, and report delays/failures accurately.
- Risky actions continue to use the existing confirmation system.
