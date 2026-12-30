#!/usr/bin/env bash
# Wraps the iOS build of the window into an app bundle.
#
#   scripts/ios-app.sh aarch64-apple-ios     [release|debug]
#   scripts/ios-app.sh aarch64-apple-ios-sim [release|debug]
#
# Build first (`cargo build -p concat --target aarch64-apple-ios --release`
# under `eval "$(scripts/mobile-env.sh aarch64-apple-ios)"`), then this
# lays out target/<target>/<profile>/CipCit.app: the binary, an Info.plist,
# the icon, and the sherpa-onnx framework the binary loads, with the load
# path rewritten to the bundle. The bundle is ad-hoc signed, which is what
# a simulator accepts; a phone needs a developer identity and provisioning
# profile on top, with `codesign --force --sign "<identity>"`.
set -euo pipefail

target=${1:?target triple: aarch64-apple-ios or aarch64-apple-ios-sim}
profile=${2:-release}
workspace=$(cd "$(dirname "$0")/.." && pwd)
root=$(cd "$workspace/.." && pwd)
version=$(sed -n 's/^version = "\(.*\)"/\1/p' "$workspace/Cargo.toml" | head -1)
ios_min=${IPHONEOS_DEPLOYMENT_TARGET:-15.0}

binary=$workspace/target/$target/$profile/cipcit
[ -f "$binary" ] || { echo "no binary at $binary: build first" >&2; exit 1; }
framework=$(find "$workspace/vendor/sherpa-onnx/ios" -maxdepth 2 -name '*.xcframework' | head -1)
[ -n "$framework" ] || { echo "no sherpa-onnx xcframework: run scripts/sherpa-mobile.sh $target" >&2; exit 1; }
slice=ios-arm64
[ "$target" = aarch64-apple-ios-sim ] && slice=ios-arm64_x86_64-simulator

app=$workspace/target/$target/$profile/CipCit.app
rm -rf "$app"
mkdir -p "$app/Frameworks"
cp "$binary" "$app/CipCit"
cp -R "$framework/$slice/SherpaOnnxC.framework" "$app/Frameworks/"
# Loose icon files, named in the Info.plist below. The 1024px one is for a
# store listing and stays out of the bundle.
cp "$root"/assets/icons/ios/AppIcon*x*.png "$app/"
# The asset pack, when the caller built one: the app reads the folder beside
# its executable (concat-host/src/pack.rs).
if [ -n "${CIPCIT_PACK:-}" ]; then
  [ -f "$CIPCIT_PACK/pack.json" ] || { echo "no pack.json in CIPCIT_PACK=$CIPCIT_PACK" >&2; exit 1; }
  cp -R "$CIPCIT_PACK" "$app/cipcit-pack"
fi

# The binary was linked against the dylib by the name the linker saw in
# vendor/; in the bundle it lives in Frameworks/ under the framework's
# own name.
old=$(otool -L "$app/CipCit" | awk '/sherpa-onnx-c-api|SherpaOnnxC/ {print $1; exit}')
if [ -n "$old" ]; then
  install_name_tool -change "$old" "@rpath/SherpaOnnxC.framework/SherpaOnnxC" "$app/CipCit"
fi
install_name_tool -add_rpath "@executable_path/Frameworks" "$app/CipCit" 2>/dev/null || true

platform=iPhoneOS
[ "$target" = aarch64-apple-ios-sim ] && platform=iPhoneSimulator
# The scene manifest opts into UIKit's scene lifecycle, which iOS 27 needs
# to launch the app at all; SlintWindowSceneDelegate is the delegate
# Slint's winit backend provides (Slint 1.18+). UIKit reads adoption from
# this file alone, so it cannot be installed at runtime instead.
# CADisableMinimumFrameDurationOnPhone lets an iPhone animate at a
# ProMotion display's 120Hz rather than capping it at 60.
# UIFileSharingEnabled and LSSupportsOpeningDocumentsInPlace put the app's
# Documents - projects, Imported, Exports - in the Files app; without them
# nothing the app wrote could be reached from outside it (#338).
# NSPhotoLibraryAddUsageDescription is the question asked before a finished
# export is added to Photos (crates/concat/src/ios.rs); the pickers need
# no permission.
cat > "$app/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>CipCit</string>
  <key>CFBundleDisplayName</key><string>CipCit</string>
  <key>CFBundleIdentifier</key><string>app.cipcit.editor</string>
  <key>CFBundleVersion</key><string>${version}</string>
  <key>CFBundleShortVersionString</key><string>${version}</string>
  <key>CFBundleExecutable</key><string>CipCit</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleSupportedPlatforms</key><array><string>${platform}</string></array>
  <key>MinimumOSVersion</key><string>${ios_min}</string>
  <key>UIDeviceFamily</key><array><integer>1</integer><integer>2</integer></array>
  <key>CFBundleIcons</key>
  <dict>
    <key>CFBundlePrimaryIcon</key>
    <dict>
      <key>CFBundleIconFiles</key>
      <array><string>AppIcon20x20</string><string>AppIcon29x29</string><string>AppIcon40x40</string><string>AppIcon60x60</string></array>
    </dict>
  </dict>
  <key>CFBundleIcons~ipad</key>
  <dict>
    <key>CFBundlePrimaryIcon</key>
    <dict>
      <key>CFBundleIconFiles</key>
      <array><string>AppIcon20x20</string><string>AppIcon29x29</string><string>AppIcon40x40</string><string>AppIcon60x60</string><string>AppIcon76x76</string><string>AppIcon83.5x83.5</string></array>
    </dict>
  </dict>
  <key>UILaunchScreen</key><dict/>
  <key>UISupportedInterfaceOrientations</key>
  <array>
    <string>UIInterfaceOrientationPortrait</string>
    <string>UIInterfaceOrientationLandscapeLeft</string>
    <string>UIInterfaceOrientationLandscapeRight</string>
  </array>
  <key>UIRequiresFullScreen</key><true/>
  <key>UIApplicationSceneManifest</key>
  <dict>
    <key>UIApplicationSupportsMultipleScenes</key><false/>
    <key>UISceneConfigurations</key>
    <dict>
      <key>UIWindowSceneSessionRoleApplication</key>
      <array>
        <dict>
          <key>UISceneConfigurationName</key><string>Slint</string>
          <key>UISceneDelegateClassName</key><string>SlintWindowSceneDelegate</string>
        </dict>
      </array>
    </dict>
  </dict>
  <key>CADisableMinimumFrameDurationOnPhone</key><true/>
  <key>LSApplicationCategoryType</key><string>public.app-category.video</string>
  <key>UIFileSharingEnabled</key><true/>
  <key>LSSupportsOpeningDocumentsInPlace</key><true/>
  <key>NSPhotoLibraryUsageDescription</key><string>CipCit imports the clips you pick.</string>
  <key>NSPhotoLibraryAddUsageDescription</key><string>CipCit saves your finished videos to Photos.</string>
  <key>NSMicrophoneUsageDescription</key><string>CipCit records voice-over and the sound of your videos.</string>
  <key>NSCameraUsageDescription</key><string>CipCit records video clips for your project.</string>
  <key>NSHumanReadableCopyright</key><string>AGPL-3.0-or-later. See THIRD_PARTY_NOTICES.md.</string>
</dict>
</plist>
PLIST

codesign --force --sign - "$app/Frameworks/SherpaOnnxC.framework"
codesign --force --sign - "$app"
echo "Bundled $app"
