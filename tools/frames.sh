#!/bin/sh
# Draws scenes of the app as pictures, no phone or emulator needed (Robolectric, in a copy of the project).
#   sh tools/frames.sh land folder combine arrive      -> frames next to each other, one PNG per scene
#   sh tools/frames.sh landWide                        -> the same with the phone on its side
# The scenes are the functions in tools/Frames.kt. Needs JAVA_HOME (21) and ANDROID_HOME.
set -e
R=$(cd "$(dirname "$0")/.." && pwd); W=${FRAMES_DIR:-${TMPDIR:-/tmp}/gbcam-frames}; mkdir -p "$W/app" "$W/out"
# Your own files next to the output folder (camera.gb, pocket.gb, photo.gbc, lsdj.gb, prj/, 3ds/) are left alone.
rsync -a --delete --exclude build --exclude .git --exclude .gradle --exclude tools --exclude out --exclude app --exclude "*.gb" --exclude "*.gbc" --exclude prj --exclude 3ds "$R/" "$W/"
rsync -a --delete --exclude build --exclude src/test "$R/app/" "$W/app/"
python3 - "$W" <<'PY'
import sys
p = sys.argv[1] + "/app/build.gradle.kts"; s = open(p).read()
s = s.replace("\nandroid {", """
android {
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.systemProperty("robolectric.graphicsMode", "NATIVE"); it.systemProperty("frames.out", "%s/out"); it.maxHeapSize = "2g"; it.setForkEvery(1); it.maxParallelForks = 4 } } }""" % sys.argv[1], 1)
s += """
dependencies {
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.9.5")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.9.5")
}
"""
open(p, "w").write(s)
PY
T=$W/app/src/test/java/dev/vibribbonee/camdump; rm -rf "$T"; mkdir -p "$T"; cp "$R/tools/Frames.kt" "$T/AnimBase.kt"
for t in "$@"; do
  case $t in *Wide) q=w860dp-h411dp-420dpi; f=${t%Wide};; *) q=w411dp-h860dp-420dpi; f=$t;; esac
  printf 'package dev.vibribbonee.camdump\n@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)\n@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)\n@org.robolectric.annotation.Config(sdk = [35], qualifiers = "%s")\nclass Shot_%s : AnimBase() { init { tag = "%s" }\n  @org.junit.Test fun shot() = %s() }\n' "$q" "$t" "${t#"$f"}" "$f" > "$T/Shot_$t.kt"
done
cd "$W" && ./gradlew -q testDebugUnitTest; echo "Pictures: $W/out"
