<#
  check-powershell-parse.ps1 -- parses each file named on the command line with PowerShell's own parser and says, per
  file, PARSE OK or PARSE FAILED with every error's line and column. It RUNS NOTHING from the files it parses.

  Called by tools/check-powershell-parse.sh, which decides the verdict (a parse that reported on no file is not a pass).
  Why it exists: tools/device/device-report.ps1 once shipped a one-character syntax error that 25 tests and 23 killed
  mutants could not see, because none of them parse PowerShell (docs/07 section 5.3).

  Usage:  pwsh -NoProfile -NonInteractive -File tools/check-powershell-parse.ps1 file1.ps1 file2.ps1
  Exit:   0 every file parsed clean; 1 at least one did not.
#>

param(
  [Parameter(ValueFromRemainingArguments = $true)]
  [string[]] $Files
)

$failed = 0
foreach ($file in $Files) {
  $tokens = $null
  $errors = $null
  try {
    $path = (Resolve-Path -LiteralPath $file).Path
    [void] [System.Management.Automation.Language.Parser]::ParseFile($path, [ref] $tokens, [ref] $errors)
  } catch {
    Write-Output "PARSE FAILED $file (could not read it)"
    $failed++
    continue
  }
  if ($errors -and $errors.Count -gt 0) {
    foreach ($e in $errors) {
      $message = $e.Message -replace '\r?\n', ' '
      Write-Output "  line $($e.Extent.StartLineNumber) col $($e.Extent.StartColumnNumber): $message"
      Write-Output "::error file=$file,line=$($e.Extent.StartLineNumber),col=$($e.Extent.StartColumnNumber)::$message"
    }
    Write-Output "PARSE FAILED $file ($($errors.Count) errors)"
    $failed++
  } else {
    Write-Output "PARSE OK $file ($($tokens.Count) tokens)"
  }
}

if ($failed -gt 0) { exit 1 }
exit 0
