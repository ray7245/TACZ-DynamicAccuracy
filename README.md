# TACZ: Dynamic Accuracy

A small server-side addon for [TACZ: Refabricated](https://github.com/Sh1roCu/TACZ-Refabricated) (Timeless & Classics
Guns: Zero) on Minecraft 1.21.1.

## What it does

Every held gun gets its own accumulated spread value:

- The value is **0** when the gun is taken out (it resets whenever the main-hand gun appears or changes).
- Every shot adds `0.5 × horizontal recoil`.
- The value decays smoothly at `horizontal recoil / (2 × vertical recoil)` per second, clamped at 0. In other words,
  it loses one `horizontal recoil` every `2 × vertical recoil` seconds.
- While **aiming**, the gun's `aim` inaccuracy is multiplied by `(1 + accumulated spread)`. Hip fire is unchanged.

Horizontal recoil is the largest absolute yaw key-frame value and vertical recoil the largest positive pitch
key-frame value of the gun's `GunData.recoil` (the same numbers shown in the gun data JSON).

The shot itself uses the spread accumulated from previous shots: the gain is added after the shot is resolved
(`GunFirePostEvent`), so the first shot after drawing is always clean.

## Server-side

TACZ resolves bullets on the server, so this mod only has an effect when it runs on the side that resolves the shot —
the integrated server in single-player, or the dedicated server. Installing it only on a client that joins a remote
server that does not have the mod changes nothing.

## Building

Requires JDK 21. The TACZ: Refabricated jar goes into `libs/`:

```
libs/tacz-refabricated-1.0.1-neo1.2.0-hotfix+mc1.21.1.jar
```

That jar has to be filtered first: four of TACZ's client renderer classes declare both `render` and `method_3166`
with the same descriptor, and Loom's remapper refuses to map the jar to named mappings ("Mapping target name
conflicts detected"). The server-side classes used here do not need them, so the build copy drops those four
classes:

```
java tools/JarFilter.java libs/tacz-refabricated-1.0.1-neo1.2.0-hotfix+mc1.21.1.jar.orig \
  libs/tacz-refabricated-1.0.1-neo1.2.0-hotfix+mc1.21.1.jar \
  com/tacz/guns/client/renderer/item/AmmoItemRenderer \
  com/tacz/guns/client/renderer/item/AnimateGeoItemRenderer \
  com/tacz/guns/client/renderer/item/GunSmithTableItemRenderer \
  com/tacz/guns/client/renderer/item/AttachmentItemRenderer
```

Keep the untouched jar as `.orig` (that is what `JarFilter` reads). Then:

```
./gradlew build
```

The output jar is `build/libs/tacz_dynamic_accuracy-<version>.jar`.

## License

GNU General Public License v3.0 — see [LICENSE](LICENSE). This addon links against TACZ, whose code is GPL-3.0 and
whose assets are CC BY-NC-ND 4.0; it ships no TACZ assets.
