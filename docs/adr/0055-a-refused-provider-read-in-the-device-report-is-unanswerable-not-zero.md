# 0055. A refused provider read in the device report is unanswerable, not zero
Date: 2026-12-29 · Status: Accepted · Extends [0038](0038-a-provider-placeholder-is-not-an-address-and-an-unreadable-thread-stays-listed.md)

## Context
`tools/device/device-report.ps1` exists so that a number on the owner's phone is never a plausible-looking stand-in for an
error. The counts were already read that way (`ask` prints `ERROR:` for a refusal). **The thread-id lists were not:** a refused
`content query` printed an error line that `Ids` ignored, so the report showed the preview-cost section as zero rows, the
zero-message section as "this provider lists no thread with zero messages", and the sub-select as "no thread ids to ask about".
Each reads as an answer. (Found by reading the script; **not observed on a phone**, where whether the provider refuses these
queries is unknown. The fake-provider test below is what shows the defect and its fix.)

Separately, ADR-0038 fixed the placeholder as an exact ASCII-quoted string from two screenshots, and nothing has observed what the
provider stores (see its correction).

## Decision
- **Every id list is read through `ids()`**: a refusal is one `ERROR:` line, an answer is its `Row:` lines. The report names
  `UNANSWERABLE` for the preview cost, the zero-message thread and the sub-select when their input was refused, and never prints
  a zero for them.
- **A new section asks the phone for the code points of the placeholder** as stored. `canonical-addresses` holds real numbers,
  so: the phone selects only rows whose address contains `UNKNOWN_SENDER` (any case) and **no digit**; it prints them as hex
  bytes, which the report turns into `U+XXXX` code points; the string itself is never printed; **how many rows were searched is
  always printed**, so "no row matched" means every row was read; a refused or unfinished read is `UNANSWERABLE`.

## Consequences
- **Executed against a fake provider, never against a real one.** In the author's environment there is no PowerShell, so the suite
  skips its PowerShell tests there; the coordinator ran it with PowerShell 7.4.22 (`REQUIRE_PWSH=1`, which step 2.30 later removed: requiring `pwsh` is now the default): 42 tests OK, 0 skipped, and
  45 mutants killed, 0 survived, 0 rejected. **No run has been made against a phone's provider; the first is the owner's.**
- The matcher is unchanged. If the observed bytes differ from the ASCII-quoted string, the fix is a separate step (2.28).

## Alternatives considered
- **Dump the whole `canonical-addresses` table** -- puts real numbers in a report that gets pasted into docs.
- **Print the matching string** -- an ASCII quote and a look-alike print the same.
