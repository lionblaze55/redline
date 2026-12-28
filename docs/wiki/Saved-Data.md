# Saved data

Everything Redline keeps, where it is, and how to change it without losing anyone's data.

## What is kept where

All of it is in the app's private storage. Uninstalling the app deletes it.

| What | Where | Read and written by |
|---|---|---|
| Settings | preferences file `redline`, one entry each | `Store.update()`, `Store.loadSettings()` |
| Cars | same file, entry `profiles` | `Store.setProfiles()` |
| Dashboards you've customised | same file, entry `dashboards`, by car | `Store.setPages()`, format in `DashFile.kt` |
| The sensors each car had last time | same file, entry `detected`, by car | `Store`. The Auto dashboard is built from this |
| Custom PIDs | same file, entry `custom` | `Store.setCustom()` |
| Alerts | same file, entry `alerts` | `Store.setAlerts()` |
| The loaded DBC file | `files/current.dbc` | `Store.setDbc()` |
| Drives | `files/sessions/`, two files each | `SessionStore` in `core/data/Sessions.kt`; see [How logs are stored](Drive-Logs.md#how-logs-are-stored) |
| Files being shared | `cache/exports/` | Android may delete these at any time |

To look at them on your own phone with a debug build: in Android Studio, **View › Tool Windows › Device Explorer**, then `data/data/dev.redline.obd`.

## Rules for changing it

People update over old versions, sometimes skipping several. So:

1. **Never change what an existing entry means, and never reuse a name.** If the meaning changes, use a new name.
2. **Always read with a default.** `prefs.getBoolean("name", d.name)` and `optDouble("name", default)` both cope with an entry that isn't there yet. `getDouble("name")` on a JSON object doesn't: it throws, and the user loses the whole list.
3. **Never rename a value key** (`01.0C`, `calc.boost`). Dashboards, alerts and every recorded drive refer to them. The name on screen can change freely.
4. **Removing a setting is safe.** Its old entry is ignored.

## Moving data to a new form

Sometimes the form has to change. Read the new entry, and if it isn't there, read the old one and convert it. `Store` does this for dashboards: before 0.5.0 there was one for all cars, in an entry called `pages`. The code that loads `dashboards` falls back on `pages` when it's missing, and the next save writes the new form. Do the same, and leave the fallback in for good. It costs three lines.

## Trying an update before you publish it

1. Install the current release on a phone, and add a car, a dashboard, a custom PID, an alert and a drive.
2. Build the new version signed with the release key ([Releasing](Releasing.md#signing)), as Android won't install a build with another key over it.
3. `adb install -r app/build/outputs/apk/release/app-release.apk`
4. Check that all five are still there.

## The dashboard file

What **Share** and **Save to a file** produce, ending in `.redline-dash.json`. The format is described at the top of `DashFile.kt`. Files shared from an old version must keep opening in every later one, so only ever add fields, and read them with a default.
