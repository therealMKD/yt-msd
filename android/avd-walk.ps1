<#
.SYNOPSIS
    Walks the phone app on a running emulator and writes down what each page says.

.DESCRIPTION
    Installs the debug build, opens the app, and presses the same controls a person presses - Sync, Add
    Chain, Scan, a found chain, Connect, the chain card, Pause, Settings, Force Sync, a row in the list,
    Take, the playbar, and the phone's Back - stopping at each one to take the screen and the words the
    screen is showing. Nothing here decides what is right and what is wrong: it writes the screens to a
    folder, prints the words, and the reading is done from those. The page checks a build must not get
    wrong are in app/src/test; this is the same build running as an app on a screen.

    Four things about driving a screen from outside the app are written in here, because they bite every
    time a person drives a phone from a PC:

      - A page's words come out of the accessibility tree, and buttons are shown in capitals. A press for
        "Sync" is looked for as "SYNC", spaces and all, and an icon's name (its content-desc) counts as
        its words.
      - A keyboard is a window of its own, and a screen with a keyboard on it is never idle: uiautomator
        will not read it. Escape (keyevent 111) puts the keyboard away without moving off the page. Back
        (keyevent 4) closes the keyboard as well, and then leaves the page - which is the phone's own
        rule, and why Back is pressed last on a page.
      - Typing goes through the keyboard, and a keyboard fed keystrokes from outside the app drops
        leading characters. So the name typed here has no spaces in it.
      - A field keeps what it holds. Scan's found chain fills the fields with what the host said, and a
        press of that row fills them again, so words are only typed into a page that is empty.

    Screens go to %TEMP%\ytmsd-avd as NN-name.png and NN-name.xml. The running account of the walk is the
    newest walk-*.txt there.

.PARAMETER Device
    The emulator to drive. Default emulator-5554.

.PARAMETER ChainName
    The name to type for a chain typed by hand. No spaces (see above).

.PARAMETER Code
    The chain's sync code, as the hosting PC's card shows it.

.PARAMETER Host
    The address the phone dials. 10.0.2.2 is the PC the emulator runs on.

.EXAMPLE
    pwsh -NoProfile -ExecutionPolicy Bypass -File android/avd-walk.ps1
#>
param(
    [string]$Device = "emulator-5554",
    [string]$ChainName = "Christian",
    [string]$Code = "0420",
    [string]$Host = "10.0.2.2"
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
$root = Split-Path -Parent $PSCommandPath
$sdk = (Get-Content -LiteralPath (Join-Path $root "local.properties") |
    Select-String '^sdk.dir=(.*)$').Matches[0].Groups[1].Value
$sdk = $sdk -replace '\\:', ':' -replace '\\\\', '\'
$adb = Join-Path $sdk "platform-tools\adb.exe"
$pkg = "mkd.ytmsd.phone"
# BUILD PERFORMANCE: Build output is redirected outside OneDrive (see app/build.gradle.kts).
$apk = Join-Path $env:LOCALAPPDATA "yt-msd-build\app\outputs\apk\debug\app-debug.apk"
if (-not (Test-Path $apk)) {
    # Fallback for machines without LOCALAPPDATA redirect
    $apk = Join-Path $root "app/build/outputs/apk/debug/app-debug.apk"
}
$out = Join-Path $env:TEMP "ytmsd-avd"
New-Item -ItemType Directory -Force -Path $out | Out-Null
$log = Join-Path $out ("walk-" + (Get-Date -Format "yyyyMMdd-HHmmss") + ".txt")
Set-Content -LiteralPath $log -Value ("yt-msd phone walk on " + $Device + " - " + (Get-Date))
trap {
    Add-Content -LiteralPath $log -Value ("STOPPED: " + $_.Exception.Message +
        " (line " + $_.InvocationInfo.ScriptLineNumber + ")")
    break
}
Write-Host "walking $Device - the screens and this account go to $out"

function Say([string]$line) { Add-Content -LiteralPath $log -Value $line; Write-Host $line }
function Adb([string[]]$rest) { & $adb -s $Device @rest }
function Shell([string]$command) { Adb @("shell", $command) | Out-Null }
function Label([string]$text) { ("" + $text -replace '\s', '').ToUpper() }
function Center([object]$node) {
    $b = [regex]::Matches($node.bounds, '-?\d+') | ForEach-Object { [int]$_.Value }
    return ,@(([int](($b[0] + $b[2]) / 2)), ([int](($b[1] + $b[3]) / 2)))
}

# The screen's words and a picture of it. The keyboard is put away first, then the screen is read until
# it says something - a screen in the middle of a change answers with nothing.
function Dump([string]$name) {
    Shell "input keyevent 111"
    $nodes = @()
    for ($try = 1; $try -le 5 -and $nodes.Count -eq 0; $try++) {
        Shell "uiautomator dump /sdcard/ui.xml"
        $xml = (Adb @("exec-out", "cat", "/sdcard/ui.xml")) -join ""
        $nodes = @([xml]$xml).SelectNodes("//node")
        Start-Sleep -Seconds 2
    }
    if ($nodes.Count -eq 0) { Say "--- $name : the screen gave nothing to read"; return ,@() }
    $xml | Set-Content -LiteralPath (Join-Path $out "$name.xml")
    & cmd /c "`"$adb`" -s $Device exec-out screencap -p > `"$out\$name.png`""
    Say "--- $name"
    foreach ($n in $nodes) {
        $words = "" + $n.text
        if ($n.'content-desc') { $words += " {" + $n.'content-desc' + "}" }
        if ($words) { Say ("    [" + $n.class.Split('.')[-1] + "] " + ($words -replace "`n", '\n')) }
    }
    return ,$nodes
}

function Tap([object]$nodes, [string]$label) {
    $want = Label $label
    $node = @($nodes | Where-Object { (Label $_.text) -eq $want -or (Label $_.'content-desc') -eq $want }) |
        Select-Object -First 1
    if (-not $node) {
        $node = @($nodes | Where-Object {
            (Label $_.text) -like "*$want*" -or (Label $_.'content-desc') -like "*$want*"
        }) | Select-Object -First 1
    }
    if (-not $node) { Say "    (no control saying '$label' on this screen)"; return }
    $xy = Center $node
    Say ("    tap [" + ($node.text -replace "`n", '\n') + "] at " + ($xy -join ","))
    Shell ("input tap " + ($xy -join " "))
    Start-Sleep -Seconds 2
}

function Field([object]$nodes, [int]$which) {
    $edits = @($nodes | Where-Object { $_.class -like "*EditText" })
    if ($which -gt $edits.Count) { Say "    (no field number $which on this screen)"; return }
    $xy = Center $edits[$which - 1]
    Shell ("input tap " + ($xy -join " "))
    Start-Sleep -Milliseconds 900
}

# `Type` is Get-Content in every PowerShell, so this is named for what it does.
function TypeWords([string]$text) {
    Shell ("input text '" + ($text -replace ' ', '%s') + "'")
    Start-Sleep -Milliseconds 700
}

if (-not (Test-Path -LiteralPath $apk)) { throw "no debug build at $apk - run gradlew :app:assembleDebug first" }
Say "install $(Split-Path -Leaf $apk)"
Adb @("install", "-r", $apk) | ForEach-Object { Say "    $_" }
Shell "svc power stayon true"
Shell "wm dismiss-keyguard"
Shell "pm clear $pkg"
Start-Sleep -Seconds 2
Shell "am start -n $pkg/.MainActivity"
Start-Sleep -Seconds 6

$nodes = Dump "01-player"
Tap $nodes "Sync"
$nodes = Dump "02-sync"
Tap $nodes "Add Chain"
$nodes = Dump "03-add-chain"
Say "    Scan: a found chain pressed fills the fields with what the host said about itself"
Tap $nodes "Scan"
Start-Sleep -Seconds 22
$nodes = Dump "04-scan"
$found = @($nodes | Where-Object {
    $_.class -like "*Button" -and $_.text -and (Label $_.text) -ne "SCAN" -and (Label $_.text) -ne "CONNECT"
})
if ($found.Count -gt 0) {
    Tap $nodes $found[0].text
    $nodes = Dump "05-found"
} else {
    Say "    (nothing found to press - typing the chain by hand: $ChainName, $Code, $Host)"
    Field $nodes 1; TypeWords $ChainName
    Field $nodes 2; TypeWords $Code
    Field $nodes 3; TypeWords $Host
    $nodes = Dump "05-typed"
}
Tap $nodes "Connect"
Start-Sleep -Seconds 8
$nodes = Dump "06-card"
Tap $nodes "Pause Sync"
$nodes = Dump "07-pause-sheet"
Tap $nodes "Forever"
Start-Sleep -Seconds 3
$nodes = Dump "08-paused"
Say "    Settings, then the 128k row: the card's own line says the shape the chain keeps"
Shell "input keyevent 4"
Start-Sleep -Seconds 2
$nodes = Dump "09-player"
Tap $nodes "Settings"
$nodes = Dump "10-settings"
Tap $nodes "128K COPIES"
Shell "input keyevent 4"
Start-Sleep -Seconds 2
$nodes = Dump "11-player-after-setting"
Tap $nodes "Sync"
$nodes = Dump "12-sync-page"
Tap $nodes "Resume Sync"
Tap $nodes "Force Sync"
Start-Sleep -Seconds 25
$nodes = Dump "13-forcing"
Say "    what the phone has"
Adb @("shell", "run-as", $pkg, "sh", "-c", "ls -l files/yt-msd/chains/*/") | ForEach-Object { Say "      $_" }
$track = @($nodes | Where-Object { $_.text -like "*.mp3*" }) | Select-Object -First 1
if ($track) {
    Say "    tap row $($track.text)"
    $xy = Center $track
    Shell ("input tap " + ($xy -join " "))
    Start-Sleep -Seconds 2
    $nodes = Dump "14-chosen"
    Tap $nodes "Take"
    Start-Sleep -Seconds 30
    $nodes = Dump "15-taken"
    Tap $nodes "Play / Pause"
    Start-Sleep -Seconds 4
    $nodes = Dump "16-playing"
    Tap $nodes "Next track"
    Start-Sleep -Seconds 3
    $nodes = Dump "17-next"
} else {
    Say "    (no file row to press yet - the cycle has more files to bring)"
}
Tap $nodes "Settings"
$nodes = Dump "18-settings"
Shell "input keyevent 4"
Start-Sleep -Seconds 2
$nodes = Dump "19-back"
Say "walk finished - screens and this account in $out"

