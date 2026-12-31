<#
  device-report.ps1 -- one pass of structural measurements on a real phone.

  Privacy: every provider query below asks for STRUCTURAL COLUMNS ONLY (_id,
  thread_id, read, and `date` in the section 1b probe). No message body, no
  snippet and no phone number is ever read, printed or written to a file by
  this script. Do not add a projection that returns `body`, `snippet` or
  `address`.

  What it changes on the phone: NOTHING, in a default run. -IncludeReadMutation, OFF by
  default, is the single opt-in for everything that writes: it marks threads read and
  takes their notifications down (the badge-clear section, row 2.8c-a, and the three
  screenshots that tell the owner to open a thread: badge-after, unknown-sender and
  otp-details). Without it each of those prints a SKIPPED line saying so. The script's
  own commands only READ the provider and dumpsys. Rows that would need a delete-all, a
  seeded inbox, a fresh install or a role change are refused in docs/07 section 7.2.

  The report starts with "== build and script identity ==": which build is on
  the phone and which copy of THIS script ran. A device row was lost twice
  (2026-12-17) because the build, or the copy of the script, was not what the row
  assumed, and nothing in the report said so. A report with no such section came
  from a copy that predates it.

  Usage, from the folder that holds adb.exe:

      $env:POWERSHELL_TELEMETRY_OPTOUT = "1"   # PowerShell's own usage telemetry; no script content or phone data
      .\device-report.ps1

  Writes device-report.txt (counts and timings) and shot-*.png beside itself.
#>

param(
  [string] $Adb  = ".\adb.exe",
  [string] $Pkg  = "app.smsorganizer.debug",
  [string] $Act  = "app.smsorganizer.MainActivity",
  [string] $Out  = "device-report.txt",
  [switch] $SkipShots,
  # OFF by default. Marks ONE thread read on this phone (row 2.8c-a, badge-clear half); see the section it guards.
  [switch] $IncludeReadMutation
)

$ErrorActionPreference = "Stop"

# Screenshots land next to the report, wherever the script was run from.
$shotDir = Split-Path -Parent $Out
if (-not $shotDir) { $shotDir = "." }
$report = New-Object System.Collections.ArrayList
function Say([string] $line) {
  Write-Host $line
  [void] $report.Add($line)
}
# Into the saved report only: for a line the console already shows in colour. The saved report is the artefact that gets
# pasted into docs/07 as evidence, so it must say what a run deliberately CHANGED as well as what it measured.
function Note([string] $line) { [void] $report.Add($line) }
$aborted = $false

# Everything from here to the end runs inside try/catch/finally, so a throw anywhere (a phone unplugged mid-run, a prompt
# that cannot be read) still writes the report with what had been measured, and says where it stopped. The body is not
# re-indented, to keep this change readable.
try {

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
echo "## sms_role"
cmd role get-role-holders android.app.role.SMS 2>/dev/null | head -1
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
  n=$(grep -c '^Row:' $Q 2>/dev/null)
  if [ -z "$n" ]; then echo "ERROR: could not read the query output"; return; fi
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
# The id lists are read the way the counts are: a refusal is ONE `ERROR:` line, never an empty list. An empty list is a
# plausible answer ("no rows in blank threads"), which is exactly what a refusal must not be mistaken for (step 2.24).
ids() {
  if [ -n "$3" ]; then content query --uri "$1" --projection "$2" --where "$3" > $Q 2>&1
  else content query --uri "$1" --projection "$2" > $Q 2>&1; fi
  bad=$(grep -v '^Row:' $Q | grep -v '^No result found' | head -1)
  if [ -n "$bad" ]; then echo "ERROR: $bad"; else grep '^Row:' $Q; fi
}
echo "## blank_thread_ids"
ids "$C" _id "snippet IS NULL OR snippet=''"
echo "## zero_message_thread_ids"
ids "$C" _id "message_count=0"
echo "## sms_thread_ids"
ids content://sms thread_id
echo "## mms_thread_ids"
ids content://mms thread_id
# Step 2.40: the threads that hold a DRAFT. A draft is not counted in a thread's `message_count` (docs/04 section 2), so a
# thread holding only a draft is listed with zero messages above. `type=3` is a draft in `sms`, `msg_box=3` in `pdu`.
echo "## draft_sms_thread_ids"
ids content://sms thread_id "type=3"
echo "## draft_mms_thread_ids"
ids content://mms thread_id "msg_box=3"
rm -f $Q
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
# Only counts leave the phone (rows, and how many of them are drafts); the projection is _id and no row is printed.
$ProbeZeroThread = @'
#!/system/bin/sh
T=%THREAD%
Q=/data/local/tmp/dr-thread.out
ask() {
  if [ -n "$2" ]; then W="thread_id=$T AND $2"; else W="thread_id=$T"; fi
  content query --uri "$1" --projection _id --where "$W" > $Q 2>&1
  n=$(grep -c '^Row:' $Q 2>/dev/null)
  if [ -z "$n" ]; then echo "ERROR: could not read the query output"; return; fi
  bad=$(grep -v '^Row:' $Q | grep -v '^No result found' | head -1)
  if [ "$n" -eq 0 ] && [ -n "$bad" ]; then echo "ERROR: $bad"; else echo "$n"; fi
}
echo "## zt_sms"
ask content://sms
echo "## zt_pdu"
ask content://mms
echo "## zt_sms_draft"
ask content://sms "type=3"
echo "## zt_pdu_draft"
ask content://mms "msg_box=3"
rm -f $Q
echo "## end3"
'@

# Row 2.8c-a: unread messages per thread (SMS inbox and MMS inbox), as COUNTS keyed by thread id, plus how many
# notifications this package has posted. Only `thread_id` is projected; counting is done on the phone with sort and uniq.
$ProbeUnreadByThread = @'
#!/system/bin/sh
Q=/data/local/tmp/dr-unread.out
echo "## unread_sms"
content query --uri content://sms/inbox --projection thread_id --where "read=0" > $Q 2>&1
grep -o 'thread_id=[0-9]*' $Q | sort | uniq -c
grep -v '^Row:' $Q | grep -v '^No result found' | head -1 | sed 's/^/ERROR: /'
echo "## unread_mms"
content query --uri content://mms/inbox --projection thread_id --where "read=0" > $Q 2>&1
grep -o 'thread_id=[0-9]*' $Q | sort | uniq -c
grep -v '^Row:' $Q | grep -v '^No result found' | head -1 | sed 's/^/ERROR: /'
rm -f $Q
echo "## notifications"
N=/data/local/tmp/dr-notif.out
dumpsys notification > $N 2>/dev/null
total=$(grep -c 'NotificationRecord' $N 2>/dev/null)
if [ -z "$total" ]; then echo "UNANSWERABLE: could not read the dumpsys output"
elif [ "$total" -eq 0 ]; then echo "UNANSWERABLE: dumpsys notification listed no records at all"
else grep 'NotificationRecord' $N | grep -c 'pkg=%PKG%'; fi
rm -f $N
echo "## end_unread"
'@

# Row 2.28 (the stored bytes of the provider's placeholder, which nobody has observed): `canonical-addresses` holds real phone
# numbers, so this selects ONLY rows whose address contains UNKNOWN_SENDER (any case) and no digit, and prints those as hex
# BYTES (decoded to code points on the computer, so the raw string is never printed). It also prints how many rows it searched,
# so "no row matched" means every row was read. Nothing else leaves the phone.
$ProbeCanonical = @'
#!/system/bin/sh
Q=/data/local/tmp/dr-canon.out
content query --uri content://mms-sms/canonical-addresses --projection address > $Q 2>&1
echo "## ca_searched"
n=$(grep -c '^Row:' $Q 2>/dev/null)
bad=$(grep -v '^Row:' $Q | grep -v '^No result found' | head -1)
if [ -z "$n" ]; then echo "ERROR: could not read the query output"
elif [ "$n" -eq 0 ] && [ -n "$bad" ]; then echo "ERROR: $bad"
else echo "$n"; fi
echo "## ca_matches"
sed -n 's/^Row: [0-9]* address=//p' $Q | grep -i 'UNKNOWN_SENDER' | grep -v '[0-9]' | while IFS= read -r v; do
  printf '%s' "$v" | od -An -v -tx1 | tr -d ' \n'
  echo
done
rm -f $Q
echo "## end_ca"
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
# Which PowerShell ran this script: the most basic fact about "what actually ran". Desktop is Windows PowerShell 5.1, Core is 7.x.
Say "powershell              : $($PSVersionTable.PSVersion) $($PSVersionTable.PSEdition)  (Desktop = Windows PowerShell 5.1, Core = 7.x)"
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

$roleHolder = Line 'sms_role'
$holdsRole = ($roleHolder -and $roleHolder.Trim() -eq $Pkg)
Say "SMS role holder         : $(if ($roleHolder) { $roleHolder.Trim() } else { 'UNANSWERABLE: cmd role printed no holder on this Android version' })$(if ($holdsRole) { '  (this app)' })"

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
Say "probes in this copy     : provider counts; preview cost; sub-select (row 2.8j-a); zero-message thread detail (row 2.8l-a); launch with SmsOrg/Perf lines (rows 2.8k-a, 2.8h-a); badge clear (row 2.8c-a, badge-clear half, only with -IncludeReadMutation)"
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
# The first `ERROR:` line of an id list the probe could not read, or $null when it read it (step 2.24). A refused list is
# NOT an empty one: counting it as empty prints "0 rows" for a query the provider never answered.
function Refusal([string] $name) {
  if (-not $section.ContainsKey($name)) { return "the probe printed no section for it" }
  $hit = $section[$name] | Where-Object { $_ -match '^ERROR: ' } | Select-Object -First 1
  if ($hit) { return "$hit".Trim() }
  return $null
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
# Step 2.40: "zero messages" is the thread's own `message_count`, which leaves DRAFTS out (docs/04 section 2), so a thread holding
# only a draft is in this number. Whether THIS SHELL can read drafts has not been observed on a phone, so a 0 below is "none that
# the shell can see", never "none".
$draftSets = New-Object System.Collections.Generic.HashSet[int]
$draftRefusal = $null
foreach ($name in @('draft_sms_thread_ids', 'draft_mms_thread_ids')) {
  $r = Refusal $name
  if ($r) { $draftRefusal = "$name -- $r" } else { foreach ($t in (Ids $name 'thread_id')) { [void] $draftSets.Add($t) } }
}
$zeroListIds = Ids 'zero_message_thread_ids' '_id'
if ($threadsEmpty -lt 0) {
  Say "  of them, draft-only   : UNANSWERABLE (the zero-message count itself is)"
} elseif ($draftRefusal -or (Refusal 'zero_message_thread_ids')) {
  Say "  of them, draft-only   : UNANSWERABLE ($(if ($draftRefusal) { $draftRefusal } else { 'the zero-message thread ids were refused' })): do not read the number above as empty threads"
} else {
  $draftOnly = @($zeroListIds | Where-Object { $draftSets.Contains($_) }).Count
  Say "  of them, draft-only   : $draftOnly  (listed with zero messages AND holding a draft this shell can see)"
  Say "  with no draft seen    : $($threadsEmpty - $draftOnly)  (candidates for really empty; a draft the shell cannot see would still be counted here)"
}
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
$idRefusals = @('blank_thread_ids', 'sms_thread_ids', 'mms_thread_ids') | Where-Object { Refusal $_ }
Say ""
Say "== the cold-open preview cost =="
if ($idRefusals) {
  # Not zeros: a read the provider refused says nothing about how many rows there are.
  foreach ($n in $idRefusals) { Say "UNANSWERABLE           : $n -- $(Refusal $n)" }
  Say "blank threads counted  : UNANSWERABLE"
  Say "message rows in them   : UNANSWERABLE"
} else {
  Say "blank threads counted  : $($blankSet.Count)"
  Say "message rows in them   : $rowsInBlank      <- rows the unbounded query returns"
  Say "biggest blank thread   : $biggestBlank rows"
  Say "rows per preview       : $(if ($blankSet.Count -gt 0) { [math]::Round($rowsInBlank / $blankSet.Count, 1) } else { 'n/a' })  (1.0 would be the fix)"
}

# ---- 1a. one zero-message thread (row 2.8l-a, second half) -----------------
# The provider lists some threads that hold no message rows. Either they really
# are empty, or this app's reader is missing messages. Ask the provider directly
# for the rows of ONE such thread, by thread id, in each table. Only the two row
# counts are reported: no body, no address, no date, no id but the thread id.

Say ""
Say "== zero-message thread, rows by thread id (row 2.8l-a) =="
$zeroIds = Ids 'zero_message_thread_ids' '_id'
# Prefer a thread with no draft: a thread holding a draft is not what this probe is looking for (step 2.40).
$zeroCandidates = @($zeroIds | Where-Object { -not $draftSets.Contains($_) })
if ($threadsEmpty -lt 0) {
  Say "NOT ASKED: the zero-message count above is UNANSWERABLE"
} elseif (Refusal 'zero_message_thread_ids') {
  Say "UNANSWERABLE: the read of the zero-message thread ids was refused -- $(Refusal 'zero_message_thread_ids')"
} elseif ($draftRefusal) {
  Say "UNANSWERABLE: which zero-message threads hold only a draft could not be read ($draftRefusal), so no thread can be chosen as empty"
} elseif ($zeroIds.Count -lt 1) {
  Say "NOT ASKED: this provider lists no thread with zero messages"
} elseif ($zeroCandidates.Count -lt 1) {
  Say "NOT ASKED: every thread listed with zero messages holds a draft, so none is a candidate for empty ($($zeroIds.Count) of them)"
} else {
  $zt = $zeroCandidates[0]
  $zsec = Split-Sections (Invoke-DeviceScript 'dr-zero' $ProbeZeroThread.Replace('%THREAD%', "$zt"))
  Say "asked about thread id $zt (one of $($zeroCandidates.Count) listed with zero messages and no draft seen)"
  $zsms = ($zsec['zt_sms'] | Select-Object -First 1)
  $zpdu = ($zsec['zt_pdu'] | Select-Object -First 1)
  $zsmsD = ($zsec['zt_sms_draft'] | Select-Object -First 1)
  $zpduD = ($zsec['zt_pdu_draft'] | Select-Object -First 1)
  Say "sms rows for it        : $(if ($zsms) { "$zsms".Trim() } else { 'UNANSWERABLE (the probe printed nothing)' })"
  Say "pdu rows for it        : $(if ($zpdu) { "$zpdu".Trim() } else { 'UNANSWERABLE (the probe printed nothing)' })"
  Say "  of them, drafts      : sms $(if ($zsmsD) { "$zsmsD".Trim() } else { 'UNANSWERABLE' }), pdu $(if ($zpduD) { "$zpduD".Trim() } else { 'UNANSWERABLE' })"
  $allRead = ($zsms -match '^\s*\d+\s*$') -and ($zpdu -match '^\s*\d+\s*$') -and ($zsmsD -match '^\s*\d+\s*$') -and ($zpduD -match '^\s*\d+\s*$')
  if (-not $allRead) {
    Say "reading                : UNANSWERABLE - at least one of the four reads failed"
  } elseif ([int] $zsms -eq 0 -and [int] $zpdu -eq 0) {
    Say "reading                : both 0 - no row this shell can see (drafts included only if the shell can read them: not established)"
  } elseif ([int] $zsms -eq [int] $zsmsD -and [int] $zpdu -eq [int] $zpduD) {
    Say "reading                : ONLY DRAFTS - every row the shell sees for this thread is a draft: it is not empty, and the app's reader is missing nothing"
  } else {
    Say "reading                : NON-ZERO - the provider lists no messages for this thread but its tables hold some that are not drafts; the app's reader is missing them"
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
if ($idRefusals) {
  Say "NOT ASKED: the thread ids it needs were refused above, which is not the same as there being none"
} elseif ($busiest.Count -lt 1) {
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

# ---- 1c. the provider's placeholder, as stored (step 2.28) --------------------
# ADR-0038 took `'UNKNOWN_SENDER!'` from two screenshots, which cannot tell an ASCII quote from a look-alike. This asks the
# phone for the code points. Privacy: the phone selects only rows holding UNKNOWN_SENDER (any case) and no digit, prints
# them as hex bytes, and counts every row it searched. Here the bytes become CODE POINTS ONLY: the string itself is never
# printed, and a length alone would not tell the quote characters apart.

function Get-CodepointText([string] $hex) {
  $bytes = New-Object System.Collections.Generic.List[byte]
  for ($i = 0; $i + 1 -lt $hex.Length; $i += 2) { $bytes.Add([Convert]::ToByte($hex.Substring($i, 2), 16)) }
  $text = [Text.Encoding]::UTF8.GetString($bytes.ToArray())
  $points = New-Object System.Collections.ArrayList
  for ($i = 0; $i -lt $text.Length; $i++) {
    [void] $points.Add(('U+{0:X4}' -f [char]::ConvertToUtf32($text, $i)))
    if ([char]::IsHighSurrogate($text[$i])) { $i++ }
  }
  return ($points -join ' ')
}

Say ""
Say "== the provider's placeholder address, as stored (step 2.28) =="
$ca = Split-Sections (Invoke-DeviceScript 'dr-canon' $ProbeCanonical)
$caSearched = ($ca['ca_searched'] | Select-Object -First 1)
if (-not $ca.ContainsKey('end_ca')) {
  Say "UNANSWERABLE: the device script stopped before its end marker"
} elseif ($caSearched -notmatch '^\s*\d+\s*$') {
  Say "UNANSWERABLE: canonical-addresses could not be read -- $(if ($caSearched) { "$caSearched".Trim() } else { 'the probe printed nothing' })"
} else {
  $caMatches = @($ca['ca_matches'] | Where-Object { $_.Trim().Length -gt 0 })
  Say "rows searched          : $($caSearched.Trim())  (every row of canonical-addresses was read)"
  if ($caMatches.Count -eq 0) {
    Say "no row matched         : none holds UNKNOWN_SENDER without a digit, among the $($caSearched.Trim()) searched"
  } else {
    Say "rows that matched      : $($caMatches.Count)  (code points only; the text itself is not printed)"
    foreach ($m in $caMatches) { Say "code points             : $(Get-CodepointText $m.Trim())" }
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

# $mutates marks a shot whose instruction tells the owner to OPEN a thread, which marks it read (FR-M10). Those are taken
# only when -IncludeReadMutation was given AND the owner agreed at the group warning below; otherwise each prints a stated
# SKIPPED line, so a default run changes nothing on the phone and there is no gap in the numbering.
function Shot([string] $name, [string] $instruction, [bool] $mutates = $false) {
  if ($mutates -and -not $mutatingShotsOk) {
    if (-not $IncludeReadMutation) {
      Say "shot-$name SKIPPED: it opens a thread, which marks it read and takes its notification down, and a default run changes nothing on the phone. Re-run with -IncludeReadMutation to take it."
    } else {
      Say "shot-$name SKIPPED: the owner did not agree at the warning before these shots, so no thread was opened for it."
    }
    return
  }
  Write-Host ""
  Write-Host "  $instruction" -ForegroundColor Cyan
  $ready = Read-Safe "  press Enter when the screen is showing it"
  if ($null -eq $ready) { Say "shot-$name NOT TAKEN: could not read the prompt"; return }
  # "written" is decided from the file on this computer, never from the commands having been issued. Both old copies go
  # first, so an earlier run's picture cannot pass for this one.
  $ErrorActionPreference = 'Continue'   # adb's stderr is evidence here, not a reason to abort (function scope only)
  $file = Join-Path $shotDir "shot-$name.png"
  Remove-Item -LiteralPath $file -Force -ErrorAction SilentlyContinue
  & $Adb shell rm -f /sdcard/shot.png | Out-Null
  $said = @(& $Adb shell screencap -p /sdcard/shot.png 2>&1)
  $said += @(& $Adb pull /sdcard/shot.png $file 2>&1)
  $pulled = $LASTEXITCODE
  & $Adb shell rm -f /sdcard/shot.png | Out-Null
  $size = -1
  if (Test-Path -LiteralPath $file) { $size = (Get-Item -LiteralPath $file).Length }
  if ($pulled -eq 0 -and $size -gt 0) { Say "shot-$name.png written ($size bytes)"; return }
  $why = if ($size -lt 0) { "adb pull produced no file" } elseif ($size -eq 0) { "the file is empty (0 bytes)" } else { "adb pull exited $pulled" }
  $detail = (@($said | ForEach-Object { "$_".Trim() } | Where-Object { $_ }) -join " | ").Replace($file, "shot-$name.png")
  Say "shot-$name NOT WRITTEN: $why. adb said: $detail"
}

# ---- 2b. badge clear (row 2.8c-a, badge-clear half) --------------------------
# The one place this script asks for a change on the phone, so it is OFF by default.
# Only the first half of the row is here: open a thread, come back, and see that the provider's unread count for it
# is gone and stays gone after a restart. The second half ("make another app the default and repeat") is NOT scripted:
# it is a role change, not a read mutation. While another app holds the role this app stops receiving the owner's
# messages, and getting the role back is a system dialog.
# Evidence is the provider's own counts per thread id (and a count of this package's notifications), before and after.
# The screenshots are not the evidence. Counts only: no body, no address, no snippet, no name.

# Read-Host throws under -NonInteractive and when input is redirected or piped, and this section needs the owner at the
# keyboard. Ask first, so a run that cannot prompt says why and changes nothing, instead of throwing mid-run.
function Test-CanPrompt {
  try {
    if ([Console]::IsInputRedirected) { return $false }
    if (-not [Environment]::UserInteractive) { return $false }
    if ([Environment]::GetCommandLineArgs() | Where-Object { $_ -match '(?i)^-noni' }) { return $false }
    return $true
  } catch { return $false }
}

# Read-Host that returns $null instead of throwing.
function Read-Safe([string] $prompt) {
  try { return (Read-Host $prompt) } catch { return $null }
}

function Get-UnreadSurvey {
  $sec = Split-Sections (Invoke-DeviceScript 'dr-unread' $ProbeUnreadByThread.Replace('%PKG%', $Pkg))
  $counts = @{}
  $errors = @()
  foreach ($name in @('unread_sms', 'unread_mms')) {
    foreach ($line in $sec[$name]) {
      if ($line -match '^\s*(\d+)\s+thread_id=(\d+)\s*$') {
        $t = [int] $Matches[2]
        $c = [int] $Matches[1]
        if ($counts.ContainsKey($t)) { $counts[$t] = $counts[$t] + $c } else { $counts[$t] = $c }
      } elseif ($line -match '^ERROR: ') { $errors += $line.Trim() }
    }
  }
  $notif = ($sec['notifications'] | Where-Object { $_.Trim().Length -gt 0 } | Select-Object -First 1)
  return @{ Counts = $counts; Errors = $errors; Notifications = $notif; Ran = $sec.ContainsKey('end_unread') }
}

# The thread to name: among threads with unread messages, one whose unread count NO OTHER thread shares, the smallest
# such count. The owner can see a badge number but not a thread id, so "the conversation whose badge shows K" is only an
# explicit instruction when K is unique.
function Get-BadgeCandidate($counts) {
  $byCount = @{}
  foreach ($kv in $counts.GetEnumerator()) {
    if ($kv.Value -ge 1) {
      if (-not $byCount.ContainsKey($kv.Value)) { $byCount[$kv.Value] = @() }
      $byCount[$kv.Value] += $kv.Key
    }
  }
  $unique = @($byCount.GetEnumerator() | Where-Object { $_.Value.Count -eq 1 } | Sort-Object -Property Key)
  if ($unique.Count -lt 1) { return $null }
  return @{ Thread = [int] $unique[0].Value[0]; Count = [int] $unique[0].Key }
}

function Show-Count($counts, [int] $thread) { if ($counts.ContainsKey($thread)) { $counts[$thread] } else { 0 } }

Say ""
Say "== badge clear (row 2.8c-a, badge-clear half) =="
if (-not $IncludeReadMutation) {
  Say "SKIPPED: off by default. It marks ONE thread read on this phone and takes its notification down, and nothing in this script undoes that. Re-run with -IncludeReadMutation to include it. Only the badge-clear half is scripted; making another app the default is not."
} elseif (-not $installed) {
  Say "NOT ASKED: $Pkg is not installed"
} elseif (-not (Test-CanPrompt)) {
  Say "NOT ASKED: this run cannot prompt (non-interactive, or input is redirected), and this section needs the owner at the keyboard to confirm and to open the thread. Nothing was changed."
} else {
  $before = Get-UnreadSurvey
  if (-not $before.Ran -or $before.Errors.Count -gt 0) {
    Say "NOT ASKED: the unread survey did not answer ($(if ($before.Errors.Count -gt 0) { $before.Errors[0] } else { 'its device script stopped early' }))"
  } else {
    $cand = Get-BadgeCandidate $before.Counts
    if (-not $cand) {
      Say "NOT ASKED: no thread has an unread count that no other thread shares, so an instruction cannot name one thread by its badge"
    } else {
      $t = $cand.Thread
      $k = $cand.Count
      Say "candidate thread id $t, unread count $k (the only thread with that count)"
      Say "SMS role holder: $(if ($holdsRole) { 'this app, so opening the thread can write' } else { 'NOT this app, so opening the thread cannot write (FR-M13); an unchanged count is then expected, and that is the row''s second half, which is not scripted' })"
      Write-Host ""
      Write-Host "  ABOUT TO CHANGE: opening thread id $t in the app will mark its $k unread message(s) READ on this phone and take its notification down." -ForegroundColor Yellow
      Write-Host "  Nothing in this script undoes that. To go ahead type $t and press Enter; anything else skips." -ForegroundColor Yellow
      Note "ABOUT TO CHANGE: opening thread id $t in the app will mark its $k unread message(s) READ on this phone and take its notification down. Nothing in this script undoes that."
      $typed = Read-Safe "  thread id"
      if ($null -eq $typed -or $typed.Trim() -ne "$t") {
        Say "SKIPPED: no answer, or a different answer, at the prompt: nothing was changed"
      } else {
        Say "the owner confirmed by typing thread id ${t}: the thread is about to be opened and marked read"
        Say "notifications posted by this package, before: $(if ($before.Notifications) { $before.Notifications.Trim() } else { 'UNANSWERABLE' })"
        Write-Host ""
        Write-Host "  Open the ONE conversation whose unread badge shows $k (provider thread id $t), then press Back to the list. Do not open any other conversation." -ForegroundColor Cyan
        $waited = Read-Safe "  press Enter when you are back on the list"
        if ($null -eq $waited) { Say "WARNING: could not wait for the owner after the thread was named; the counts below were taken at once and may show no change, and whether the thread was opened is unknown" }
        $after = Get-UnreadSurvey
        & $Adb shell am force-stop $Pkg | Out-Null
        Start-Sleep -Seconds 2
        & $Adb shell am start -W -n "$Pkg/$Act" | Out-Null
        Start-Sleep -Seconds 15
        $relaunch = Get-UnreadSurvey
        Say "thread id $t unread, before            : $(Show-Count $before.Counts $t)"
        Say "thread id $t unread, after opening     : $(if ($after.Ran) { Show-Count $after.Counts $t } else { 'UNANSWERABLE' })"
        Say "thread id $t unread, after force-stop and relaunch : $(if ($relaunch.Ran) { Show-Count $relaunch.Counts $t } else { 'UNANSWERABLE' })"
        Say "notifications posted by this package, after opening: $(if ($after.Notifications) { $after.Notifications.Trim() } else { 'UNANSWERABLE' })"
        foreach ($other in (@($after.Counts.Keys) + @($before.Counts.Keys) | Sort-Object -Unique)) {
          if ($other -ne $t -and (Show-Count $before.Counts $other) -ne (Show-Count $after.Counts $other)) {
            Say "ALSO CHANGED: thread id $other went $(Show-Count $before.Counts $other) -> $(Show-Count $after.Counts $other) (another thread was opened, or a message arrived)"
          }
        }
        if ($after.Ran -and $relaunch.Ran -and (Show-Count $after.Counts $t) -eq 0 -and (Show-Count $relaunch.Counts $t) -eq 0) {
          Say "reading                : the provider holds no unread message for thread id $t after opening, and still none after a restart"
        } elseif ($after.Ran -and (Show-Count $after.Counts $t) -eq 0) {
          Say "reading                : cleared by opening; the count after the restart is not 0 or UNANSWERABLE, so it did not survive it"
        } else {
          Say "reading                : NOT cleared in the provider (a different thread was opened, the write was refused, or the app is not the role holder)"
        }
      }
    }
  }
}

if ($SkipShots) {
  Say ""
  Say "== screenshots =="
  Say "NOT ASKED: -SkipShots"
} elseif (-not $installed) {
  Say ""
  Say "== screenshots =="
  Say "NOT ASKED: $Pkg is not installed"
} elseif (-not (Test-CanPrompt)) {
  Say ""
  Say "== screenshots =="
  Say "NOT ASKED: this run cannot prompt (non-interactive, or input is redirected), and the screenshots need the owner at the keyboard. Re-run in a terminal, or with -SkipShots."
} else {
  Say ""
  Say "== screenshots =="
  # One warning before the group, not one per shot. Three of the six shots tell the owner to OPEN a thread.
  $mutatingShotsOk = $false
  if ($IncludeReadMutation) {
    $groupWarning = "ABOUT TO CHANGE: three of the screenshots that follow (badge-after, unknown-sender, otp-details) tell you to OPEN a thread, and opening a thread in the app marks it read and takes its notification down. Nothing in this script undoes that."
    Write-Host ""
    Write-Host "  $groupWarning" -ForegroundColor Yellow
    Write-Host "  Type yes to take those three; anything else skips them (badge-before, transactions and promotions are always taken)." -ForegroundColor Yellow
    Note $groupWarning
    $go = Read-Safe "  yes to include the three thread-opening screenshots"
    $mutatingShotsOk = ($null -ne $go -and $go.Trim().ToLower() -eq 'yes')
    Say "the owner $(if ($mutatingShotsOk) { 'agreed to' } else { 'did not agree to' }) the three thread-opening screenshots"
  }
  Shot 'badge-before'   'Open the app. On Personal, find any thread showing an unread badge. DO NOT open it yet.'
  Shot 'badge-after'    'Now open that thread, then press back. Stay on the list.' $true
  Shot 'unknown-sender' "Open the thread whose name shows as 'UNKNOWN_SENDER!' and stay inside it." $true
  Shot 'otp-details'    'Go to Personal, open any thread whose newest message carries a one-time code, long-press that message, open Message details.' $true
  Shot 'transactions'   'Go back to the list and select the Transactions tab.'
  Shot 'promotions'     'Select the Promotions tab.'
}

} catch {
  Say ""
  Say "ABORTED: the script stopped before it finished: $($_.Exception.Message)"
  Say "(everything above this line is what had been measured)"
  $aborted = $true
} finally {
  $report -join "`r`n" | Out-File -Encoding utf8 $Out
  Write-Host ""
  Write-Host "wrote $Out; screenshots it lists as written are next to it" -ForegroundColor Green
}
if ($aborted) { exit 1 }
