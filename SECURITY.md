# Privacy & Security

- **No network access:** Vista does not request `android.permission.INTERNET`. Nothing leaves your device.
- **Widgets & accounts:** Live views (mail, tasks, calendar, etc.) are hosted via Android's standard `AppWidgetHost`. Vista never accesses your accounts, mail, calendar, or task databases directly.
- **Optional Notification Listener (`Pulse`):** Disabled by default. When enabled by the user, Vista reads active notification counts/snippets strictly in-memory for opted-in apps and never writes notification contents to disk.
- **Optional Edge Gestures (`Edges`):** Disabled by default. Uses Android's Accessibility service solely for edge-gesture navigation, browser Forward navigation, and in-memory recent-app switching (keyboards/IMEs excluded). No keystrokes, passwords, or browsing content are stored or transmitted.
- **Signing keys:** Release signing credentials (`preview.p12`, `.preview-pass`) are never committed to this repository.
