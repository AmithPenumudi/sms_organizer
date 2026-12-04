---
name: security-audit
description: Security review of a diff, a branch, or a specific file, in any language, with a triage rubric that keeps false positives out of the report. Use when asked to review code for security, audit a change, check whether something is exploitable or safe to ship, hunt for vulnerabilities, threat-model a feature, or when writing code that handles untrusted input, authentication, authorization, cryptography, secrets, file paths, subprocesses, deserialization, or LLM/agent tool calls.
---

# Security Audit

A security review is only worth reading if every finding in it is real. One fabricated
finding costs more than ten missed ones, because it teaches the reader to skim. The rubric in
step 4 is the point of this skill; the checklists only generate candidates for it.

## Workflow

```
- [ ] 1. Scope the change
- [ ] 2. Map entry points and trust boundaries
- [ ] 3. Sweep the relevant categories for candidates
- [ ] 4. Triage every candidate
- [ ] 5. Report what survives
```

### 1. Scope the change

Review what changed, not the whole repository. Get the diff:

```bash
git diff --merge-base origin/HEAD        # branch vs. its base
git diff --name-only --merge-base origin/HEAD
```

Report only security issues the change introduces or makes worse. A pre-existing problem in
untouched code goes in a separate note, clearly labelled as pre-existing, never mixed into the
findings for this change. Read the code to decide; do not run the code to try to exploit it.

### 2. Map entry points and trust boundaries

List where data an attacker controls enters the code. Everything downstream of these is
untrusted until it is validated. What counts depends on the kind of program:

| Kind | Attacker-controlled input |
|---|---|
| Web / API server | Request paths, params, bodies, headers, cookies, uploads, webhooks |
| Any networked client | Every response from a remote server, including your own backend |
| Mobile app | IPC from other apps (intents, URL schemes, exported components), received messages/notifications, imported or restored files, clipboard, QR/NFC payloads |
| CLI / desktop | Argv, stdin, env in a multi-user context, config and data files, archives |
| Library | Every public function argument |
| Anything with a queue or job runner | Message payloads, persisted job arguments |
| LLM / agent feature | Prompts, retrieved documents, tool output, web pages, other agents' messages |

Then note where the controls live. Authorization, validation and escaping are usually
centralized — middleware, a base class, a decorator, an ORM, a framework default — not
repeated at each call site. Find that layer before concluding a control is missing.

### 3. Sweep for candidates

Walk only the categories the change touches.

**Injection.** Untrusted data reaching an interpreter: SQL, NoSQL, OS commands, XML, LDAP,
templates, dynamic code, a content provider's selection clause. The fix is almost always
parameterization or an argv array, not escaping.

**Access control.** Authorization checked on every path, not just the first. Object-level
ownership and tenancy verified, not merely "is logged in" (IDOR). Deny by default. Client-
supplied prices, roles, quantities and state transitions re-decided on the trusted side.

**Authentication and sessions.** Password hashing with Argon2/bcrypt/scrypt, never a bare
hash. 128+ bits of CSPRNG entropy in tokens. A new token issued at login; the old one dead
after logout. `HttpOnly`, `Secure`, `SameSite`. For JWTs: algorithm pinned, signature
verified, `exp`/`aud`/`iss` checked.

**Cryptography.** Authenticated encryption (AES-GCM, ChaCha20-Poly1305). No ECB, no
unauthenticated CBC. A unique nonce per encryption. Keys from a key store or KMS, never
a literal in source. A CSPRNG, never the language's default `random`. Constant-time
comparison for secrets, tokens and MACs.

**Secrets.** No credential in source, in a committed config, in a container layer, or in git
history. Check the history, not just the working tree, when a secret is found.

**Data exposure.** Secrets, tokens and PII kept out of logs, URLs, analytics, crash reports
and error responses sent to users. Watch for whole-object logging: a struct, record or data
class interpolated into a log line prints every field it holds, including the sensitive ones,
and that is the most common way this bug actually ships.

**Paths and files.** Paths built from untrusted input canonicalized and confined to a base
directory. Uploads typed by content, not extension. Archive extraction guarded against
traversal and bombs. Files holding sensitive data created with restrictive permissions and
outside any directory served or world-readable.

**Deserialization and data integrity.** No native deserializer on untrusted bytes
(`pickle`, `ObjectInputStream`, `BinaryFormatter`, `Marshal`, `yaml.load`). Schema-validated
formats with a type allowlist instead. Signatures verified before loading code, plugins or
updates.

**SSRF and outbound requests.** Untrusted URLs validated against a scheme and host
allowlist, private/loopback/link-local ranges blocked after DNS resolution, each redirect hop
re-validated, cloud metadata endpoints unreachable.

**Configuration.** Debug mode and verbose errors off in release builds. Defaults and sample
accounts removed. Unused surface disabled. Data-at-rest protections and backup/export
settings deliberate rather than inherited.

**Supply chain.** Lockfile committed, versions pinned, no floating ranges or dynamic
versions in a release build, no plain-HTTP repositories, install hooks and CI steps reviewed
for what they can reach.

**Error handling.** Fail closed. Generic message to the caller, detail to the log. No
stack traces to users. Empty `catch` blocks reviewed: a swallowed exception hides the attack
and often converts a failed check into a pass.

**LLM and agent features.** Untrusted text cannot steer a model that holds privileged tools.
Model output treated as untrusted input before any sink — SQL, shell, HTML, code, a tool
argument. Tools minimal and scoped, destructive ones behind human approval. Agent
credentials short-lived and scoped. Retrieval enforces the caller's permissions. No secret
or authorization logic in a system prompt: assume it is extractable. Generated code
sandboxed. Per-request caps on tokens, tool calls and cost.

### 4. Triage every candidate

A pattern match is not a vulnerability. Confirm all four before reporting, in order:

1. **Is the input really attacker-controlled?** Trace it to an entry point from step 2. A
   value that only ever arrives from a constant, an enum, a trusted config or a value the
   platform guarantees is not an injection source.
2. **Is the sink reachable with that input?** Look for the validation, allowlist, ORM,
   prepared statement, framework escaping or auth middleware that already sits in between.
3. **What is the blast radius?** Who can trigger it, what do they get, and does it cross a
   trust boundary? Severity follows this, not the category name.
4. **Can the attacker perform every step?** Each step must be possible from their position.
   If a step needs a capability the code does not show them having, the finding is "needs
   verification", not "high".

If reachability cannot be settled from the code available, say that, rather than asserting
either way.

#### Do not report

These are noise in nearly every review. Leaving them out is what makes the real findings
visible:

- Denial of service, resource exhaustion, memory/CPU consumption, regex DoS.
- Rate limiting and service overload, unless the change was supposed to add a limit.
- Missing hardening and absent defense-in-depth, where no concrete exploit path exists.
  Code is not expected to implement every best practice.
- Theoretical races and timing attacks. Report a race only with a concrete interleaving.
- Known vulnerabilities in third-party dependencies: that is a separate, tool-driven process.
- Memory safety in a memory-safe language.
- Findings in tests, fixtures, examples and documentation.
- Log spoofing, and the logging of non-sensitive data.
- Lack of audit logging.
- Missing validation on a field with no security consequence.
- SSRF where only the URL path is controlled, not the host or scheme.
- Client-side authorization gaps, where the server also enforces the check. Client-side code
  is untrusted by design.
- XSS in a framework that escapes by default (React, Angular, Vue, modern templating),
  unless the code uses an explicit raw-HTML escape hatch.

Local exceptions override this list. If a project's own documented threat model treats one of
these as in scope — an input-triggered freeze in an offline app, say, where there is no server
to absorb it — then it is in scope, and the finding should name the document that puts it there.

### 5. Report

Highest severity first. One block per finding:

```
[SEVERITY] Title — path/to/file.ext:LINE  (CWE-###, OWASP A##:2025)

What: the defect, in one or two sentences.
Path: this specific input reaches this specific sink, via these steps.
Impact: what an attacker gets, and who can do it.
Fix: the concrete change, with the API or pattern to use.
```

| Severity | Meaning |
|---|---|
| Critical | Remotely exploitable now, with no preconditions: RCE, auth bypass, mass data access |
| High | Directly exploitable, leading to compromise of another user's data or the system |
| Medium | Needs unusual preconditions, or the impact is limited to the attacker's own data |
| Low | A real but minor gap with a demonstrated, low-value path |
| Info | Hardening suggestion — say plainly that it is not a vulnerability |

State a confidence level for anything below Critical, and drop what you would score under
about 80%. **If nothing exploitable turned up, say exactly that.** Do not pad a report with
Info items to look thorough; a long report is how real findings get skipped.

## Dangerous sinks by language

Where to look first, once you know which language the change is in.

| Language | Look for |
|---|---|
| JavaScript / TypeScript | `eval`, `new Function`, `child_process.exec`, `innerHTML`, `dangerouslySetInnerHTML`, prototype pollution via merge, `vm` escapes, unvalidated `JSON.parse` into a trusted shape |
| Python | `eval`, `exec`, `pickle.loads`, `yaml.load` without `SafeLoader`, `subprocess(..., shell=True)`, `os.system`, f-strings into SQL, `tarfile.extractall`, `jinja2.Template` on user input |
| Java | `ObjectInputStream.readObject`, `Runtime.exec`, JNDI lookups, XML parsers with external entities on, reflection driven by input, `Class.forName` |
| Kotlin | Everything in Java, plus platform types from Java interop (`!!` and implicit non-null), reflection, and whole-object logging via `data class` `toString()` |
| C# | `BinaryFormatter`, `JavaScriptSerializer`, `TypeNameHandling.All`, raw SQL strings, `Process.Start` with a composed argument string |
| Go | `exec.Command` with a shell, `text/template` where `html/template` belongs, `filepath.Join` on untrusted input without a confinement check, unchecked integer conversions |
| Rust | `unsafe` blocks, `from_utf8_unchecked`, panics on untrusted input in a service, `Command` with a shell, deserialization into types with custom `Deserialize` |
| PHP | `include`/`require` on input, `unserialize`, `==` on hashes (type juggling), `extract`, `system`/`passthru` |
| Ruby | `Marshal.load`, `YAML.load`, `eval`, `send` with an input-derived name, backticks and `system`, `Kernel#open` |
| C / C++ | `strcpy`, `strncpy` (no termination), `sprintf`, `alloca`, unchecked arithmetic before an allocation, format strings from input, use-after-free |
| Swift / Objective-C | `NSKeyedUnarchiver` without secure coding, URL-scheme handlers, force unwraps on untrusted input, keychain access-class choices |
| Shell | Unquoted expansions, `eval`, `curl ... \| sh`, filenames parsed from `ls`, `rm -rf` with an unset variable |
| SQL | Dynamic SQL built in a stored procedure, `GRANT` beyond need, functions running as definer |
| Terraform / IaC | `0.0.0.0/0` ingress, public buckets, plaintext secrets in state or variables, over-broad IAM |
| Dockerfile | `root` user, secrets in layers or `ARG`, `latest` tags, `ADD` from a URL |
| CI config | `pull_request_target` with a checkout of the fork's head, secrets exposed to fork PRs, unpinned third-party actions |

## Platform notes

**Mobile.** Components exported beyond what the app needs; an exported receiver that handles
a privileged broadcast but does not require the matching system permission; mutable
`PendingIntent`s; intent redirection (an intent received as an extra and then launched);
sensitive data in implicit intents rather than explicit ones; backup and device-transfer
flags that let the app's private data off the device; sensitive content in notifications on a
lock screen, or in the recents screenshot; a biometric or PIN gate that hides the UI without
actually gating data access; a WebView with JavaScript enabled loading anything derived from
input; clipboard data not marked sensitive.

**Server.** CORS with credentials and a reflected or wildcard origin; CSRF on state-changing
routes; open redirects; mass assignment from a request body into a model; a debug endpoint
left routable; a health or metrics endpoint exposing internals.

**Desktop and CLI.** World-writable install or config paths that a less-privileged user can
replace; a privileged helper with a weak IPC check; updates applied without signature
verification; a temp file created predictably in a shared directory.

## OWASP Top 10:2025

The 2025 list renamed three categories and added two; much material online still cites the
2021 numbering, so cite these.

| # | Category |
|---|---|
| A01 | Broken Access Control (now includes SSRF) |
| A02 | Security Misconfiguration (now includes XXE) |
| A03 | Software Supply Chain Failures *(new)* |
| A04 | Cryptographic Failures |
| A05 | Injection |
| A06 | Insecure Design |
| A07 | Authentication Failures |
| A08 | Software or Data Integrity Failures |
| A09 | Security Logging and Alerting Failures |
| A10 | Mishandling of Exceptional Conditions *(new)* |

For LLM features, the OWASP Top 10 for LLM Applications (2026) runs LLM01 Prompt Injection,
LLM02 Sensitive Information Disclosure, LLM03 Excessive Agency, LLM04 Supply Chain, LLM05
Data and Model Poisoning, LLM06 Unbounded Consumption, LLM07 Misinformation, LLM08 Hidden
Context Exposure, LLM09 Vector and Embedding Weaknesses, LLM10 Improper Output Handling. For
agents, the Agentic Applications list (2026) runs ASI01 Goal Hijack through ASI10 Rogue
Agents. ASVS 5.0 renumbered every chapter and its IDs do not map to 4.0's — cite 5.0 only.

## Working with a project's own rules

Before reporting, read the repository's `CLAUDE.md`, `AGENTS.md`, contributing guide and any
threat model or security docs. A project-specific rule — what must never be logged, what must
never be committed, which data is sensitive — is a real requirement, and a change that breaks
one is a finding worth reporting with the rule quoted, even where the generic checklists above
would pass it.
