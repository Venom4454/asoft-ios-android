# How it works

## How the setup builds them

Set up builds each system on the phone from Apple's files. The downloader fetches only the parts of
Apple's restore file a system is made of, straight from Apple's servers; it goes on after an app
kill, a restart or a lost network, can wait for Wi-Fi, and has Pause and Cancel on its notification.
Then a small program that comes with the app (the setup's tool, `libasoftsetup.so`; before 0.2.0 a Linux
helper VM) does the steps that were Linux's: the first content of the system's data volume and its kernel.
It reads the system's volume straight from its image, with no mount and no VM, and runs as one process of
the app: it needs a few hundred MB of memory at most and stops when you cancel.

- **iOS 27**: 11.4 GB of iOS 27.0.1 (iPhone18,2), and no first boot. The tool makes the first
  content of iOS's data volume and the kernel, from Apple's kernelcache and a kernel kit. That kit and
  a second one (OneiOS's configuration files and the iOS programs built from its tree; its Python is not run any more: the tool has the hook built in) come from this
  repository's releases, about 40 and 37 MB, each file checked against the SHA-256 the app pins. The
  boot add-on (the GPU plug-in and the App Store's signing service, 14 MB, from the same releases,
  checked the same way) comes later: a start without root fetches it, and so does the rooted page's
  Set up; when it cannot be had, iOS 27 starts with the plug-in its data came with and without the
  App Store. After an app update that brings a newer kernel, the card says **Update
  needed** and remakes only the kernel (about a minute, with a 40 MB download); iOS's data is not
  touched.
- **macOS**: macOS 27.2.1 (26B131), about 14 GB from Apple's servers (the OS image arrives encrypted
  and the phone decrypts it). The tool makes the Mac's data volume for the account you write at
  Set up, and the kernel, from Apple's kernelcache and a kernel kit. The account is part of that data, so a new account
  means erasing the Mac and setting it up again.

The app and this repository hold no Apple file: what is built comes from Apple's servers on the phone.

## How the systems run

The engine, xnuhost, is [OneiOS](https://github.com/akshaynexus/OneiOS)'s, with our changes. It runs
Apple's XNU kernel (XNU 12377 from Apple's open source, built with
[UniXNU](https://github.com/UniXNU/UniXNU)'s, OneiOS's and our changes) as a program on Android's own
Linux kernel, the way User-Mode Linux runs Linux. There is no emulated CPU: every task of the system
is a process of the app that runs its arm64 code directly on the phone's CPU, and the system draws
on the Adreno GPU through a Metal driver made for it, which runs inside iOS or macOS
([CREDITS.md](../CREDITS.md) names its parts). iOS 27 runs as about 250 such processes and macOS as
about 500.

Without root all of that stays inside the app's own sandbox, which is why Android's limit on an app's
child processes matters. With root the same engine gets the phone's display, touch, sound and modem
themselves, and Android's framework has to stop for as long as the system has them.

A phone whose CPU has no pointer authentication (PAC) runs iOS 27 too: the engine makes iOS's code
plain as it loads it, with a code map made for the exact image set and GPU plug-in the app installs.
iOS 16's and iOS 7's programs are plain arm64, so there only the kernel is made plain and no map is needed.
The app checks the CPU and the kernel with the engine's own selftest before it starts anything.
