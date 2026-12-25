#!/usr/bin/env bash
# The Microsoft Store package of the JavaFX app (#166): package.sh's app image packed as an MSIX with
# makeappx, under the Store identity (Partner Center > Product identity; it lives here, in the manifest
# below, the one 0.4.0 shipped with). The Store signs it, so it is unsigned here and will not sideload as is.
#   VERSION (default 0.6.0): must be above the last Store submission; MSIX wants four parts, .0 is added.
#   Needs the Windows 10 SDK (makeappx). The tiles are icons/*.png (./gradlew :tools:icon renders them, committed).
set -euo pipefail
cd "$(dirname "$0")"
VERSION=${VERSION:-0.6.0}

APPX_ASSETS=icons

MAKEAPPX=$(ls -d "/c/Program Files (x86)/Windows Kits/10/bin/"10.*/x64/makeappx.exe 2>/dev/null | sort -V | tail -1)
[ -n "$MAKEAPPX" ] || { echo "makeappx not found: install the Windows 10 SDK" >&2; exit 1; }

VERSION=$VERSION bash package.sh
OUT=build/package
STAGE=$OUT/msix
rm -rf "$STAGE" && mkdir -p "$STAGE/assets"
cp -r "$OUT/StratumChroma/." "$STAGE/"
cp "$APPX_ASSETS"/*Logo.png "$STAGE/assets/"

# The Store manifest (0.4.0's), with the Java launcher at the root and .scproj opening in the app.
cat > "$STAGE/AppxManifest.xml" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<Package
   xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10"
   xmlns:uap="http://schemas.microsoft.com/appx/manifest/uap/windows10"
   xmlns:rescap="http://schemas.microsoft.com/appx/manifest/foundation/windows10/restrictedcapabilities">
  <Identity Name="PortableCreator.StratumChroma"
    ProcessorArchitecture="x64"
    Publisher='CN=0D5B4605-CE53-4469-B28C-10C68C8116CD'
    Version="$VERSION.0" />
  <Properties>
    <DisplayName>StratumChroma</DisplayName>
    <PublisherDisplayName>PortableCreator</PublisherDisplayName>
    <Description>StratumChroma — turn images into layered, color-swapped 3D prints</Description>
    <Logo>assets\\StoreLogo.png</Logo>
  </Properties>
  <Resources>
    <Resource Language="en-US" />
  </Resources>
  <Dependencies>
    <!-- Partner Center refuses an .msix for Windows 1803 (10.0.17134) or older; 0.4.0's 14316 passed as an .appx. -->
    <TargetDeviceFamily Name="Windows.Desktop" MinVersion="10.0.17763.0" MaxVersionTested="10.0.26100.0" />
  </Dependencies>
  <Capabilities>
    <rescap:Capability Name="runFullTrust"/>
  </Capabilities>
  <Applications>
    <Application Id="StratumChroma" Executable="StratumChroma.exe" EntryPoint="Windows.FullTrustApplication">
      <uap:VisualElements
       BackgroundColor="transparent"
       DisplayName="StratumChroma"
       Square150x150Logo="assets\\Square150x150Logo.png"
       Square44x44Logo="assets\\Square44x44Logo.png"
       Description="StratumChroma — turn images into layered, color-swapped 3D prints">
        <uap:DefaultTile Wide310x150Logo="assets\\Wide310x150Logo.png" />
      </uap:VisualElements>
      <Extensions>
        <uap:Extension Category="windows.fileTypeAssociation">
          <uap:FileTypeAssociation Name="scproj">
            <uap:DisplayName>StratumChroma project</uap:DisplayName>
            <uap:SupportedFileTypes>
              <uap:FileType>.scproj</uap:FileType>
            </uap:SupportedFileTypes>
          </uap:FileTypeAssociation>
        </uap:Extension>
      </Extensions>
    </Application>
  </Applications>
</Package>
EOF

MSIX=$OUT/StratumChroma-$VERSION-x64.msix
# MSYS would turn /o into a path: makeappx takes -o too, and no argument here is converted.
MSYS2_ARG_CONV_EXCL="*" "$MAKEAPPX" pack -o -d "$(cygpath -w "$STAGE")" -p "$(cygpath -w "$MSIX")" | tail -1
du -sh "$MSIX"
