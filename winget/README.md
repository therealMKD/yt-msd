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
| Open pull request | the 4.2 **update** PR, from branch `therealMKD.yt-msd-4.2` (head `957a706`) of `therealMKD/winget-pkgs` against upstream `master`, titled `New version: therealMKD.yt-msd version 4.2` |
| Merged pull request | [microsoft/winget-pkgs#459588](https://github.com/microsoft/winget-pkgs/pull/459588), `New package: therealMKD.yt-msd version 4.1` - **merged**, on branch `therealMKD.yt-msd-3.2-7cbe396d-71fe-4214-931b-50cafc859b1c` (submitted as 3.2, revised to 3.4, carrying 4.1 from the privacy-policy revision onward). This is the reason `winget install therealmkd.yt-msd` resolves at all |
| Privacy policy | `PRIVACY.md` at the root of this repository, published as `PrivacyUrl` in the default-locale manifest |

`3.4/` and `4.1/` are kept here for the history of the submission only. **4.1 is merged and live in the
public source.** Once a package exists, every later release goes in as an **update** PR, and an update PR
differs from a new-package PR in two ways: it **adds only the new version folder and deletes nothing** -
upstream keeps every version it has ever accepted, so `4.1/` stays and `4.2/` is added beside it, whereas a
new-package PR carries one folder and nothing else - and the title convention is
`New version: therealMKD.yt-msd version 4.2`, not `New package:`. `PRIVACY.md` must still exist at the root
of `main` for the `PrivacyUrl` to resolve.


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
  Invoke-RestMethod https://api.github.com/repos/therealMKD/yt-msd/releases/tags/RELEASE-4.2 |
    ForEach-Object { $_.assets } |
    Where-Object name -eq 'yt-msd-setup.exe' |
    Select-Object name, size, digest, browser_download_url
  ```

  Verified against the published release on 2026-12-28: GitHub's `digest` for the `RELEASE-4.2` asset is
  `sha256:a932d0039718f07652ba836d8222fea5c9d2f1af0da33f005eef842ef5338bd3` at 162,897,677 bytes, and
  `Get-FileHash GUI Source Code\yt-msd-setup.exe` returns the same number for the file this machine built -
  so `4.2/therealMKD.yt-msd.installer.yaml` carries the hash of the file the `InstallerUrl` serves. The
  same held for 4.1: `AE91DA77…1AC342` was the working-tree file, GitHub's digest, and the value the merged
  installer manifest carries.

  The hash is of *this file*, so the release must publish *this file*: rebuild it, or build it on another
  machine or at another time, and the digest changes - `yt-msd-gui.exe` carries a timestamped PyInstaller
  build inside it, so nothing about the hash is reproducible. Check it against the API after publishing,
  and re-run `winget validate` if they disagree.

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
6. Copy the new version folder into `manifests/t/therealMKD/yt-msd/` on a branch of the fork, commit, and
   push. **Branch off the fork's own `master`, not off upstream `master`** - unless the fork has been synced
   first with the "Sync fork" button on the fork's page. A branch based on upstream history asks a fork that
   has never fetched upstream to accept the whole upstream delta: on 28 Dec 2026 that push was still
   enumerating objects past 1.1 million and was killed. Based on the fork's `master`, the same push carries
   one commit, one tree and three blobs, and GitHub still shows the correct PR diff - three added files -
   because it compares a pull request from its merge base forward.
7. Open the pull request against `microsoft/winget-pkgs` `master`. The link `git push` prints
   (`github.com/therealMKD/winget-pkgs/pull/new/<branch>`) points at the **fork's own** default branch and
   makes the wrong PR; the right one is:

   ```
   https://github.com/microsoft/winget-pkgs/compare/master...therealMKD:winget-pkgs:<branch>?expand=1&title=New%20version%3A%20therealMKD.yt-msd%20version%204.2
   ```

   Check `winget validate --manifest` passes before pushing, and leave the `winget install --manifest` box
   in the PR body unchecked unless that install was actually run.

`wingetcreate upgrade therealMKD.yt-msd` - installed on this machine - does all of the above from one
command: it reads the current version out of the public source, forks and branches, writes all three
manifests, hashes the installer it downloads, and opens the PR. It cannot start until the release URL
resolves, because the hash is the digest of what it downloads.

The installer needs no silent-switch guesswork: it is an Inno Setup package whose `[Code]` uses
`SuppressibleMsgBox` throughout, so `/VERYSILENT /SUPPRESSMSGBOXES /NORESTART` never blocks waiting
for a click - which is what a winget install requires. `UpgradeBehavior: uninstallPrevious` is there
because the installer replaces a running copy only after asking it to close, and
`ProductCode: yt-msd_is1` is the uninstall registry key name the Inno `AppId` (`yt-msd`) produces.
