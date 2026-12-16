# One ADB session, owner profile only. No polling, database writes or persistent service.
param([Parameter(Mandatory)][string]$Serial)
$ErrorActionPreference = 'Stop'
$adb = (Get-Command adb.exe).Source
$cli = '/data/adb/modules/zygisk_lsposed/lspctl'
$lastAttempt = ''

function Invoke-DeviceShell([string]$Command) {
    $lines = & $adb -s $Serial shell $Command
    if ($LASTEXITCODE -ne 0) { throw "ADB command failed ($LASTEXITCODE)" }
    return ($lines -join "`n").Trim()
}

function Read-LspState([string]$Query, [switch]$AllowMissing) {
    $lines = & $adb -s $Serial shell "su -c 'timeout 10 $cli --json $Query'"
    $reply = ($lines -join '') | ConvertFrom-Json
    if ($AllowMissing -and $reply.error.code -eq 'MODULE_NOT_FOUND') { return $null }
    if (!$reply.ok -or $LASTEXITCODE -ne 0) { throw "LSPosed query failed: $($reply.error.code)" }
    return $reply.data
}

function Read-Scope {
    $result = Read-LspState 'scope list --user=0 io.mo.xatype'
    if ($result.modulePackageName -ne 'io.mo.xatype') { throw 'Unexpected module' }
    $names = @($result.scope | Where-Object userId -eq 0 | Select-Object -ExpandProperty packageName | Sort-Object)
    if ('com.xiaomi.type' -notin $names -or 'com.miui.phrase' -notin $names) { throw 'Check the module scope' }
    return $names -join ','
}

function Invoke-CacheRepair([string]$SourcePid, [int]$Build, [string]$Ticket) {
    if ((Invoke-DeviceShell 'pidof io.mo.xatype') -ne $SourcePid) { return }
    if ((Invoke-DeviceShell 'am get-current-user') -ne '0') { return }
    $apk = (Invoke-DeviceShell 'pm path --user 0 io.mo.xatype') -replace '^package:', ''
    if ($apk -notmatch '^/data/app/[^ ]+/io\.mo\.xatype-[^/]+/base\.apk$' -or $apk -eq $script:lastAttempt) { return }
    $info = Invoke-DeviceShell 'cmd package list packages --user 0 --show-versioncode io.mo.xatype'
    if ($info -notmatch "(?m)^package:io\.mo\.xatype versionCode:$Build\s*$") { return }
    $status = Read-LspState 'status'
    if ($status.versionCode -ne 7954 -or !$status.daemonRunning -or !$status.developerMode -or $status.safeMode) {
        throw 'Requires LSPosed 7954 with developer mode enabled and safe mode off'
    }
    $before = Read-LspState 'module show io.mo.xatype' -AllowMissing
    $scope = $null
    if ($before) {
        if ($before.packageName -ne 'io.mo.xatype' -or !($before.users | Where-Object { $_.userId -eq 0 -and $_.enabled })) { return }
        if (!$before.apkPath -or $before.apkPath -eq $apk -or $before.versionCode -gt $Build) { return }
        $scope = Read-Scope
    }
    # A missing registry entry is also possible after replacement. Only restore a flag
    # that was enabled immediately before this command. Run the pair in one shell.
    $approval = Invoke-DeviceShell "content call --user 0 --uri content://io.mo.xatype.logprovider --method claim_cache_repair --arg $Ticket"
    if ($approval -notmatch 'approved=true\b') { Write-Output 'Request expired or cancelled'; return }
    $script:lastAttempt = $apk
    $toggle = @'
su -c '
ctl=/data/adb/modules/zygisk_lsposed/lspctl
restore() { timeout 10 $ctl --json module enable --user=0 io.mo.xatype || timeout 10 $ctl --json module enable --user=0 io.mo.xatype; }
reply=$(timeout 10 $ctl --json module disable --user=0 io.mo.xatype) || exit 2
case "$reply" in
    *\"changed\":true*) trap restore EXIT ;;
    *) echo unchanged; exit 0 ;;
esac
restore || exit 3
trap - EXIT
'
'@
    $result = Invoke-DeviceShell ($toggle.Replace("`r",''))
    if ($result -eq 'unchanged') { Write-Output 'Module was already disabled'; return }
    $after = Read-LspState 'module show io.mo.xatype'
    if ($after.packageName -ne 'io.mo.xatype' -or $after.apkPath -ne $apk -or $after.versionCode -ne $Build -or
        !($after.users | Where-Object { $_.userId -eq 0 -and $_.enabled })) { throw 'Check module re-enable and APK path' }
    $newScope = Read-Scope
    if ($scope -and $scope -ne $newScope) { throw 'Module scope changed' }
    $restart = @'
su -c '
saved=$(settings --user 0 get secure default_input_method)
am force-stop --user 0 com.miui.phrase || exit 4
am force-stop --user 0 com.xiaomi.type || exit 5
sleep 1
case "$saved" in
    com.xiaomi.type/*)
        if [ "$(settings --user 0 get secure default_input_method)" != "$saved" ]; then
            ime enable "$saved" && ime set "$saved" || exit 6
        fi ;;
esac
'
'@
    Invoke-DeviceShell ($restart.Replace("`r",''))
    # Recreate the foreground settings window to bind the IME again. Do not steal focus.
    $focus = Invoke-DeviceShell 'dumpsys window | grep mCurrentFocus'
    if ($focus -match 'u0 io\.mo\.xatype/') {
        Invoke-DeviceShell 'am start --user 0 --activity-clear-top -n io.mo.xatype/.ui.MainActivity'
    }
    # Start the provider without requesting any clipboard rows.
    Invoke-DeviceShell 'content gettype --uri content://miui.phrase/ --user 0'
    Invoke-DeviceShell 'sleep 2; pidof com.xiaomi.type && pidof com.miui.phrase'
    Write-Output "Refreshed io.mo.xatype build $Build. Scope: $newScope"
}

$start = Invoke-DeviceShell 'date +%s'
Write-Output "Listening on $Serial until ADB disconnects"
& $adb -s $Serial logcat -v brief -T "$start.000" 'XatypeRepair:I' '*:S' | ForEach-Object {
    if ($_ -match '^I/XatypeRepair\(\s*(\d+)\): check (\d+) ([0-9a-f-]{36})$') {
        try { Invoke-CacheRepair $Matches[1] $Matches[2] $Matches[3] }
        catch { Write-Warning $_.Exception.Message }
    }
}
