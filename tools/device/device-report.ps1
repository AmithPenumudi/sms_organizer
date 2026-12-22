<#
  device-report.ps1 -- one pass of structural measurements on a real phone.

  Privacy: every provider query below asks for STRUCTURAL COLUMNS ONLY (_id,
  thread_id, read, and `date` in the section 1b probe). No message body, no
  snippet and no phone number is ever read, printed or written to a file by
  this script. Do not add a projection that returns `body`, `snippet` or
  `address`.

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

# ---- 1. provider probe -----------------------------------------------------
# Pushed as a file so the DEVICE shell does the quoting. Passing a --where with
# spaces through PowerShell -> adb -> sh does not survive; a file does.

$probe = @(
  '#!/system/bin/sh',
  'C="content query --uri content://mms-sms/conversations?simple=true --projection _id"',
  'echo "## threads_total"',
  '$C | wc -l',
  'echo "## threads_blank_snippet"',
  '$C --where "snippet IS NULL OR snippet=%27%27" | wc -l',
  'echo "## threads_zero_messages"',
  '$C --where "message_count=0" | wc -l',
  'echo "## sms_total"',
  'content query --uri content://sms --projection _id | wc -l',
  'echo "## sms_unread"',
  'content query --uri content://sms/inbox --projection _id --where "read=0" | wc -l',
  'echo "## mms_total"',
  'content query --uri content://mms --projection _id | wc -l',
  'echo "## blank_thread_ids"',
  '$C --where "snippet IS NULL OR snippet=%27%27"',
  'echo "## sms_thread_ids"',
  'content query --uri content://sms --projection thread_id',
  'echo "## mms_thread_ids"',
  'content query --uri content://mms --projection thread_id',
  'echo "## end"'
) -join "`n"
# %27 keeps the single quotes out of PowerShell's way until the file is written.
$probe = $probe.Replace('%27', "'") + "`n"

$probePath = Join-Path $PWD "probe.sh"
[IO.File]::WriteAllText($probePath, $probe, (New-Object Text.UTF8Encoding $false))
& $Adb push $probePath /data/local/tmp/probe.sh | Out-Null
$raw = & $Adb shell sh /data/local/tmp/probe.sh
& $Adb shell rm -f /data/local/tmp/probe.sh | Out-Null
Remove-Item $probePath -Force

# Split the output on the "## name" markers.
$section = @{}
$current = $null
foreach ($line in $raw) {
  if ($line -match '^## (\w+)$') { $current = $Matches[1]; $section[$current] = New-Object System.Collections.ArrayList; continue }
  if ($current) { [void] $section[$current].Add($line) }
}
function Count([string] $name) {
  $v = ($section[$name] | Select-Object -First 1)
  if ($v -match '^\s*(\d+)\s*$') { return [int] $Matches[1] }
  return -1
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
$smsTotal     = Count 'sms_total'
$smsUnread    = Count 'sms_unread'
$mmsTotal     = Count 'mms_total'

Say "== provider =="
Say "threads total          : $threadsTotal"
Say "threads blank snippet  : $threadsBlank"
Say "threads zero messages  : $threadsEmpty"
Say "sms rows               : $smsTotal"
Say "sms unread (inbox)     : $smsUnread"
Say "mms rows               : $mmsTotal"

# How many message rows live in the blank-snippet threads. This is the number of
# rows the cold open's preview derivation drags through SQLite, because its two
# newestByThread queries have no LIMIT (docs/07 section 3.23, TC-PERF-03).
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

# ---- 1b. does this provider accept the bounded sub-select? (row 2.8j-a) ----
# Step 2.8j replaces two unbounded reads with one sub-select per chunk, over the
# MMS table under its real name `pdu`. That it works is observed on one API 34
# emulator and nowhere else. These two queries ask THIS provider the same
# question. Only the ROW COUNT and any error line are recorded: the projection
# returns dates and ids, and neither is written to the report.

$busiest = ($perThread.GetEnumerator() | Sort-Object -Property Value -Descending | Select-Object -First 3 | ForEach-Object { $_.Key })
Say ""
Say "== sub-select, accepted or refused =="
if ($busiest.Count -lt 1) {
  Say "no thread ids to ask about; skipped"
} else {
  $ids = ($busiest -join ',')
  $probe2 = @(
    '#!/system/bin/sh',
    'echo "## subselect_sms"',
    'content query --uri content://sms --projection thread_id:_id:date --where "_id IN (SELECT _id FROM (SELECT _id, MAX(date) FROM sms WHERE thread_id IN (IDS) GROUP BY thread_id))"',
    'echo "## subselect_mms"',
    'content query --uri content://mms --projection thread_id:_id:date --where "_id IN (SELECT _id FROM (SELECT _id, MAX(date) FROM pdu WHERE thread_id IN (IDS) GROUP BY thread_id))"',
    'echo "## end2"'
  ) -join "`n"
  $probe2 = $probe2.Replace('IDS', $ids) + "`n"
  $probe2Path = Join-Path $PWD "probe2.sh"
  [IO.File]::WriteAllText($probe2Path, $probe2, (New-Object Text.UTF8Encoding $false))
  & $Adb push $probe2Path /data/local/tmp/probe2.sh | Out-Null
  $raw2 = & $Adb shell sh /data/local/tmp/probe2.sh
  & $Adb shell rm -f /data/local/tmp/probe2.sh | Out-Null
  Remove-Item $probe2Path -Force

  $cur = $null
  $rows = @{}
  $errs = @{}
  foreach ($line in $raw2) {
    if ($line -match '^## (\w+)$') { $cur = $Matches[1]; $rows[$cur] = 0; $errs[$cur] = @(); continue }
    if (-not $cur) { continue }
    if ($line -match '^Row: ') { $rows[$cur] = $rows[$cur] + 1 }
    elseif ($line.Trim().Length -gt 0) { $errs[$cur] += $line.Trim() }
  }
  Say "asked about 3 threads (the three with the most rows)"
  foreach ($name in @('subselect_sms', 'subselect_mms')) {
    if ($errs.ContainsKey($name) -and $errs[$name].Count -gt 0) {
      Say "$name : REFUSED -- $($errs[$name][0])"
    } else {
      $n = if ($rows.ContainsKey($name)) { $rows[$name] } else { 0 }
      Say "$name : $n rows (3 or fewer means the sub-select is honoured)"
    }
  }
}

# ---- 2. launch timings -----------------------------------------------------

function Launch([string] $kind) {
  if ($kind -eq 'cold') { & $Adb shell am force-stop $Pkg | Out-Null }
  else { & $Adb shell input keyevent KEYCODE_BACK | Out-Null }
  Start-Sleep -Seconds 3
  & $Adb logcat -c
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
  # Stage timings exist only once step 2.8k is in the build; harmless before.
  foreach ($perf in ($log | Select-String -Pattern 'SmsOrg/Perf')) { Say "      $($perf.Line.Trim())" }
}

Say ""
Say "== launch =="
Launch 'cold'
Launch 'cold'
Launch 'warm'
Launch 'warm'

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

if (-not $SkipShots) {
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
