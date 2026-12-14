# winget package - therealMKD.yt-msd

This folder is the local copy of the manifests submitted to
[microsoft/winget-pkgs](https://github.com/microsoft/winget-pkgs). It is kept here so the
manifests, the release they point at, and this repo's own privacy policy stay in one place and
get reviewed together.

| | |
| --- | --- |
| Package identifier | `therealMKD.yt-msd` |
| Moniker | `yt-msd` |
| Publisher | `therealMKD` |
| Current submission | `manifests/t/therealMKD/yt-msd/4.1/` |
| Open pull request | [microsoft/winget-pkgs#459588](https://github.com/microsoft/winget-pkgs/pull/459588), on branch `therealMKD.yt-msd-3.2-7cbe396d-71fe-4214-931b-50cafc859b1c` of `therealMKD/winget-pkgs` (submitted as 3.2, revised to 3.4, and carrying 4.1 from the privacy-policy revision onward) |
| Privacy policy | `PRIVACY.md` at the root of this repository, published as `PrivacyUrl` in the default-locale manifest |

`3.4/` is the revision that was reviewed before the privacy-policy request; it is kept for the
history of the submission only. **Only one version folder goes into a new-package PR** - at the
moment that is `4.1/`, and on the PR branch `3.4/` is deleted so that `4.1/` is the only folder
under `manifests/t/therealMKD/yt-msd/`. The PR title must read `New package: therealMKD.yt-msd
version 4.1`, and `PRIVACY.md` must exist at the root of `main` for the `PrivacyUrl` to resolve.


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
- **A description that says what the product really does with yt-dlp.** Repository policy
  [1.1](https://learn.microsoft.com/windows/package-manager/package/windows-package-manager-policies#11-distinct-function--value-accurate-representation)
  is accurate representation, so the default-locale `Description` must not say yt-dlp is merely
  "already installed on your system": `GUI Source Code/README.md` records that yt-msd installs yt-dlp
  through WinGet when it is absent and checks for and applies a newer yt-dlp on each start. Both of
  those are disclosed in the `Description`, together with the manual "Update with Winget" button.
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

## Rebuilding a manifest for a new release

1. Publish the release, and read the installer URL and the `digest` out of the API call above.
2. Copy the current version folder to one named after the new version.
3. Change `PackageVersion` in **all three** files, `InstallerUrl` and `InstallerSha256` (uppercase,
   no `sha256:` prefix) in the installer manifest, and `ReleaseNotesUrl` in the locale manifest.
4. Validate locally, from the folder that holds the version folders:

   ```powershell
   winget validate --manifest .\4.1
   ```

5. Test the install end to end: `winget install --manifest .\4.1`.
6. Copy the new version folder into `manifests/t/therealMKD/yt-msd/` on the PR branch of the fork,
   commit, and push. For a **new** package the whole submission stays in that one open PR; when the
   version changes, the folder name changes with it and the PR title should be edited to match
   (`New package: therealMKD.yt-msd version 4.1`).

The installer needs no silent-switch guesswork: it is an Inno Setup package whose `[Code]` uses
`SuppressibleMsgBox` throughout, so `/VERYSILENT /SUPPRESSMSGBOXES /NORESTART` never blocks waiting
for a click - which is what a winget install requires. `UpgradeBehavior: uninstallPrevious` is there
because the installer replaces a running copy only after asking it to close, and
`ProductCode: yt-msd_is1` is the uninstall registry key name the Inno `AppId` (`yt-msd`) produces.
