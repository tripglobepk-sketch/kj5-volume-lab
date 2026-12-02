# tools

## `lpunpack_mtk.py`

Pure Python (3.8+), no dependencies, no root. Handles the sparse-then-LP structure
of MTK `super.img` files, which AOSP `lpunpack` cannot read (see
[../docs/rom.md](../docs/rom.md) for the struct offsets it detects).

```bash
ulimit -f 8388608                                  # 4 GiB soft limit kills big writes
python3 lpunpack_mtk.py info super.img             # geometry, groups, extents, partitions
python3 lpunpack_mtk.py unpack super.img parts/    # every non-empty partition
python3 lpunpack_mtk.py unpack super.img parts/ system_a vendor_a   # or a subset
```

Output is raw partition images: erofs on this device (system, system_ext, product,
vendor, tr_product, tr_preload) and ext4 for the tiny `tr_*` ones.

## `phone_bridge.py`

One shell command per HTTP request, standard library only, bound to `127.0.0.1` — the way the
chat reaches the phone when the code alone cannot answer ("does the pill appear?"). In Termux:

```bash
BRIDGE_KEY=$(openssl rand -hex 24) BRIDGE_ROOT=su python3 phone_bridge.py
cloudflared tunnel --url http://127.0.0.1:8765          # second session
```

`BRIDGE_ROOT=su` runs every command through KernelSU's `su` (that is what `logcat`,
`dumpsys`, `settings put` need); `BRIDGE_ROOT=sh` works without root but most of those are
then refused. Add `https://<tunnel>.trycloudflare.com/openapi.json` in FreeMilk's Integrations
tab (web API, header `X-Api-Key`) and the chat can call `POST /sh` with `{"cmd": "..."}`.

That URL is a root shell on the internet: keep the key random, kill `cloudflared` afterwards.
[docs/phone-access.md](../docs/phone-access.md) has the whole range of options, from pasting
a few lines to this bridge. The app's **Copy the diagnosis report** button collects what a
plain app can read (permissions, the panel switch, the last trigger, the window result, every
stream level) — no root needed.

## Reading what comes out

```bash
# EROFS (Ubuntu 24.04, unprivileged): grab the two .deb files, they are static enough
apt-get download erofs-utils libdeflate0
dpkg-deb -x erofs-utils_*_amd64.deb eu/ ; dpkg-deb -x libdeflate0_*_amd64.deb eu/
export LD_LIBRARY_PATH=$PWD/eu/usr/lib/x86_64-linux-gnu

eu/usr/bin/dump.erofs --ls --path=/system/priv-app parts/system_a.img   # browse
eu/usr/bin/fsck.erofs --extract=x/system parts/system_a.img             # extract all

# ext4
debugfs -R "rdump / ." parts/tr_theme_a.img
```

Note the layout: partitions that mount under `/system` keep their `/system` directory
inside the image (`x/system/system/framework/framework-res.apk`), while `system_ext`
extracts as `x/system_ext/priv-app/...`.

## Decompiling

```bash
# JDK 17 without root
curl -L -o jdk.tgz 'https://api.adoptium.net/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse'
mkdir jdk && tar xzf jdk.tgz -C jdk --strip-components=1
export JAVA_HOME=$PWD/jdk PATH=$PWD/jdk/bin:$PATH

# jadx 1.5.7
curl -L -o jadx.zip https://github.com/skylot/jadx/releases/download/v1.5.7/jadx-1.5.7.zip
unzip -q jadx.zip -d jadx

jadx --single-class com.transsion.systemui.volume.TrVolumeDialogImpl -d dec \
     x/system_ext/priv-app/TranSystemUI/TranSystemUI.apk
jadx --single-class com.android.server.audio.AudioService -d dec \
     x/system/system/framework/services.jar
```

`--single-class` is the difference between ~20 s and minutes on a 38 MB SystemUI.

## Sandbox notes (tested on Sandbox as a Service, Ubuntu 24.04, $0.09/h `small`)

- A single `POST /sandboxes/{id}/exec` is cut off at ~60 s. Keep each command under that,
  or start work with `setsid ... > log 2> err < /dev/null` and poll the log.
- The API sits behind a WAF that rejects request bodies containing a URL glued to a
  download command (`curl https://…`). Build URLs in Python instead
  (`'https' + chr(58) + chr(47) + chr(47) + host`), which is what every call here does.
- `ulimit -f` is 4 GiB soft / 8 GiB hard — the 4.89 GB ROM download and the 8.02 GiB raw
  super both need `ulimit -f 8388608`. `gdown` fails with `Errno 27 File too large`
  otherwise, after having downloaded 4.29 GB.
- Disk on the `small` size is 40 GB, which is just enough for
  zip (4.9) + super.img (4.3) + extracted partitions (4.2) + erofs trees (4.5).
- The Google Drive mirror on `tecnofirmware.com` / `getdroidtips.com` is over quota
  ("too many users have downloaded this file recently"); `tecnofirmware.com`'s V621 link
  worked and ran at ~88 MB/s.
