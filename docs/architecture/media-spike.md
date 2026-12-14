# Spike: libvips in the worker through the FFM API

Question (add-media-processing-pipeline, design D1): can the worker call libvips in-process through
Java's Foreign Function & Memory API, inside its container, cheaply enough for a shared 4 GB VM?

**Decision: yes, primary path.** Fallbacks A (libvips CLI through `ProcessBuilder`) and B
(TwelveMonkeys ImageIO + `cwebp`) are not needed.

## Setup

| Piece | Choice |
| --- | --- |
| Binding | `com.lopcode.vips-ffm:vips-ffm-core` 1.11.2 (generated from libvips 8.19; works with other 8.x minors) |
| Worker image | `eclipse-temurin:25-jre-alpine` + `apk add vips` (libvips 8.18.2, JPEG/PNG/WebP built in) |
| CI (backend job) | Ubuntu 24.04 `libvips42t64` (8.15) for the worker's image tests |
| Windows development | `vips-dev-x64-web-8.19.0` from libvips/build-win64-mxe, its `bin` on `PATH` |
| JVM flag | `--enable-native-access=ALL-UNNAMED` (entrypoint, surefire, failsafe) |

The design proposed the Ubuntu-based `eclipse-temurin:25-jre` image with apt's `libvips42t64`. The
Alpine image the worker already used has libvips as a package too, and the binding loads it
without changes (musl included), so the base image stayed.

vips-ffm sets libvips' "block untrusted operations" flag by default, so loaders such as
ImageMagick, PDF or Matlab are unavailable even if a crafted file reaches libvips.

## Measurements

`MediaSmoke` (in the worker jar; CI runs it in the built image on every push) creates a
4000 x 3000 JPEG (12 MP) of smooth noise at quality 90, then runs the full pipeline on it: header
check, auto-orient, master and three widths as WebP, blurhash.

| Measure | Result |
| --- | --- |
| Works in the image | yes: master 1440 x 1080, w1080, w640, w320 |
| Image size | 270 MB -> 327 MB (+57 MB: libvips and its codecs) |
| Time for the 12 MP image | 2.08 s (all outputs and the blurhash; libvips default threads) |
| Peak RSS of the whole JVM | 212 MB |

The input (20 MB of noise) is close to a worst case for the encoders: real photos compress better
and decode faster. In the worker, `VIPS_CONCURRENCY=1` gives each image one libvips thread and
`app.media.processing.concurrency=2` renders two images at once, which matches the VM's two vCPUs
and keeps libvips' memory to roughly twice the figure above's image share.

## Reproduce

```sh
docker build -t insta-clone-worker:local -f backend/worker/Dockerfile backend
docker run --rm --entrypoint java insta-clone-worker:local --enable-native-access=ALL-UNNAMED \
  -Dloader.main=dev.instaclone.worker.media.processing.MediaSmoke \
  -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher
```
