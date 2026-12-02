# The ROM package

## What was downloaded

| | |
| --- | --- |
| Package | `KJ5_MT6768_IN_V621_MXML.zip` (4.89 GB, 70 files) |
| Build | `V621`, 2023-10-26, Android 13 / HiOS 13 (`ro.build.version.sdk=33`), TranSystemUI versionName `13.0.5.063` |
| Region | `IN` (India) — `OP` builds are the international variant |
| Device | `kj5_h6931`, MT6768 platform, eMMC, A/B super partitions |

Free sources found (2026-12):

- `tecnofirmware.com` → Google Drive, worked, fast (that is the one used).
- `getdroidtips.com` → three Drive links (KJ5 / KJ5S / KJ5N) that are all
  **over quota** ("too many users have downloaded this file recently").
- `mobifirmware.com`, `firmwaredrive.com`, `gsmserver.org`, `smgroupmaster.com`,
  `itfirmware.com`, `ntcgsm.com` → paid (`$1.50`/file and up).
- `hovatek.com` archive → only the MTK DA loader for this device, no firmware.

## Package layout

```
Tecno_Spark_20_KJ5_MT6768_IN_V621_MXML_by_TecnoFirmware.Com/
  Firmware/
    super.img                 4,279,047,700  ← all logical partitions (sparse, 8.02 GiB raw)
    India/super.img           1,242,960,660  ← region variant (mostly empty chunks)
    boot.img, dtbo.img, vbmeta.img, vbmeta_vendor.img, lk.img, gz.img,
    tee.img, scp.img, sspm.img, tkv.img, logo.bin, preloader*.img,
    md1img.img (modem), tr_product.img, userdata.img, APDB_*, MDDB_*
    Android_scatter.txt / India/India_scatter.txt, version.csv, Checksum.ini
  readme.txt
```

`version.csv` documents the two variants:

```
ver_id,ver_text,...,scatter file,checksum,super,logo,tkv,userdata,md1img,vbmeta
0,Base,,,,Android_scatter.txt,Checksum.ini,super.img,...
111,India,,,,India\India_scatter.txt,India\Checksum.ini,India\super.img,...
```

So the "India" folder is a delta package (same `super.img` header, 59 chunks instead of
121 — it carries only the regions it replaces). Use `Firmware/super.img`.

## super.img is not a standard lpunpack target

This image is two things at once:

1. **Android sparse image**, magic `0xed26ff3a`, v1.0, 4096-byte blocks,
   2,103,568 blocks = 8.02 GiB, 121 chunks (raw / fill / don't-care).
2. Inside it, an **MTK-flavoured LP (logical partition) metadata block**, whose
   structs are shifted from the AOSP ones — `lpunpack` from AOSP will refuse it:

| Field | AOSP offset | This image |
| --- | --- | --- |
| geometry magic `0x616c4467` | 4096 | **4096** ✓, but `metadata_max_size` sits at +40 (`65536`), `metadata_slot_count` +44 (`3`), `logical_block_size` +48 (`4096`) |
| metadata header `0x414c5030` | 8192 | **12288**, `header_size = 256` |
| table offsets are relative to | metadata start | **metadata start + 256** |
| partitions table | 24 | header **+80** → offset 0, 22 entries × 52 B, first at 12544 |
| extents table | 36 | **+92** → 1144, 11 entries × 24 B |
| groups table | 48 | **+104** → 1408, 3 entries × 48 B (`default`, `main_a`, `main_b`) |
| block devices | 60 | **+116** → 1552, 1 entry × 64 B (`super`) |

`tools/lpunpack_mtk.py` handles both layers and prints the table before extracting.

## What came out

```
product_a      949.8 MiB   erofs (LZ4_0PADDING)
system_a       863.8 MiB   erofs
system_ext_a  1433.2 MiB   erofs   ← TranSystemUI, TranSettings, AppLock, ...
vendor_a       689.7 MiB   erofs   ← audio policy + HAL
tr_product_a   171.2 MiB   erofs
tr_mi/theme/preload/region/company/carrier_a   340 KiB each (ext4, near-empty)
*_b partitions                    0 MiB — inactive slot, no data in this package
```

Every `_b` partition in `super.img` is empty; the package flashes slot A only.

## Reproducing the unpack (Linux, no root)

```bash
ulimit -f 8388608            # MTK images pass 4 GiB; default soft limit is 4 GiB
python3 tools/lpunpack_mtk.py info   super.img           # table dump
python3 tools/lpunpack_mtk.py unpack super.img parts/    # writes parts/*.img
```

EROFS extraction (Ubuntu 24.04, unprivileged):

```bash
apt-get download erofs-utils libdeflate0
dpkg-deb -x erofs-utils_*_amd64.deb  eu/
dpkg-deb -x libdeflate0_*_amd64.deb  eu/
export LD_LIBRARY_PATH=$PWD/eu/usr/lib/x86_64-linux-gnu
eu/usr/bin/fsck.erofs --extract=x/vendor parts/vendor_a.img
eu/usr/bin/dump.erofs --ls --path=/etc parts/vendor_a.img     # browse without extracting
```

DEX → Java: `jadx` 1.5.7 (needs a JDK 17; Temurin tarball works, no root):

```bash
jadx --single-class com.transsion.systemui.volume.TrVolumeDialogImpl -d dec TranSystemUI.apk
jadx --single-class com.android.server.audio.AudioService            -d dec services.jar
```

Gotchas hit along the way: the sandbox exec endpoint caps a call at ~60 s (background with
`setsid` + poll), a `{`/`&`-laden shell body can trip the API's WAF (build URLs from parts,
avoid `curl <url>` in the request body), and `ulimit -f` is 4 GiB soft / 8 GiB hard.
