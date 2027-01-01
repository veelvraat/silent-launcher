# silent-launcher

> This is the `internal` branch: the official version plus features that need an accessibility service. Its app is
> "Silent Launcher Internal", shared only with internal app sharing on Google Play. It has the same application ID as the
> official version, so a device can have only one of them. New features go to `main` first, and then `main` is merged here. Never merge this branch into `main`.

A very minimalistic and simple launcher for Android. How it works, with pictures: https://veelvraat.github.io/silent-launcher/

Swipe up on the home screen to open the app drawer: a focused search box, two rows of
recent apps (started from this launcher), and Personal / Work tabs sorted alphabetically. Swipe down to open the system notifications; the settings can turn this off.

With a keyboard, the Start key (or Search) opens the same app list, and the search box takes the keys at once. Start again closes it. Alt+Tab moves through your last apps; keep Alt held and press Tab to choose, then release Alt to open it. Shift+Alt+Tab goes the other way, and Escape closes the list. On some tablets Android keeps Start and Alt+Tab for itself: allow keyboard access in the settings, and the launcher then reacts only to these shortcuts, saves no keys and does not read the screen. With this access Alt+Tab works above any app and lists also the apps opened from elsewhere, such as from a link; without it, only those opened from this launcher. Start+Tab opens the system screen of open apps.

On the first start, the home screen gets the phone, messages, browser and camera apps and a card with the gestures.
When another launcher is the default one, the card and the settings have a button to change that.
The card stays until it is closed; the settings have a link to the same guide.

Home screens:

- The Home button or the system swipe up always returns to the home page. A page added on the left sits to the left of the notifications; the notifications stay immediately left of that home page.
- The Work tab has a switch that pauses all work apps, when this is the default launcher (Android 9 and newer).
  Icons of paused apps are grey everywhere.
- On Android 15 and newer, a tab with a padlock opens the private space, when this is the default launcher. It unlocks and
  locks it, and its apps are never among the recent ones and cannot be put on a page. If Android is set to hide the
  locked private space, search for "private space" (Android 16 and newer). Archived apps keep their icons; opening one downloads it again.
- Hold an app in the drawer for its shortcuts, such as a new message, and to uninstall it, or keep holding and drag it to
  put it on a page. Hold an icon on a page for the same shortcuts. Android shows them only to the default launcher. Drag icons and widgets to move them;
  hold them at the edge of the screen to change the page, or drop them at the top to remove them.
- Apps can add their own shortcuts and widgets to a page, such as a chat or a web page, after you confirm it. This is also how
  browsers know that they can offer to install web apps, which then appear in the app list.
- Long-press the background to edit pages: add them with the + tiles, drag to reorder,
  add widgets, change the wallpaper and open the settings. Long-press a widget and let go to resize it.
- Swipe right from the home page to see your notifications. Tap one to open it, double-tap to dismiss it. The arrow
  shows its whole text and its buttons, such as "Archive" or "Reply". The button at the top expands or collapses all
  notifications, and the launcher remembers the choice.
- The three dots of an expanded notification, or touching and holding any of them, open the app's notification
  settings, mark the app as important (shown first) or unimportant (not shown), or show everything that Android
  tells about the notification.
  "Hide until…" there hides a notification everywhere on the phone until the chosen time; the last two times you
  picked yourself stay on the list.
  App icons on pages show the number of notifications. The settings list all marked apps.
- Tap fields in these details to make a filter that marks matching notifications as important or hides them. All its
  expressions must be true. Each one is `[+-]path~regex`: `+` needs a match, `-` needs none, and a missing field never
  matches. For example, `+extras.android.title~(?i)sale` and `-StatusBarNotification.packageName~^com\.example\.shop$`.
  Filters win over marked apps, and important ones win over the others. The settings list them, to remove them.
- Every screen size and orientation has its own grid, icons and widgets, so a foldable can look different
  when it is unfolded, and again when it is turned. A new screen shows a copy of the most similar one until you
  change something on it. The number and order of pages, the lock, the hidden status bar, the swipe down, the marked apps and the filters are the same everywhere.
- On a new phone that restores an Android backup, widgets are connected again by themselves. After importing a JSON file, tap
  each one to connect it.
- The settings can make the launcher add each app that you install to the first free place, on all screens. This is off by
  default, and it waits while the layout is locked.
- The settings lock the layout, change the grid, icon labels and icon size, hide the status bar
  (the home screen then shows the time, the battery, and Wi-Fi, mobile data and Bluetooth when they are on, with 5G, LTE or 3G on Android 12 and newer, and, if
  turned on, the name of connected Bluetooth headphones or speakers),
  show icons in the colors of the wallpaper (Android 13 and newer; apps without such an icon keep their own),
  and export or import everything as JSON. The launcher's app info screen has a link to them, too.
  The settings show the version number, to give when reporting a problem.
  What's new below them lists the short user-visible changes since the last named version.

No network access. The permissions to allow are optional: notification access, and keyboard access for
the Start key and Alt+Tab on devices that keep those keys from the launcher. Notifications are kept in memory only. If Android blocks it for an app installed from an APK file, first choose "Allow
restricted settings" in the menu of the launcher's app info screen.

English and Polish; to add a language, translate `app/src/main/res/values/strings.xml` into
`values-<language>/strings.xml`, and the What's new notes in `whats_new.xml` as well.

When a change is visible to the user, keep those notes current in
`app/src/main/res/values/whats_new.xml` and `values-pl/whats_new.xml`.
If this is the first such change after a named version, clear the existing What's new content
before adding the new notes. After an official release, clear the notes; the settings hide the row
when the list is empty. Skip internal refactors, tests, and dependency bumps unless the user would notice them.

## Build

Requires JDK 17+ and Android SDK 36.

    ./gradlew assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
    ./gradlew bundleRelease   # AAB for Google Play
    ./gradlew testDebugUnitTest

Release builds are signed when `keystore.properties` exists in the root directory, with
`storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Never commit it or the key.

Versions are `0.1.yymmdd.n`, where `n` is the number of the release on that day: 0.1.261231.2 is the second one of
31 December 2026. Before each upload to Google Play, set `releaseDate` and `releaseOfDay` in `app/build.gradle.kts`;
the version code comes from them.

Each release is built from two branches: `main`, the official version, and `internal`, the same with keyboard access
(an accessibility service), shared only through internal app sharing. Changes go to `main` first, and then `main` is
merged into `internal`, never the other way.
