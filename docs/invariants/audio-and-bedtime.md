# Audios, playlists and sleep time

User 2027-01-01: *"The user must be able to save audios from Youtube, remove the start and ending, and add to a playlist
that plays only if the earbuds are on my ears and I hit the play button in the action section of an element. The playlist
is random by default. By default, 2 minutes before the sleep interval, it says it is sleep time and closes the app, and
what the app is able to stop to save battery during sleep like Bluetooth and Wifi."*

## Audios and playlists

- **Two types of element**, `Kind.Audio` and `Kind.Playlist` (`AudioDomain.kt`), persisted and synced like every list of
  elements. **The files are not**: each device saves its own, again if need be. No audio byte goes through the server.
- **The cut is two marks** (`startMillis`, `endMillis`), never a rewrite of the file.
- **What reaches a command or a path is the video's id alone** (`AudioDomain.videoIdOf`, 11 characters of a known
  alphabet), never the text of a link: a link is synced data.
- **Only Play starts a playlist** (`AudioPlayer`): not the earbuds, not a start of the app, not a reconnection. The
  earbuds' own "play" goes on with what the earbuds paused, never with what the user paused or stopped.
- **"On my ears"** is what the system tells: connected, and, on Android, the pause and the play the earbuds send when they
  are taken out and put back (the WF-1000XM6's wear detection, a setting of Sony's app). Windows tells of the connection alone.
  While it plays it is routed to the earbuds and stops when they go: never on the device's own speaker.
- "Listen" on one audio plays on any output, to hear where it is cut.
- `AudioPlatform` is an adapter: the rounds, the earbuds' rule and the failures are `AudioPlayer`'s (`AudioPlaylistTest`).
- **The phone saves through `AndroidAudioHost.save`**, which the app hands over. Null: the actions say this build cannot.

## Sleep time

- **Two minutes before a "sleep" block of the calendar** (`Bedtime.nextSleep`): the schedule's nights and the "sleep"
  periods the user placed; blocks that touch are one. Said, then `closeAppForSleep` once the state is written.
- **The block is looked for when what lays it changes, and once it is passed; a tick only compares two instants**
  (`SchedulerEngine.launchBedtime`). The tick and the search are two jobs: one job restarted by each tick would never
  finish a search longer than a tick.
- **Only an instant crossed while the app runs closes it** (at most 60 s late): opened in the night, the app stays open.
- **On the phone the OS holds both alarms** (`androidApp/Bedtime.kt`): sleep time, and the end of the sleep, which starts
  the app again. The user's alarms are OS alarms and ring meanwhile. A reboot in the night re-arms the end.
- **On a computer** nothing opens it again but the user or the next log-on, and **its alarms do not ring while it is
  closed**. "Close the app at sleep time" (`BedtimeDevices`, synced): every device, the phone only, off.
- **Wi-Fi and Bluetooth, on the phone alone, through a helper** (`:androidRadios`): Android answers
  `setWifiEnabled` to no application whose target is 29 or more, and `BluetoothAdapter.disable` to none from 33. The helper's
  target stays at 28 for that, its receiver answers only what is signed with OmniApp's key, and it turns on in the morning only
  what it turned off.
