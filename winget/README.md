# winget package - therealMKD.yt-msd

**AI generated file, for my model's reference**

This folder is the local copy of the manifests submitted to
[microsoft/winget-pkgs](https://github.com/microsoft/winget-pkgs). It is kept here so the
manifests, the release they point at, and this repo's own privacy policy stay in one place and
get reviewed together.

| | |
| --- | --- |
| Package identifier | `therealMKD.yt-msd` |
| Moniker | `yt-msd` |
| Publisher | `therealMKD` |
| Current submission | `manifests/t/therealMKD/yt-msd/4.2/` |
| Open pull request | [microsoft/winget-pkgs#459588](https://github.com/microsoft/winget-pkgs/pull/459588), on branch `therealMKD.yt-msd-3.2-7cbe396d-71fe-4214-931b-50cafc859b1c` of `therealMKD/winget-pkgs` (submitted as 3.2, revised to 3.4, carrying 4.1 from the privacy-policy revision onward, and carrying 4.2 once the folder below is pushed to it) |
| Privacy policy | `PRIVACY.md` at the root of this repository, published as `PrivacyUrl` in the default-locale manifest |

`3.4/` and `4.1/` are the revisions that were reviewed before and after the privacy-policy request; they are
kept for the history of the submission only. **Only one version folder goes into a new-package PR** - at the
moment that is `4.2/`, and on the PR branch `3.4/` and `4.1/` are deleted so that `4.2/` is the only folder
under `manifests/t/therealMKD/yt-msd/`. The PR title must read `New package: therealMKD.yt-msd
version 4.2`, and `PRIVACY.md` must exist at the root of `main` for the `PrivacyUrl` to resolve.


## What a submission needs to carry

- **Three files per version**, named `<id>.yaml`, `<id>.installer.yaml`, `<id>.locale.en-US.yaml`,
  all three agreeing on `PackageIdentifier` and `PackageVersion`, in a folder named after the version.
- **`PrivacyUrl` in the default-locale manifest.** Repository policy
  [1.5 / 1.5.1](https://learn.microsoft.com/windows/package-manager/package/windows-package-manager-policies#151)
  requires a product privacy policy whenever the product accesses, collects or transmits personal
  information, and the submission must link it. yt-msd sends searches to YouTube, asks three album-art
  services about artist and title, asks GitHub for newer versions, and moves files across the local
  network - so 1.5 applies. `PRIVACY.md` covers all four, and `PrivacyUrl` points at it.
- **`Dependencies.PackageDependencies` naming `yt-dlp.yt-dlp`.** yt-msd does not bundle yt-dlp and
  cannot search or download without it, so the existing WinGet package is declared as a dependency at
  the root of the installer manifest (a root-level `Dependencies` applies to every installer in the
  file). `GUI Source Code/yt_msd/ytdlp/install.py` keeps the same id in `YTDLP_WINGET_ID`, and
  `winget show --id yt-dlp.yt-dlp` confirms the id resolves in the public source.
- **No dependency for ffmpeg, because ffmpeg is inside the installer.** `build_gui_exe.py`
  (`ffmpeg_pair()`) collects a real `ffmpeg.exe` + `ffprobe.exe` pair on the build machine and carries
  it into the one-folder build, so an installed copy ends up with both files in
  `%LOCALAPPDATA%\Programs\yt-msd\_internal` (139 MB each in 4.1). `yt_msd/audio/probe.py` runs that
  bundled pair, `yt_msd/ytdlp/runner.py` and `yt_msd/ytdlp/batch.py` pass yt-dlp a `--ffmpeg-location`
  pointing at it, and the bootstrap `build_gui_exe.py` writes into the entry script puts that folder on
  `PATH`. Having ffmpeg on the **build** machine is a build-time need
  (`requirements-build.txt`), not an end-user one, so nothing is declared for it. If bundling ever
  stops, the package to name is `Gyan.FFmpeg` - the ffmpeg package in the public source, 9.1 as of
  2026-12-14 - and the `Description` and `PRIVACY.md` have to change with it.
- **A description that says what the product really does with yt-dlp and with ffmpeg.** Repository
  policy
  [1.1](https://learn.microsoft.com/windows/package-manager/package/windows-package-manager-policies#11-distinct-function--value-accurate-representation)
  is accurate representation, and two claims in the submitted description were wrong. yt-dlp is not
  merely "already installed on your system" - yt-msd installs it through WinGet when it is absent and
  checks for and applies a newer one on each start, which `GUI Source Code/README.md` records and the
  `Description` now discloses along with the manual "Update with Winget" button. And ffmpeg is not
  something the user has to install at all - it ships inside this installer. `PRIVACY.md` sections 4.3
  and 9 and the "Downloading fails" troubleshooting note in `GUI Source Code/README.md` were corrected
  to say the same thing, because the reviewers read the product documentation as well as the manifest.
- **An installer hash that matches the release asset.** GitHub reports the SHA-256 of every release
  asset in the `digest` field of the releases API, and it is the real hash of the file:

  ```powershell
  Invoke-RestMethod https://api.github.com/repos/therealMKD/yt-msd/releases/tags/RELEASE-4.1 |
    ForEach-Object { $_.assets } |
    Where-Object name -eq 'yt-msd-setup.exe' |
    Select-Object name, size, digest, browser_download_url
  ```

  Verified on 2026-12-13: `GUI Source Code/yt-msd-setup.exe` in the working tree is the RELEASE-4.1
  build, and `Get-FileHash` of it returns exactly the `AE91DA77…1AC342` digest GitHub reports for
  that release's asset - which is the value the installer manifest carries.

  **For 4.2, built 28 Dec 2026 on this machine with `python build_gui_exe.py all`:**
  `Get-FileHash GUI Source Code\yt-msd-setup.exe` returns
  `A932D0039718F07652BA836D8222FEA5C9D2F1AF0DA33F005EEF842EF5338BD3` (155.4 MB), and that is what
  `4.2/therealMKD.yt-msd.installer.yaml` carries. The hash is of *this file*, so the release must
  publish *this file*: rebuild it, or build it on another machine or at another time, and the digest
  changes - `yt-msd-gui.exe` carries a timestamped PyInstaller build inside it, so nothing about the
  hash is reproducible. Check it against the API after publishing, and re-run `winget validate` if
  they disagree.

## Rebuilding a manifest for a new release

1. Publish the release, and read the installer URL and the `digest` out of the API call above.
2. Copy the current version folder to one named after the new version.
3. Change `PackageVersion` in **all three** files, `InstallerUrl` and `InstallerSha256` (uppercase,
   no `sha256:` prefix) in the installer manifest, and `ReleaseNotesUrl` in the locale manifest.
4. Validate locally, from the folder that holds the version folders:

   ```powershell
   winget validate --manifest .\4.2
   ```

5. Test the install end to end: `winget install --manifest .\4.2` - which now installs `yt-dlp.yt-dlp`
   first when it is missing, because it is a declared dependency. Then confirm the bundled pair is
   still being carried:
   `Get-ChildItem "$env:LOCALAPPDATA\Programs\yt-msd\_internal" -Filter ff*.exe` should list
   `ffmpeg.exe` and `ffprobe.exe`. That listing is what justifies ffmpeg staying out of `Dependencies`.
6. Copy the new version folder into `manifests/t/therealMKD/yt-msd/` on the PR branch of the fork,
   commit, and push. For a **new** package the whole submission stays in that one open PR; when the
   version changes, the folder name changes with it and the PR title should be edited to match
   (`New package: therealMKD.yt-msd version 4.2`).

The installer needs no silent-switch guesswork: it is an Inno Setup package whose `[Code]` uses
`SuppressibleMsgBox` throughout, so `/VERYSILENT /SUPPRESSMSGBOXES /NORESTART` never blocks waiting
for a click - which is what a winget install requires. `UpgradeBehavior: uninstallPrevious` is there
because the installer replaces a running copy only after asking it to close, and
`ProductCode: yt-msd_is1` is the uninstall registry key name the Inno `AppId` (`yt-msd`) produces.
