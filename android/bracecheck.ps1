param([string]$Path)
$all = Get-Content -LiteralPath $Path
$d = 0
$inBlock = $false
$out = @()
for ($k = 1; $k -le $all.Count; $k++) {
    $raw = $all[$k - 1]
    $t = $raw
    if ($inBlock) {
        $end = $t.IndexOf('*/')
        if ($end -ge 0) { $t = $t.Substring($end + 2); $inBlock = $false } else { $t = '' }
    }
    $t = $t -replace '/\*', ''
    if ($raw.Contains('/*') -and -not $raw.Contains('*/')) { $inBlock = $true }
    $t = [regex]::Replace($t, '"[^"]*"', '')
    $t = [regex]::Replace($t, "'[^']*'", '')
    $t = [regex]::Replace($t, '//.*$', '')
    $d += ([regex]::Matches($t, '\{')).Count - ([regex]::Matches($t, '\}')).Count
    if ($raw -match '^\s*(private |internal |override |open |)*fun ') {
        $out += ('{0,5} d{1,2} {2}' -f $k, $d, $raw.Trim().Substring(0, [Math]::Min(44, $raw.Trim().Length)))
    }
}
$out -join "`n"
"final depth $d"
