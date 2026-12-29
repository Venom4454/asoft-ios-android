# If something goes wrong

1. Read the message: the app says why it stopped, and for most stops what to do.
2. Send the log: on the home screen, **Settings > Logs > App log > Share as a file**, and attach it to
   an [issue](https://github.com/alpersamur3/asoft-ios-android/issues). When the app offers a report
   after a stop, **Report on GitHub** opens an issue with everything filled in. The app sends nothing
   by itself.
3. The things most reports are about:
   - The system will not start without root: Android's limit on an app's child processes is still on.
     The Start question shows how to lift it for your Android version
     ([install in detail](install.md#while-it-installs)).
   - Android closes the app while a system runs, usually for memory: see
     [Android closes the app](install.md#while-it-installs).
   - The phone check says no: [which phones](requirements.md). On a GPU that is not an Adreno (Mali, Xclipse,
     PowerVR) iOS 27 is drawn through the phone's own Vulkan driver, or by the CPU after a warning, which is
     slow; the desktop of macOS did not come up without the GPU, and visionOS is refused.
   - With root: holding both volume keys for 3 seconds brings Android back; see
     [the rooted mode](rooted-mode.md).

Open problems of versions before 0.2.0 ([#16](https://github.com/alpersamur3/asoft-ios-android/issues/16),
[#92](https://github.com/alpersamur3/asoft-ios-android/issues/92),
[#51](https://github.com/alpersamur3/asoft-ios-android/issues/51) and
[#22](https://github.com/alpersamur3/asoft-ios-android/issues/22)) were about iOS 26, which is gone.
Their threads stay on GitHub.

Test builds for specific problems appear as pre-releases on the
[Releases](https://github.com/alpersamur3/asoft-ios-android/releases) page.
