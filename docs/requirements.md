# Which phones, how much space

The README's short answer is on the first page. This is the long one.

ASoftware is made for Snapdragon phones with an Adreno GPU, and only those have run 0.2.0. Phones with
another GPU are let through for every system but visionOS, with a warning. A normal phone is enough: no
root, no unlocked bootloader, no Termux and no PC. The app downloads each system from Apple's own
servers.

It is a research preview: it is slow next to a real iPhone or Mac, a setup takes hours on some phones,
and some phones hit problems that are not solved yet (listed in [troubleshooting](troubleshooting.md)).
The app and this repository contain no Apple files.

## Will it run on my phone?

| | What the phone needs | Free space while it installs | Space it keeps |
|---|---|---|---|
| **iOS 27** (experimental) | a 64-bit phone with Android 10 or newer that passes the engine's own check of the CPU and the kernel. Best with an Adreno GPU (Snapdragon); other GPUs: see below. 0.2.0 was made on a phone with 12 GB of RAM. One with less starts with a note and 3 GB for iOS instead of 4; owners have run iOS 27 on phones with 8 GB, most of them with versions before 0.2.0. Android's limit on child processes has to be lifted; the app shows how. With root: a phone that has a port. | about 25 GB | about 18 GB, and iOS's own data (about 2 GB at first) |
| **macOS** (experimental) | the same as iOS 27. The Mac gets 4 GB of memory. A phone with less than about 10 GB of memory gets a note, as for iOS 27; that was not tried. | about 25 GB at the start, about 14 GB of it the download | the app shows the image set's size and the Mac's data |
| **watchOS** (preview) | the same check as iOS 27. The watch gets 3 GB of memory. | about 13 GB, about 5 GB of it the download | about 9 GB, and the watch's own data |
| **iOS 16** | the same check as iOS 27. The iPhone gets 3 GB of memory. | about 17 GB, about 6 GB of it the download | about 8.5 GB, and iOS's own data |
| **iOS 7** (experiment) | the same check as iOS 27, and the key of Apple's file, which you fill in. | about 6 GB, about 1.5 GB of it the download | about 2 GB, and iOS's own data |
| **iPhone Duo** (experiment) | the same as iOS 27. | about 24 GB, about 12.6 GB of it the download | about 18 GB, and iOS's own data |
| **visionOS** (experiment) | an Adreno GPU: it has no CPU drawing. It gets 4 GB of memory. | about 24 GB, about 12.6 GB of it the download | about 19 GB, and its own data |

- The phone check runs before anything is downloaded. It lists every reason a phone is out, not only
  the first: a CPU or kernel the engine cannot work with, for visionOS a GPU that is not an Adreno, an Android
  older than 10. The home screen's card for a system says what a phone lacks for it.
- No Linux kernel version is asked for. The engine tries on the phone whether the Adreno driver takes its
  memory, directly or the way older drivers (Linux 5.4) need. Where neither works the CPU draws, after a
  warning. Only when that test gives no answer does the kernel's number decide (5.10 or newer: the GPU).
- Adreno GPUs (Snapdragon) run through the Turnip driver that comes with the app. It knows the Adreno
  710, 720 and 825 since 0.2.0. On a phone with another GPU (Mali on most Exynos, MediaTek and
  Tensor phones, Xclipse, PowerVR) iOS 27 is drawn through the phone's own Vulkan driver (Vulkan 1.1 or
  newer; the first such start downloads a library of about 20 MB). When that fails, or the phone has no such
  Vulkan, the CPU alone draws the screen, after a warning: much slower, no glass effects. Neither way was run
  on such a phone yet. watchOS, iOS 16, iOS 7 and the iPhone Duo are drawn by the CPU there, tried on no such
  phone either. visionOS is refused: it has no CPU drawing. macOS is let through with a warning;
  when it was last tried without the GPU its desktop did not come up.
- A phone whose CPU has no pointer authentication (PAC) is accepted for iOS 27, where the engine makes
  iOS's code plain with a code map that fits the image set the app installs (it starts there since 0.2.3; 0.2.0
  to 0.2.2 stopped after about ten seconds), and since 0.2.1 for iOS 16 and
  iOS 7, whose programs need none. macOS, watchOS, visionOS and the iPhone Duo need PAC in this version, and
  the app says so before the download.
- Newer CPUs are much faster. The engine's check wants LSE atomics and the crypto extension on a phone
  without PAC.
- [DEVICES.md](../DEVICES.md) lists the phones people have run it on, with what they saw. Only the
  Galaxy S25 Ultra has run macOS, watchOS, iOS 16 and the three experiments; on another model the app says "Not tested on this phone model yet".
