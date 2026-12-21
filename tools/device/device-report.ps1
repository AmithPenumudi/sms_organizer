<#
  device-report.ps1 -- one pass of structural measurements on a real phone.

  Privacy: every provider query below asks for STRUCTURAL COLUMNS ONLY (_id,
  thread_id, read, and `date` in the section 1b probe). No message body, no
  snippet and no phone number is ever read, printed or written to a file by
  this script. Do not add a projection that returns `body`, `snippet` or
  `address`.

  Read-only on the phone's messages: nothing here writes, deletes, marks read or
  opens a thread. (Rows that would need that are refused in docs/07 section 7.2,
  not scripted.)

  The report starts with "== build and script identity ==": which build is on
  the phone and which copy of THIS script ran. A device row was lost twice
  (2026-12-17) because the build, or the copy of the script, was not what the row
  assumed, and nothing in the report said so. A report with no such section came
  from a copy that predates it.

  Usage, from the folder that holds adb.exe:

      .\device-report.ps1

  Writes device-report.txt (counts and timings) and shot-*.png beside itself.
#>

param(
  [string] $Adb  = ".\adb.exe",
  [string] $Pkg  = "app.smsorganizer.debug",
  [string] $Act  = "app.smsorganizer.MainActivity",
  [string] $Out  = "device-report.txt",
  [switch] $SkipShots
)

$ErrorActionPreference = "Stop"
$report = New-Object System.Collections.ArrayList
function Say([string] $line) {
  Write-Host $line
  [void] $report.Add($line)
}

# ---- 0. device -------------------------------------------------------------

$devices = & $Adb devices | Select-String -Pattern "\sdevice$"
if (-not $devices) { throw "No device in 'adb devices'. Unlock the phone and allow USB debugging." }
Say "device: $(($devices -join ', ').Trim())"
Say "taken : $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
Say ""

# ---- device-side scripts ---------------------------------------------------
# Every command that runs ON THE PHONE lives in one of these single-quoted
# here-strings and is pushed as a file, so the DEVICE shell does the quoting.
# Passing a --where with spaces through PowerShell -> adb -> sh does not survive;
# a file does. %NAME% tokens are replaced before the push. tools/device/
# test-device-scripts.sh extracts each `$Probe...` here-string, runs `sh -n` on
# it and runs it against fake `content`, `pm` and `dumpsys` commands.

# What is on the phone. Prints the platform's own lines and nothing else.
$ProbeIdentity = @'
#!/system/bin/sh
P=%PKG%
echo "## installed"
if pm list packages 2>/dev/null | grep -qx "package:$P"; then echo yes; else echo no; fi
echo "## version_code"
dumpsys package $P 2>/dev/null | grep -m1 'versionCode='
echo "## version_name"
dumpsys package $P 2>/dev/null | grep -m1 'versionName='
echo "## last_update"
dumpsys package $P 2>/dev/null | grep -m1 'lastUpdateTime='
echo "## signing"
dumpsys package $P 2>/dev/null | grep -m3 -i 'signatures'
echo "## end_identity"
'@

# Provider counts. ask() counts only `Row:` lines, so "No result found." is 0 and
# an error line is reported as ERROR, never as a plausible number (wc -l counted both).
$ProbeCounts = @'
#!/system/bin/sh
Q=/data/local/tmp/dr-query.out
ask() {
  if [ -n "$3" ]; then content query --uri "$1" --projection "$2" --where "$3" > $Q 2>&1
  else content query --uri "$1" --projection "$2" > $Q 2>&1; fi
  n=$(grep -c '^Row:' $Q)
  bad=$(grep -v '^Row:' $Q | grep -v '^No result found' | head -1)
  if [ "$n" -eq 0 ] && [ -n "$bad" ]; then echo "ERROR: $bad"; else echo "$n"; fi
}
C=content://mms-sms/conversations?simple=true
echo "## threads_total"
ask "$C" _id
echo "## threads_blank_snippet"
ask "$C" _id "snippet IS NULL OR snippet=''"
echo "## threads_zero_messages"
ask "$C" _id "message_count=0"
echo "## sms_total"
ask content://sms _id
echo "## sms_unread"
ask content://sms/inbox _id "read=0"
echo "## mms_total"
ask content://mms _id
rm -f $Q
echo "## blank_thread_ids"
content query --uri "$C" --projection _id --where "snippet IS NULL OR snippet=''"
echo "## zero_message_thread_ids"
content query --uri "$C" --projection _id --where "message_count=0"
echo "## sms_thread_ids"
content query --uri content://sms --projection thread_id
echo "## mms_thread_ids"
content query --uri content://mms --projection thread_id
echo "## end"
'@

# Row 2.8j-a: does this provider accept the bounded sub-select?
$ProbeSubselect = @'
#!/system/bin/sh
echo "## subselect_sms"
content query --uri content://sms --projection thread_id:_id:date --where "_id IN (SELECT _id FROM (SELECT _id, MAX(date) FROM sms WHERE thread_id IN (%IDS%) GROUP BY thread_id))"
echo "## subselect_mms"
content query --uri content://mms --projection thread_id:_id:date --where "_id IN (SELECT _id FROM (SELECT _id, MAX(date) FROM pdu WHERE thread_id IN (%IDS%) GROUP BY thread_id))"
echo "## end2"
'@

# Row 2.8l-a: how many rows do `sms` and `pdu` hold for ONE thread the provider lists with no messages?
# Only the two counts leave the phone; the projection is _id and no row is printed.
$ProbeZeroThread = @'
#!/system/bin/sh
T=%THREAD%
Q=/data/local/tmp/dr-thread.out
ask() {
  content query --uri "$1" --projection _id --where "thread_id=$T" > $Q 2>&1
  n=$(grep -c '^Row:' $Q)
  bad=$(grep -v '^Row:' $Q | grep -v '^No result found' | head -1)
  if [ "$n" -eq 0 ] && [ -n "$bad" ]; then echo "ERROR: $bad"; else echo "$n"; fi
}
echo "## zt_sms"
ask content://sms
echo "## zt_pdu"
ask content://mms
rm -f $Q
echo "## end3"
'@

# Pushes a device script, runs it, removes it, and returns the output lines.
function Invoke-DeviceScript([string] $name, [string] $body) {
  $path = Join-Path $PWD "$name.sh"
  $text = $body.Replace("`r`n", "`n").TrimEnd() + "`n"
  [IO.File]::WriteAllText($path, $text, (New-Object Text.UTF8Encoding $false))
  & $Adb push $path "/data/local/tmp/$name.sh" | Out-Null
  $out = & $Adb shell sh "/data/local/tmp/$name.sh"
  & $Adb shell rm -f "/data/local/tmp/$name.sh" | Out-Null
  Remove-Item $path -Force
  return ,$out
}

# Splits output on the "## name" markers into name -> list of lines.
function Split-Sections($lines) {
  $result = @{}
  $current = $null
  foreach ($line in $lines) {
    if ($line -match '^## (\w+)$') { $current = $Matches[1]; $result[$current] = New-Object System.Collections.ArrayList; continue }
    if ($current) { [void] $result[$current].Add($line) }
  }
  return $result
}

# ---- 0b. build and script identity (printed before any probe) --------------
# Answers "is what is on the phone, and the copy of this script that is running,
# what the device row assumes?" so a row is not lost to the wrong build or the
# wrong copy again. Anything this cannot get is printed as UNANSWERABLE.

function Get-ScriptCommit {
  $old = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  try {
    if (-not $PSScriptRoot) { return $null }
    if (-not (Get-Command git -ErrorAction SilentlyContinue)) { return $null }
    $c = & git -C $PSScriptRoot rev-parse --short HEAD 2>$null
    if ($LASTEXITCODE -ne 0 -or -not $c) { return $null }
    $dirty = & git -C $PSScriptRoot status --porcelain -- $PSCommandPath 2>$null
    return @{ Commit = "$c".Trim(); Modified = [bool] $dirty }
  } catch { return $null } finally { $ErrorActionPreference = $old }
}

$idSection = Split-Sections (Invoke-DeviceScript 'dr-identity' $ProbeIdentity.Replace('%PKG%', $Pkg))
function Line([string] $name) { ($idSection[$name] | Where-Object { $_.Trim().Length -gt 0 } | Select-Object -First 1) }
$installed = ((Line 'installed') -eq 'yes')

Say "== build and script identity =="
Say "package                 : $Pkg  $(if ($installed) { 'INSTALLED' } else { 'NOT INSTALLED' })"
if ($installed) {
  $vc = Line 'version_code'; $vn = Line 'version_name'; $lu = Line 'last_update'
  Say "version                 : $(if ($vn) { $vn.Trim() } else { 'UNANSWERABLE' }) / $(if ($vc) { ($vc.Trim() -split '\s+')[0] } else { 'UNANSWERABLE' })"
  Say "                          (declared in the build; every build so far declares the same, so these cannot tell builds apart)"
  Say "installed build stamp   : $(if ($lu) { $lu.Trim() } else { 'UNANSWERABLE: dumpsys printed no lastUpdateTime' })"
  Say "                          (when this build was last installed: compare with when the step you need was built)"
  $sig = @($idSection['signing'] | Where-Object { $_.Trim().Length -gt 0 })
  if ($sig.Count -gt 0) {
    foreach ($l in $sig) { Say "signing                 : $($l.Trim())" }
    Say "                          (the platform's own short id of the signing certificate; a build with a different id here cannot be installed over this one in place)"
  } else {
    Say "signing                 : UNANSWERABLE: dumpsys printed no signatures line on this Android version"
  }
} else {
  Say "version / signing       : UNANSWERABLE: the package is not installed, so every section that needs the app is NOT ASKED"
}

$scriptHash = 'UNANSWERABLE'
try { $scriptHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $PSCommandPath).Hash.Substring(0, 12).ToLower() } catch { }
Say "script file             : $(if ($PSCommandPath) { Split-Path -Leaf $PSCommandPath } else { 'UNANSWERABLE: not run from a file' })  sha256 $scriptHash"
Say "                          (compare with 'sha256sum tools/device/device-report.ps1' in a checkout; Windows line-ending conversion changes it, so a mismatch is not proof of a different script)"
$sc = Get-ScriptCommit
if ($sc) {
  Say "script commit           : $($sc.Commit)$(if ($sc.Modified) { '  (this file differs from that commit)' })"
} else {
  Say "script commit           : UNKNOWN - not run from a checkout"
}
Say "probes in this copy     : provider counts; preview cost; sub-select (row 2.8j-a); zero-message thread detail (row 2.8l-a); launch with SmsOrg/Perf lines (rows 2.8k-a, 2.8h-a)"
Say ""

# ---- 1. provider probe -----------------------------------------------------

$section = Split-Sections (Invoke-DeviceScript 'dr-counts' $ProbeCounts)
function Count([string] $name) {
  $v = ($section[$name] | Select-Object -First 1)
  if ($v -match '^\s*(\d+)\s*$') { return [int] $Matches[1] }
  return -1
}
function CountText([string] $name) {
  $n = Count $name
  if ($n -ge 0) { return "$n" }
  $v = ($section[$name] | Select-Object -First 1)
  return "UNANSWERABLE ($(if ($v) { "$v".Trim() } else { 'the probe printed nothing for it' }))"
}
function Ids([string] $name, [string] $col) {
  $out = New-Object System.Collections.Generic.List[int]
  foreach ($line in $section[$name]) {
    if ($line -match "$col=(\d+)") { $out.Add([int] $Matches[1]) }
  }
  return $out
}

$threadsTotal = Count 'threads_total'
$threadsBlank = Count 'threads_blank_snippet'
$threadsEmpty = Count 'threads_zero_messages'

Say "== provider =="
Say "probe ran to its end    : $(if ($section.ContainsKey('end')) { 'yes' } else { 'NO - the device script stopped early; every count below is suspect' })"
Say "threads total          : $(CountText 'threads_total')"
Say "threads blank snippet  : $(CountText 'threads_blank_snippet')"
Say "threads zero messages  : $(CountText 'threads_zero_messages')"
Say "sms rows               : $(CountText 'sms_total')"
Say "sms unread (inbox)     : $(CountText 'sms_unread')"
Say "mms rows               : $(CountText 'mms_total')"

# How many message rows live in the blank-snippet threads. This is the number of
# rows the cold open's preview derivation drags through SQLite when it uses the
# unbounded newestByThread queries (docs/07 section 3.23, TC-PERF-03). Step 2.8j
# bounds them; this number is what the unbounded read would return.
$blankIds = Ids 'blank_thread_ids' '_id'
$blankSet = New-Object System.Collections.Generic.HashSet[int]
foreach ($id in $blankIds) { [void] $blankSet.Add($id) }

$perThread = @{}
foreach ($name in @('sms_thread_ids', 'mms_thread_ids')) {
  foreach ($t in (Ids $name 'thread_id')) {
    if ($perThread.ContainsKey($t)) { $perThread[$t] = $perThread[$t] + 1 } else { $perThread[$t] = 1 }
  }
}
$rowsInBlank = 0
$biggestBlank = 0
foreach ($t in $blankSet) {
  if ($perThread.ContainsKey($t)) {
    $rowsInBlank += $perThread[$t]
    if ($perThread[$t] -gt $biggestBlank) { $biggestBlank = $perThread[$t] }
  }
}
Say ""
Say "== the cold-open preview cost =="
Say "blank threads counted  : $($blankSet.Count)"
Say "message rows in them   : $rowsInBlank      <- rows the unbounded query returns"
Say "biggest blank thread   : $biggestBlank rows"
Say "rows per preview       : $(if ($blankSet.Count -gt 0) { [math]::Round($rowsInBlank / $blankSet.Count, 1) } else { 'n/a' })  (1.0 would be the fix)"

# ---- 1a. one zero-message thread (row 2.8l-a, second half) -----------------
# The provider lists some threads that hold no message rows. Either they really
# are empty, or this app's reader is missing messages. Ask the provider directly
# for the rows of ONE such thread, by thread id, in each table. Only the two row
# counts are reported: no body, no address, no date, no id but the thread id.

Say ""
Say "== zero-message thread, rows by thread id (row 2.8l-a) =="
$zeroIds = Ids 'zero_message_thread_ids' '_id'
if ($threadsEmpty -lt 0) {
  Say "NOT ASKED: the zero-message count above is UNANSWERABLE"
} elseif ($zeroIds.Count -lt 1) {
  Say "NOT ASKED: this provider lists no thread with zero messages"
} else {
  $zt = $zeroIds[0]
  $zsec = Split-Sections (Invoke-DeviceScript 'dr-zero' $ProbeZeroThread.Replace('%THREAD%', "$zt"))
  Say "asked about thread id $zt (one of $threadsEmpty listed with zero messages)"
  $zsms = ($zsec['zt_sms'] | Select-Object -First 1)
  $zpdu = ($zsec['zt_pdu'] | Select-Object -First 1)
  Say "sms rows for it        : $(if ($zsms) { "$zsms".Trim() } else { 'UNANSWERABLE (the probe printed nothing)' })"
  Say "pdu rows for it        : $(if ($zpdu) { "$zpdu".Trim() } else { 'UNANSWERABLE (the probe printed nothing)' })"
  if ($zsms -match '^\s*0\s*$' -and $zpdu -match '^\s*0\s*$') {
    Say "reading                : both 0 - the thread really holds no messages"
  } elseif ($zsms -match '^\s*\d+\s*$' -and $zpdu -match '^\s*\d+\s*$') {
    Say "reading                : NON-ZERO - the provider lists no messages for this thread but its tables hold some; the app's reader is missing them"
  } else {
    Say "reading                : UNANSWERABLE - at least one of the two reads failed"
  }
}

# ---- 1b. does this provider accept the bounded sub-select? (row 2.8j-a) ----
# Step 2.8j replaces two unbounded reads with one sub-select per chunk, over the
# MMS table under its real name `pdu`. That it works is observed on one API 34
# emulator and nowhere else. These two queries ask THIS provider the same
# question. Only the ROW COUNT and any error line are recorded: the projection
# returns dates and ids, and neither is written to the report.

$busiest = ($perThread.GetEnumerator() | Sort-Object -Property Value -Descending | Select-Object -First 3 | ForEach-Object { $_.Key })
Say ""
Say "== sub-select, accepted or refused =="
Say "probe in this copy      : yes"
if ($busiest.Count -lt 1) {
  Say "NOT ASKED: no thread ids to ask about"
} else {
  $ids = ($busiest -join ',')
  $raw2 = Invoke-DeviceScript 'dr-subselect' $ProbeSubselect.Replace('%IDS%', $ids)
  $cur = $null
  $rows = @{}
  $errs = @{}
  foreach ($line in $raw2) {
    if ($line -match '^## (\w+)$') { $cur = $Matches[1]; $rows[$cur] = 0; $errs[$cur] = @(); continue }
    if (-not $cur) { continue }
    if ($line -match '^Row: ') { $rows[$cur] = $rows[$cur] + 1 }
    elseif ($line.Trim().Length -gt 0) { $errs[$cur] += $line.Trim() }
  }
  if (-not $rows.ContainsKey('end2')) {
    Say "NOT ANSWERED: the device script stopped before its end marker; the lines below are not an answer"
  }
  Say "asked about 3 threads (the three with the most rows)"
  foreach ($name in @('subselect_sms', 'subselect_mms')) {
    if ($errs.ContainsKey($name) -and $errs[$name].Count -gt 0) {
      Say "$name : REFUSED -- $($errs[$name][0])"
    } elseif (-not $rows.ContainsKey($name)) {
      Say "$name : NOT ASKED (the device script printed no section for it)"
    } else {
      Say "$name : $($rows[$name]) rows (3 or fewer means the sub-select is honoured)"
    }
  }
}

# ---- 2. launch timings -----------------------------------------------------

function Launch([string] $kind) {
  if ($kind -eq 'cold') { & $Adb shell am force-stop $Pkg | Out-Null }
  else { & $Adb shell input keyevent KEYCODE_BACK | Out-Null }
  Start-Sleep -Seconds 3
  & $Adb logcat -c | Out-Null
  $started = & $Adb shell am start -W -n "$Pkg/$Act"
  Start-Sleep -Seconds 25
  $log = & $Adb logcat -d
  $stateHit = $started | Select-String -Pattern 'LaunchState: (\w+)'
  $state = if ($stateHit) { $stateHit.Matches[0].Groups[1].Value } else { '?' }
  $disp  = ($log | Select-String -Pattern 'Displayed .*: \+(.+)$').Matches
  $full  = ($log | Select-String -Pattern 'Fully drawn .*: \+(.+)$').Matches
  $d = if ($disp.Count) { $disp[$disp.Count - 1].Groups[1].Value } else { '(none)' }
  $f = if ($full.Count) { $full[$full.Count - 1].Groups[1].Value } else { '(none)' }
  Say ("{0,-5} state={1,-5} displayed=+{2,-10} fully drawn=+{3}" -f $kind, $state, $d, $f)
  # Stage timings exist only once step 2.8k is in the build. Returned, so an empty
  # answer can be said out loud instead of being a silent gap in the report.
  $perfLines = @($log | Select-String -Pattern 'SmsOrg/Perf')
  foreach ($perf in $perfLines) { Say "      $($perf.Line.Trim())" }
  return $perfLines.Count
}

Say ""
Say "== launch =="
if (-not $installed) {
  Say "NOT ASKED: $Pkg is not installed, so there is nothing to launch"
} else {
  $perfTotal = 0
  $perfTotal += Launch 'cold'
  $perfTotal += Launch 'cold'
  $perfTotal += Launch 'warm'
  $perfTotal += Launch 'warm'
  if ($perfTotal -eq 0) {
    Say "no SmsOrg/Perf lines - installed build predates step 2.8k"
  } else {
    Say "SmsOrg/Perf lines seen : $perfTotal (stage timings; rows 2.8k-a, 2.8h-a)"
  }
}

# ---- 3. screenshots --------------------------------------------------------

function Shot([string] $name, [string] $instruction) {
  Write-Host ""
  Write-Host "  $instruction" -ForegroundColor Cyan
  Read-Host "  press Enter when the screen is showing it"
  & $Adb shell screencap -p /sdcard/shot.png | Out-Null
  & $Adb pull /sdcard/shot.png "shot-$name.png" | Out-Null
  & $Adb shell rm -f /sdcard/shot.png | Out-Null
  Say "shot-$name.png written"
}

if ($SkipShots) {
  Say ""
  Say "== screenshots =="
  Say "NOT ASKED: -SkipShots"
} elseif (-not $installed) {
  Say ""
  Say "== screenshots =="
  Say "NOT ASKED: $Pkg is not installed"
} else {
  Say ""
  Say "== screenshots =="
  Shot 'badge-before'   'Open the app. On Personal, find any thread showing an unread badge. DO NOT open it yet.'
  Shot 'badge-after'    'Now open that thread, then press back. Stay on the list.'
  Shot 'unknown-sender' "Open the thread whose name shows as 'UNKNOWN_SENDER!' and stay inside it."
  Shot 'otp-details'    'Go to Personal, open any thread whose newest message carries a one-time code, long-press that message, open Message details.'
  Shot 'transactions'   'Go back to the list and select the Transactions tab.'
  Shot 'promotions'     'Select the Promotions tab.'
}

$report -join "`r`n" | Out-File -Encoding utf8 $Out
Write-Host ""
Write-Host "wrote $Out and the shot-*.png files in $PWD" -ForegroundColor Green
