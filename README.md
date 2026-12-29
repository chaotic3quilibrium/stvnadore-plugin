# STVN Language Support for IntelliJ IDEA (`ij_stvnadore_plugin`)

[![STVN IntelliJ Platform Plugin](https://img.shields.io/badge/STVN-2.1.0-blue.svg)](https://github.com/chaotic3quilibrium/stvnadore-plugin/blob/main/docs/STVN_IDE_AUTHORING_GUIDE.md)
[![IntelliJ Platform](https://img.shields.io/badge/IntelliJ%20Platform-2025.3-blue.svg)](https://plugins.jetbrains.com/)
[![Gradle IntelliJ Plugin](https://img.shields.io/badge/Gradle%20IntelliJ%20Plugin-2.16.0-green.svg)]()
[![Grammar-Kit](https://img.shields.io/badge/Grammar--Kit-2023.3.0.3-orange.svg)]()
[![Null Safety](https://img.shields.io/badge/NullMarked-JSpecify%201.0.0-brightgreen.svg)]()

Provides clean-sheet **STVN 2.1.0** language support, pure-IR compiler diagnostics, CPU-bias-free validation, interactive refactoring, three-tier schema registry publishing and remote catalog browsing, and hermetic CAS schema & payload projections for IntelliJ IDEA `2025.3+`.

---

- Version: 2.1.0 - 2026.12.29

---

**Table of Contents**

<!-- TOC -->
* [STVN Language Support for IntelliJ IDEA (`ij_stvnadore_plugin`)](#stvn-language-support-for-intellij-idea-ij_stvnadore_plugin)
  * [Key Features](#key-features)
    * [1. Interactive Authoring & Scaffolding](#1-interactive-authoring--scaffolding)
    * [2. Visual Inlay Badging & Per-Hop Navigation](#2-visual-inlay-badging--per-hop-navigation)
    * [3. Sub-Token Precision Diagnostics](#3-sub-token-precision-diagnostics)
    * [4. Hermetic CAS Schema & Payload Projection](#4-hermetic-cas-schema--payload-projection)
    * [5. Enum Subset Filtering & Derivation](#5-enum-subset-filtering--derivation)
    * [6. Semantic Inspections & Quick-Fixes](#6-semantic-inspections--quick-fixes)
    * [7. Context-Aware Code Completion](#7-context-aware-code-completion)
    * [8. Enhanced Hover Documentation](#8-enhanced-hover-documentation)
    * [8b. Polyglot Fenced Strings & Delimiter Invariants (Rule STR-04)](#8b-polyglot-fenced-strings--delimiter-invariants-rule-str-04)
    * [9. Byte 4 Wire Framing Awareness](#9-byte-4-wire-framing-awareness)
    * [10. Package Enclaves & Lexical Scoping (STVN 2.0)](#10-package-enclaves--lexical-scoping-stvn-20)
    * [11. Canonical 6-File Taxonomy (`.stvn`, `.stvn_i`, `.stvn_d`, `.stvn_di`, `.stvn_b`, `.stvn_bd`)](#11-canonical-6-file-taxonomy-stvn-stvn_i-stvn_d-stvn_di-stvn_b-stvn_bd)
    * [12. String & Collection Capacity Governance (STVN 2.0)](#12-string--collection-capacity-governance-stvn-20)
    * [13. Native Code Formatter & Dual Projections (STVN 2.0)](#13-native-code-formatter--dual-projections-stvn-20)
    * [14. First-Class Rename Refactoring (Shift+F6)](#14-first-class-rename-refactoring-shiftf6)
    * [15. Interactive Namespace Dependency Browser](#15-interactive-namespace-dependency-browser)
    * [16. Three-Tier Schema Registry Publishing, `409` Diff, Nominal Epoch Evolution & Remote Browser (STVN 2.1.0)](#16-three-tier-schema-registry-publishing-409-diff-nominal-epoch-evolution--remote-browser-stvn-210)
  * [Action Registrations](#action-registrations)
  * [Inspection Registrations](#inspection-registrations)
  * [IDE Settings & Configuration](#ide-settings--configuration)
  * [Building and Verification](#building-and-verification)
    * [Prerequisites](#prerequisites)
    * [Build Commands](#build-commands)
* [Support](#support)
  * [License](#license)
    * [GNU AFFERO GENERAL PUBLIC LICENSE](#gnu-affero-general-public-license)
    * [REALLY HATE the GNU AFFERO GENERAL PUBLIC LICENSE, a.k.a. AGPLv3?](#really-hate-the-gnu-affero-general-public-license-aka-agplv3)
    * [FYI, I'd prefer to move stvnadore-plugin to an Apache 2.0 license](#fyi-id-prefer-to-move-stvnadore-plugin-to-an-apache-20-license)
    * [I'm not looking to win the lottery, I just don't want to work for free](#im-not-looking-to-win-the-lottery-i-just-dont-want-to-work-for-free)
  * [Release Notes](#release-notes)
    * [2.1.0](#210)
    * [2.0.1](#201)
    * [2.0.0](#200)
<!-- TOC -->

---

## Key Features

### 1. Interactive Authoring & Scaffolding

* **Schema Skeleton Generator (`Alt+Enter` on `:body`)**: Automatically generates a complete, valid data skeleton matching the document's resolved `:type` contract, attaching tab-stops to each mock literal for rapid data entry.
* **Trap 2 Map Auto-Healer (`Alt+Enter`)**: Detects flat lists authored in `:Map` slots and atomically converts them to canonical paired bracket syntax (`{["key" "val"]}`).

### 2. Visual Inlay Badging & Per-Hop Navigation

* **Unified Renamed `:use` Alias Trajectories**: Starts `:body` inlay badges at the local renamed `UseMapAlias` token across scalar, `:Enum`, temporal, algebraic sum, and composite slots (for example `:ValveMode (-> :cooling/manifold/CoolantValveMode -> :Enum)`) while collapsing unrenamed `#strip` and identity `:Port :Port` projections cleanly without duplicate hops.
* **Scope-Verified Lexical Short Names & Full-FQNI Toggle**: Displays in-scope short nominal identifiers by default (`:JsonValue #6 (-> :JsonObject)`) whenever unambiguously bound via `:use [ ... { #strip } ]`, identity `UseMapAlias`, or same-`:package` co-location, falls back automatically to full canonical FQNIs when unimported or colliding (`E006`), preserves two-hop `UseMapAlias` traces, and supports **Always show full package paths (FQNIs) in nominal type hints** under **Settings | Editor | Inlay Hints | STVN | Type Inlay Hints** and **Settings | Languages & Frameworks | STVN**.
* **Per-Hop `Ctrl+Click` Type Navigation**: Binds each nominal hop in an inlay badge independently so clicking `:ValveMode` jumps to the local `:use` alias declaration and clicking `:cooling/manifold/CoolantValveMode` jumps to the upstream `:package` `TypeDefinition`.
* **Recursive Sum-Wrapped Container Descent & Variant Materialization**: Renders interior child inlays recursively across explicit, implicit, and mixed `:Union` (`#1..#N`), `:Option` (`#Some`/`#S`), and `:Either` (`#Left`/`#Right`/`#L`/`#R`) wrappers over `:Map`, `:Seq`, `:Set`, and `:Tuple` containers with a single unified closing-delimiter trajectory badge and 1-click `[#Tag]` materialization.
* **Closing Container Signatures**: Displays type signatures on closing delimiters (for example `):Tuple(:Int :String)` and `}:JsonValue #6 (-> :JsonObject)`).

### 3. Sub-Token Precision Diagnostics

* Underlines only the specific offending leaf literal when type mismatches occur.
* Enforces the **Structural Immunity Invariant**: errors in `:body` literals never highlight the root enclosure `{ ... }` or `:defs` block, and errors in included modules route directly via `StvnDiagnostic.sourcePath()` to the matching `:include` path literal.

### 4. Hermetic CAS Schema & Payload Projection

* **3-Submenu VOP Projection Matrix (`STVN >` & `BuildMenu`)**: Separates non-destructive hermetic `.stvn_d` schema extraction (`Pretty` & `Compact CAS`), non-destructive hermetic `.stvn` payload extraction (`Pretty` & `Compact`), and undoable in-place buffer canonicalization (`Pretty IR` & `Compact IR`) with `ActionUpdateThread.BGT` self-overwrite guards.
* **Offline & CI Repository Staging (`Compact CAS`) & Gate 1/2 Pre-Flight**: Exports deterministic zero-padded hermetic `.stvn_d` (`#kind #DEFS`) CAS preimage artifacts and validates `.stvn_d` and `.stvn_di` schemas offline through **Publish Schema to Repository...** before any network I/O occurs.

### 5. Enum Subset Filtering & Derivation

* **Syntax Support (`#filterIncl`, `#filterExcl`)**: Author nominal type aliases that constrain an existing base `:Enum` or intermediate subset.
* **Inclusive Filtering (`#filterIncl`)**: Explicitly declares the exact permitted variant list.
* **Exclusive Filtering (`#filterExcl`)**: Subtracts specific variants from the parent enum definition.
* **Transitive Derivation**: Supports multi-tier subset specialization chains across local and imported modules.

```stvn
:defs {
  :Environment :Enum[#LOCAL #DEV #STAGING #CANARY #PROD]
  :DeployEnv   { #filterIncl [#DEV #STAGING #CANARY] } :Environment
  :CanaryOnly  { #filterExcl [#DEV #STAGING] } :DeployEnv
}
```

### 6. Semantic Inspections & Quick-Fixes

* **`StvnEnumSubset` Inspection**: Continuously validates enum subset rules with `ERROR` severity:
  1. **Relative Root Ordering**: Variants in filter lists must match the relative declaration order of the root `:Enum`.
  2. **Monotonic Narrowing**: Filter variants must exist in the immediate parent type.
  3. **Mutual Exclusivity**: `#filterIncl` and `#filterExcl` cannot coexist in the same metadata block.
  4. **Target Attachment Constraints**: Filter facets can attach only to nominal aliases of `:Enum` or existing subsets.
  5. **Non-Empty Constraints**: Filter brackets cannot be empty, and `#filterExcl` cannot remove all parent variants.
  6. **Payload Verification**: Leaf value literals must belong to the active subset variant set.
* **In-Place Reorder Quick-Fix (`Alt+Enter`)**: Offers `"Sort variants to match root enum declaration order"` to rewrite out-of-order variants into canonical root enum order via zero-shift token-only replacement (preserving all authored bracket spacing, column alignment, and comments).
* **VOP Nominal `#CONST` Discipline (`E008` Law 2 & `E027` Law 1 Quick-Fixes)**: Enforces Law 2 Nominal `#CONST` Schema Discipline (`E008-ERR_INLINE_CONST_SCHEMA_PROHIBITED` across `Pass A` and `Pass B` with `count == 1` anti-stacking across all 30 inspections, offering **`Use existing nominal type ':Type'`** at `Priority.TOP` and **`Extract nominal type ':Type' in ':defs'`** with magnitude-aware `#s`/`#ms`/`#us`/`#ns` `:TimeEpoch` and `:DateTime` synthesis plus `Ctrl+Alt+L` fixed-point formatting) and Law 1 Symmetric Brand Partition (`E027-ERR_INCOMPATIBLE_NOMINAL_TYPE`, offering probe-verified **`Change '#CONST' type to ':TargetType'`** and **`Inline constant '#CONST' value`**).
* **Universal Unsigned Zero & Subnormal Zero-Tie Quick-Fixes (`E009`)**: Synchronizes `Pass A` and `Pass B` `1:1` on `E009-ERR_INVALID_NUMERIC_LITERAL` with zero `WARN_FLOAT_PRECISION_LOSS`, `E011`, `E012`, `E010`, `WARN_SUSPICIOUS_EPOCH_MAGNITUDE`, or `W003` stacking across all 30 inspections, offering **`Replace negative zero with '0.0'`** (preserving fractional scale such as `'0.00'` on `{ #exact } :Float`), **`Replace underflowing literal with '0.0'`** on continuous 32-bit and 64-bit IEEE-754 subnormal zero-ties, and **`Replace negative zero with '0'`** across decimal, hexadecimal, binary, and octal `:Int` and `:TimeEpoch` tokens whenever unsigned zero satisfies governing bounds and cardinality floors.

### 7. Context-Aware Code Completion

* **Bracketed Filter Authoring**: Inside `#filterIncl [<caret>]` or `#filterExcl [<caret>]`, completion suggests only valid variants from the parent enum, suppresses already declared variants to avoid duplicates, and sorts items by root enum order.
* **Subset Payload Domain Filtering**: In `:body` or data expressions expecting an enum subset, completion restricts suggestions strictly to valid subset variants, suppressing excluded variants across all ancestor tiers.

### 8. Enhanced Hover Documentation

* **Effective Variant Count**: Displays `Variant Count: N` reflecting the filtered subset cardinality rather than the root enum count.
* **Unrolled Structure**: Displays the active allowed variants unrolled as `:Enum[#A #B ...]`.
* **Derivation Lineage**: Details the immediate parent type and filter facet (for example `Parent: :PieceRole via #filterExcl [#PAWN #KING]`).
* **Resolution Path**: Traces transitive type aliases back to the root declaration (`:Terminal -> :Intermediate -> :RootEnum`).

### 8b. Polyglot Fenced Strings & Delimiter Invariants (Rule STR-04)

* **Standard Delimiters**: Standard opening fences follow canonical `"""[TAG]` (Rule STR-04), followed by optional horizontal whitespace and a newline, and close with matching `[TAG]"""`.
* **Symmetrical Recursive Nesting**: Exact-match scanning allows arbitrary nesting of inner fenced strings without premature termination.
* **Strict Language Discriminators**: Enforces character class `^[a-zA-Z0-9_.-]{1,256}$`, prohibiting whitespace, empty tags, quotes, and brackets.
* **Mismatched Tag Detection**: Identifies asymmetric closing tags (`"""[SQL]` ... `[JSON]"""`) and reports actionable errors.
* **In-Editor Quick-Fixes (`Alt+Enter`)**:
  * Balances mismatched delimiter tags bidirectionally from either opening or closing fence lines.
  * Repositions the editor caret directly onto the body line between delimiters following fix execution.
  * Pairs nested fenced strings via depth-aware sequential scanning.
  * Strips illegal characters and whitespace from tags.
  * Atomically supplies default tag `[FENCE]` and closes unclosed delimiters on the next line.
  * Deterministically inserts missing closing delimiters directly on the next line without swallowing downstream tokens.
* **Configurable Enter-Key Auto-Closing**: Automatically generates symmetrical `[TAG]"""` closing delimiters when pressing `Enter` after `"""[TAG]` under configurable `EXPANDED_THREE_LINE` or `TIGHT_TWO_LINE` shapes.
* **Interactive Live Template Launch**: Typing `[` immediately after three double-quote characters launches the `fence` Live Template with synchronized dual-tag variables.
* **Symmetric Simple, Escaped & Fenced String Conversion Intentions (`Alt+Enter`, `Priority.TOP` & `Priority.NORMAL`)**: Converts escape-free `"..."` literals (`Convert string literal to fenced string block`) and escaped `"..."` literals (`Convert escaped string to fenced string`) with strict mutual exclusion into canonical `"""[RAW]...[RAW]"""` blocks with bidirectional collision-safe tags (`RAW`, `RAW_1`, `RAW_2`, automatically expanding enclosing `:Map` `[key value]` entries into 4-slot multi-line symmetry with zero interior bracket padding on sibling entries), converts valid `"""[TAG]...[TAG]"""` blocks back to canonically escaped `"..."` strings (`Convert fenced string to escaped string`) under the 4-Rule Simple-String Escape Bijection (`\"`, `\\`, `\n`, `\t`, unescaped `/`, and uppercase `\u000D`, `\u0008`, `\u000C`, and `\uXXXX` for forbidden scalars) with context-sensitive `#preserveIndent` decoding and optional uppercase `\uXXXX` non-ASCII encoding, symmetrically escapes/unescapes non-ASCII characters inside simple strings (`Escape non-ASCII characters as \uXXXX` and `Unescape \uXXXX sequences to UTF-8`), heals incomplete opening fences into `"""[FENCE]...[FENCE]"""`, and ranks leaf string conversions #1 ahead of enclosing container layout actions.
* **Live Template (`fence`)**: Expands full fenced string templates with synchronized tag variables.
* **Full-Span `Shift+F6` Nearest-Delimiter Tag Renaming & Caret Restoration**: Invoke `Shift+F6` anywhere inside `[startOffset, endOffset]` of a balanced `"""[TAG]...[TAG]"""` block (including deep inside multi-hundred-line bodies) to snap to the closer delimiter, edit both `[TAG]` slots synchronously, and automatically restore your interior body caret and scroll position when **Restore original caret position after fence tag rename** is enabled (and optionally trigger in-place tag rename immediately after string fencing when **Start in-place fence tag rename after converting to fenced strings** is enabled).
* **Unified Canonical Fence-Delimiter Anchors & `Ctrl+Hover` Tooltips (`"""[TAG]` &harr; `[TAG]"""`)**: Navigate symmetrically between the canonical `[` anchors of `"""[TAG]` and `[TAG]"""` via `Ctrl+[` / `Ctrl+]` (`Ctrl+Shift+[` / `Ctrl+Shift+]` with selection, climbing cleanly to enclosing containers on a second press), `Ctrl+Shift+M` (*Move Caret to Matching Brace* ping-pong), or `Ctrl+Click` / `Ctrl+B` with `Ctrl+Hover` target-line tooltips, `Ctrl+Alt+Left` / `Ctrl+Alt+Right` navigation history, and zero `Ctrl+Hover` body underlining.
* **AST Fracture & Delimiter Collision Guard**: Rejects rename transactions colliding with delimiter sequences inside the payload (`[TAG]"""`, `"""[TAG]`) or violating the tag character class, preserving document integrity.

### 9. Byte 4 Wire Framing Awareness

* **Control Byte Inspection**: Verifies binary headers against the 1:3:4 bitwise layout of Byte 4 (`T` trailer flag, `STRAT` encoding strategy, `SCHEMA` identity strategy).
* **Hardware-Accelerated CRC-32C Trailer Detection**: Recognizes Bit 7 (`0x80`), validating 4-byte Little-Endian CRC-32C trailers appended at `limit - 4` to protect against payload corruption and truncation.
* **Encoding Strategy Sentinel `0x7` Handling**: Enforces protocol boundaries on Bits 6..4 (`0x70`), detecting sentinel `0x7` reserved for multibyte header extension frames.

### 10. Package Enclaves & Lexical Scoping (STVN 2.0)

* **`:package` Enclaves**: Author modular package enclosures (`:package :acme/domain { ... }`) inside `:defs` schemas, establishing formal multi-file lexical boundaries.
* **Lexical Imports (`:use`) & 4-Package Standard Library Prelude (`55` Symbols)**: Selectively import types and constants using direct-package `:use` statements inside `:defs` and `:package` blocks across user packages and all `4` Standard Library Prelude packages (`:org/stvnadore/prelude` [`17` types, `8` `#CONST`s], `:org/stvnadore/prelude/meta` [`4` types], `:org/stvnadore/prelude/ieee754` [`11` types], and `:org/stvnadore/prelude/ieee754/bits` [`15` types]) with zero child sub-package leakage.
* **Cross-File Scoped Resolution**: Resolves relative, absolute, and nested package identifiers seamlessly with full IDE navigation and type completion.

### 11. Canonical 6-File Taxonomy (`.stvn`, `.stvn_i`, `.stvn_d`, `.stvn_di`, `.stvn_b`, `.stvn_bd`)

* **Textual Payload Documents (`.stvn`, `.stvn_i`)**: First-class support for hermetic payload documents (`.stvn`, `#kind #BODY`) and modular payload documents with `:include` directives (`.stvn_i`, `#kind #BODY_INCLUDE`).
* **Textual Definitions Schemas (`.stvn_d`, `.stvn_di`)**: First-class support for hermetic definitions schemas (`.stvn_d`, `#kind #DEFS`) and modular definitions schemas with `:include` directives (`.stvn_di`, `#kind #DEFS_INCLUDE`).
* **Binary Payloads & Definitions (`.stvn_b`, `.stvn_bd`)**: Recognizes binary payload documents (`.stvn_b`) and binary definitions archives (`.stvn_bd`), plus reserved multi-part system substrates (`<name>.stvn_ir.stvn_i`, `<sha256>.stvn_cas.stvn`).

### 12. String & Collection Capacity Governance (STVN 2.0)

* **4-Way Orthogonal Capacity Suite (`Settings | Editor | Inspections | STVN | Governance | Capacity`)**: Independently governs `:Map` (`StvnMapCapacity`, entries), `:Seq` (`StvnSeqCapacity`, elements), `:Set` (`StvnSetCapacity`, elements), and `:String` (`StvnStringCapacity`, characters) under a tri-state `Capacity` parent category with independent `OptPane` thresholds (`[1, 16,777,216]`, default `4,096`).
* **Dual QuickFix Protocol**: In `WARNING` mode, provides primary QuickFixes to apply the configured threshold (`#maxSize N`, `0..N`, `1..N`) and secondary QuickFixes to apply the default allocation cap (`16,777,216`) at canonical 5-tier metadata rank.
* **Error Suppression Guard**: Under `ERROR` severity, suppresses the `16,777,216` QuickFixes so applied fixes satisfy the active error threshold.
* **Optional Payload & Constant Literal Scope**: Independently inspects `:body` and `#CONST` string, map, sequence, and set literals (`PW004`), offering atomic `Truncate` and `Widen` quick-fixes.

### 13. Native Code Formatter & Dual Projections (STVN 2.0)

* **Native Code Formatter (`Ctrl+Alt+L` / `Cmd+Alt+L`)**: Enforces canonical 2-space indentation hierarchy, column alignment, and the Zero-Tab Invariant across all files and selections.
* **Immutable Leaf Preservation**: Preserves user comments (`// ...`) and multiline fenced string bodies (`"""[TAG]...[TAG]"""`) without text distortion.
* **3-Submenu VOP Projection & Canonicalization Matrix (`STVN >`)**:
  * **Extract Hermetic Schema (`.stvn_d` — `#DEFS` Only)**: Copies (`Pretty` or `Compact CAS`) to clipboard or exports sibling `<stem>.stvn_d` without modifying source buffers.
  * **Extract Hermetic Payload (`.stvn` — Includes `:body`)**: Normalizes `#kind #BODY` and copies (`Pretty` or `Compact`) to clipboard or exports sibling `<stem>.stvn` from `.stvn_i` modules.
  * **Canonicalize Active Buffer In-Place**: Replaces active buffer with `Pretty IR` or `Compact IR` while preserving extension-compatible `#kind` (undoable via `Ctrl+Z`).
* **Comprehensive Authoring Loss Guard**: Intercepts in-place canonicalization when documents contain user comments, `:include` directives, `:package` enclaves, `:use` aliases, payload `#CONST` declarations, or unreferenced definitions, presenting a confirmation dialog with persistent project suppression.

### 14. First-Class Rename Refactoring (Shift+F6)

* **Unified Symbol Renaming**: Press `Shift+F6` on any nominal type definition, constant declaration, or package enclave `:use` alias to trigger synchronized in-place rename refactoring across the document and included files.
* **Value-Oriented Programming (VOP) Architecture**: Strictly decouples mutable identifier strings from immutable syntax kinds.
* **Bare Identifier Input**: Text input field initializes with bare names (`AccountHolder`, `DEFAULT_PORT`), eliminating sigil corruption (`::`, `:#`, `#:`) by design.
* **Canonical Presentation Projection**: Dialog header titles (`Rename Type Declaration ':AccountHolder'`), Find Usages trees, and Project Structure project canonical syntax (`:Type`, `#CONST`).
* **Fail-Closed Mutator Perimeter**: Rejects permissive parsing; invoking `setName()` or `handleElementRename()` with leading `:` or `#` immediately throws `IncorrectOperationException`.
* **Real-time Rename Validation**: `StvnRenameInputValidator` blocks sigil prefixes in real time with explicit footer errors, disabling the Refactor action until a bare identifier is entered.
* **Dual Search Everywhere Indexing**: Indexes symbols by both bare name and canonical prefixed name for zero-friction `Ctrl+N` / `Shift+Shift` navigation.
* **Precise Caret Anchoring**: Mixins override `getTextOffset()`, guaranteeing the refactoring template highlights the exact identifier token rather than enclosing block delimiters.
* **Atomic Cross-File Mutation**: Renaming declarations in modular schema files (`.stvn_di`) propagates atomically across all consumer documents (`.stvn`, `.stvn_i`).

### 15. Interactive Namespace Dependency Browser

* **Gutter Navigation Markers**: Displays interactive gutter icons on section headers (`:defs`, `:type`, `:body`). Clicking an icon opens the popup initialized to the target section scope.
* **Global Keyboard Shortcut (`Ctrl+Alt+N` / `Cmd+Alt+N`)**: Resolves the editor caret to determine the enclosing section scope, falling back to `:defs` scope when invoked outside `:type` or `:body`.
* **Structured 3-Row Header, Flush-Left Bold Prefixes, `Alt+P` Prelude Toggle, `Alt+D` `:type` Mode & Type-Anywhere Filter**: Displays a static **`STVN Namespace Dependencies`** window caption above three flush-left (`x = 0`) header rows with bold prefixes (`**File:**`, `**Scope:**`, `**Scope:**`) and regular-weight values: Row 1 (`**File:** <filename>` with project-relative path tooltip + `Show Standard Library Prelude (Alt+P)` with popup-scoped `Alt+P` / `⌥P` shortcut and STE hover tooltip), Row 2 (`**Scope:** <scope> — <title> (<count> symbols)` dynamic summary + right-aligned `Direct :type references only (Alt+D)` checkbox toggling `Scope: :type` between full static `Root :type Schema Closure` by default and `Direct :type References Only`, initialized from **Settings | Languages & Frameworks | STVN** and displaying a non-intrusive STE conservative upper-bound notice on `Scope: :body` if analysis reaches the configurable `500 ms` time limit), and Row 3 (`**Scope:**` + clean `:defs` / `:type` / `:body` radio buttons with popup-scoped `Alt+1..3` shortcuts and STE tooltips + live `SearchTextField` with `Alt+F` / `Ctrl+F` / `Cmd+F` focus-and-select-all shortcuts, type-anywhere `[A-Za-z0-9:#/_.-]` and `BackSpace` auto-focus, `Up`/`Down`/`PageUp`/`PageDown`/`Enter` table navigation, and prioritized `Name -> Upstream Target -> Source -> Resolved Type` match ranking). Sections absent from `#DEFS` / `#DEFS_INCLUDE` schemas remain disabled (`setEnabled(false)`) with explanatory STE tooltips, and `Scope: :body` prunes uninstantiated `:Union`, `:Either`, and `:Option` (`#None`) branches as well as empty `[]` / `{}` element schemas via a zero-pre-scan `O(prefix)` saturation short-circuit.
* **5-Column Spreadsheet Grid (`JBTable`, `JBTableHeader` & `JBPopup`) with Automatic Initial Water-Fill Fit**: Automatically executes center-preserving Two-Layer water-filling column and window fitting on initial `Ctrl+Alt+N` open so all 5 columns appear unclipped with zero horizontal scrollbar whenever monitor width permits. Configured with native left-aligned `JBTableHeader` headers (`Name` through `Resolved Type`), `JTable.AUTO_RESIZE_OFF`, horizontal scrolling as needed, Unicode-code-point-safe Finder-style middle (`MIDDLE`, preserving configurable trailing suffix code points) or trailing (`TRAILING`) single-glyph `…` (`U+2026`) cell truncation with full-value hover tooltips, a compact default-locked right-aligned `Use Depth` column with header lock indicator and constructive VOP grounding header tooltip, double-click header divider right-sizing (deconflicted from sort toggles), 2-stage progressive `Alt+R` / `Ctrl+Alt+R` (Press 1 right-sizes unlocked columns to full unconstrained widths in place; Press 2 fits the popup window) and direct 1-step `Alt+Shift+R` multi-column water-filling screen-clamped window fitting (capping only wide overflowing unlocked columns so narrow columns retain `100%` natural width and `Use Depth` remains `100%` visible without a horizontal scrollbar, cycling naturally with subsequent `Alt+R` / `Ctrl+Alt+R` presses), and a 4-item right-click header width-lock menu (`Lock Column Width`, `Right-Size Column`, `Right-Size All Unlocked Columns (Alt+R)`, `Fit Window to Rows & Columns (Alt+Shift+R)`):
  1. `Name`: In-scope local `:Type`, `#CONST`, or `UseMapAlias` token (enforcing § 4.2 `:use` eviction).
  2. `Source`: Origin file name, `:package` enclave path, or `prelude.stvn_core.stvn_d`.
  3. `Upstream Target`: Canonical upstream FQNI (`:cooling/manifold/CoolantValveMode`, `#cooling/manifold/DEFAULT_VALVE_MODE`), or `—` when declared directly in root `:defs`.
  4. `Resolved Type`: Compact canonical STVN 2.0.0 underlying schema (`:Tuple(:ValveMode :LoopTempC :Int :Boolean :ZoneFlowMap)`, `{ #minSize 4 #maxSize 24 #minIncl "PKT-0000" #maxIncl "PKT-ZZZZ" #preserveIndent #TRUE #regex "^PKT-[A-Z0-9-]+$" } :String`) sorted strictly in § 6.1 5-tier decimal facet order (`1.1.1` through `5.0`).
  5. `Use Depth`: Unified SCC-safe Bottom-Up VOP Grounding Depth across all three scopes (`:defs`, `:type`, and `:body`: `0` when grounded on built-in primitives or root `:Enum`; `1 + max(referenced symbol depths)` across derived types, subsets, composites, and constants) paired with deterministic declaration/import tie-breaking so switching scopes or toggling `Alt+D` / `Alt+P` filters rows vertically in place without reordering.
* **Synthetic Prelude & Control-Plane Navigation**: Double-clicking or pressing `Enter` on a prelude or `:org/stvnadore/repo/v1` symbol opens a read-only `LightVirtualFile` (`prelude.stvn_core.stvn_d` or `repo_api_v1.stvn_repo.stvn_d`) positioned at the nominal declaration.

### 16. Three-Tier Schema Registry Publishing, `409` Diff, Nominal Epoch Evolution & Remote Browser (STVN 2.1.0)

* **Three-Tier Registry Configuration (`Settings | Tools | STVN Schema Registries`)**: Separates personal IDE-wide profiles (`stvnadore-registries.xml`, pre-seeded with `Local Sandbox` at `http://127.0.0.1:8080`), VCS-shareable project profiles (`.idea/stvnadore-registries.xml`, `schemaVersion = 1`, zero secrets), and developer-local workspace selections (`.idea/workspace.xml`), storing all Bearer API tokens exclusively in OS `PasswordSafe`.
* **Live `application/stvn-bin` `Test Connection` & Environment-Tier Safety Latch**: Probes `GET /api/v1/health` off-EDT under cancellable progress over Strategy `0x07` (`0x87`) `application/stvn-bin; proto=1` frames and blocks saving `Staging` or `Production` profiles when a probed server reports `#LOCAL_SANDBOX` mode.
* **Bundled `:org/stvnadore/repo/v1` Control-Plane Schema Parity**: Exposes all `36` control-plane types in read-only `repo_api_v1.stvn_repo.stvn_d` for `:use [ :org/stvnadore/repo/v1 { #strip } ]` completion, `Ctrl+Click` navigation, hover documentation, and zero-warning `30`-inspection validation with zero transitive Prelude leakage.
* **Cancellable Client-Side Gate 1/2 Pre-Flight (`Publish Schema to Repository...`)**: Available strictly on non-system `.stvn_d` and `.stvn_di` files (`STVN >` and `BuildMenu`), validating unsaved editor buffers via `StvnCatalogSchemaValidator.prepareForPublication`, blocking all network I/O on failure, and projecting `0`-based USV spans via `StvnSourceOffsets` into clickable `[Open <file> at Line L:C]` UTF-16 editor links.
* **Environment-Tiered Pre-Publish Review, `LOCAL_SANDBOX` Fast-Path & Production Gate**: Inspects target profile, canonical `<name>.<domain>.stvn_d` identity, 64-character Document `cas_hash`, exported `:Type` Strategy `0x07` SHA-256 and Strategy `0x06` UUIDv8 wire digests, collapsible read-only `.stvn_d` source preview (`AstPrettyPrinter` 2-space projection for `.stvn_di`, comment-preserving source for `.stvn_d`), optional `Supersedes CAS Hash` lineage selector populated asynchronously with same-`#domain` catalog candidates, and a live off-EDT `X-STVN-Dry-Run: true` verdict badge. Supports per-file duplicate-click-locked background fast-publishing on `LOCAL_SANDBOX` and enforces the irreversible `"I confirm permanent, irreversible publication to Production"` confirmation checkbox on `Production` profiles.
* **1-Click `409` Public `DiffManager` Viewer, Sandbox Rebind & Nominal Epoch Evolution**: Matches sealed `#Right :SchemaConflictDetail` (`#SCHEMA_CONFLICT` and `#STALE_SANDBOX_CAS`) vs. `#Left :AliasConflictDetail` (1:1 Nominal Bijectivity) outcomes without string-matching error prose, opening IntelliJ's native STVN side-by-side Diff Viewer (`DiffManager` + `SimpleDiffRequest`) over SHA-256-verified remote `.stvn_d` artifacts, supporting optimistic `If-Match-CAS` **Replace Draft in Local Sandbox** rebinding, and executing single-step undoable **Evolve Schema to Next Nominal Epoch...** (`Stvn.EvolveSchemaNominalEpoch`) refactoring that mints `<base>_v<N+1>.<domain>.<ext>`, advances `:meta #name`, local `:package .../v<N+1>` paths, and intra-document references, and pre-fills `supersedes_cas_hash`.
* **Escaped Post-Publish Receipt Balloons & Interactive Remote Schema Registry Browser (`Browse Remote Schema Registry...`)**: Emits XML-escaped `201 Created`, `200 Idempotent Match`, `202 Accepted` (`NotificationType.WARNING`), and `200 Local Sandbox Draft Replaced` balloons displaying non-blocking warning counts (`> 0`) with 1-click **Copy CAS Hash**, **Copy CAS URI**, and **Open in Remote Browser** actions. **Browse Remote Schema Registry...** (`Stvn.BrowseRemoteSchemaRegistry`, available under `STVN >` and **Tools | Browse Remote Schema Registry...** even in empty projects) reuses `StvnNamespaceColumnManager.ColumnSchemaConfig` and `StvnPopupTableSupport` across `Domain | Schema Name | Document CAS Hash | Supersedes | Created At` (`MIDDLE` ellipsis on 64-hex hash columns, `TRAILING` on text/UTC timestamp columns, `Alt+R` / `Alt+Shift+R` water-fill fitting, live 5-column `SearchTextField` persisted to `workspace.xml`, `Enter` read-only `LightVirtualFile` inspection, **Diff with Active Editor** supporting pretty-projected modular `.stvn_di` buffers, and path-traversal-guarded pure-Unix-`LF` **Save `.stvn_d` to Workspace...**).

---

## Action Registrations

In STVN `2.1.0`, `META-INF/plugin.xml` registers **30** `<localInspection>` implementations, **15** `<intentionAction>` implementations, and **19** active `<actions>` entries (`4` `<group>` menus and `15` `<action>` commands), plus **Settings | Tools | STVN Schema Registries** (`StvnRegistrySettingsConfigurable`) and the `"STVN Schema Registry"` balloon notification group.

| Action ID                                                            | Name                                                   | Menu Location                     | Shortcut / Trigger                                |
|:---------------------------------------------------------------------|:-------------------------------------------------------|:----------------------------------|:--------------------------------------------------|
| `Stvn.PublishSchemaToRepository`                                     | **Publish Schema to Repository...**                    | `STVN >` & Build Menu             | Active non-system `.stvn_d` or `.stvn_di` file    |
| `Stvn.EvolveSchemaNominalEpoch`                                      | **Evolve Schema to Next Nominal Epoch...**             | `STVN >`                          | Active non-system `.stvn_d` or `.stvn_di` file    |
| `Stvn.BrowseRemoteSchemaRegistry`                                    | **Browse Remote Schema Registry...**                   | `STVN >` & Tools Menu             | Any open project (empty project or STVN editor)   |
| `org.stvnadore.plugin.actions.StvnBuildExportSchemaCompactCasAction` | **Export Hermetic STVN Schema (.stvn_d, Compact CAS)** | Build Menu                        | Active `.stvn_di`, `.stvn_i`, or `.stvn` file     |
| `org.stvnadore.plugin.actions.StvnExtractSchemaMenuGroup`            | **Extract Hermetic Schema (.stvn_d — #DEFS Only)**     | `STVN >` Submenu 1                | Clipboard & Sibling `.stvn_d` (`Pretty` / `CAS`)  |
| `org.stvnadore.plugin.actions.StvnExtractPayloadMenuGroup`           | **Extract Hermetic Payload (.stvn — Includes :body)**  | `STVN >` Submenu 2                | Clipboard & Sibling `.stvn` (`Pretty` / `Compact`)|
| `org.stvnadore.plugin.actions.StvnCanonicalizeInPlaceMenuGroup`      | **Canonicalize Active Buffer In-Place**                | `STVN >` Submenu 3                | `Replace Buffer with Pretty IR` / `Compact IR`    |
| `org.stvnadore.plugin.browser.StvnBrowseNamespaceAction`             | **Browse Namespace Dependencies**                      | Editor Popup Menu (`STVN`)        | `Ctrl+Alt+N` (macOS: `Cmd+Alt+N`)                 |
| `StvnBootstrapDocumentIntentionAction`                               | **Initialize STVN document structure**                 | Editor Intention                  | `Alt+Enter` (macOS: `⌥Enter`) on empty file       |
| `StvnAddMetaBlockIntention`                                          | **Add root :meta header**                              | Editor Intention                  | `Alt+Enter` when root `:meta` is absent           |
| `StvnSchemaSkeletonIntentionAction`                                  | **Generate schema data skeleton**                      | Editor Intention                  | `Alt+Enter` (macOS: `⌥Enter`) on `:body`          |
| `StvnCreateFencedStringIntention`                                    | **Convert string literal to fenced string block**      | Editor Intention                  | `Alt+Enter` on escape-free `"..."` or opener      |
| `StvnConvertEscapedStringToFencedIntention`                          | **Convert escaped string to fenced string**            | Editor Intention                  | `Alt+Enter` on escaped `"..."` string             |
| `StvnConvertFencedStringToSimpleIntention`                           | **Convert fenced string to escaped string**            | Editor Intention                  | `Alt+Enter` on `"""[TAG]...[TAG]"""` fenced block |
| `StvnEscapeNonAsciiInStringIntention`                                | **Escape non-ASCII characters as \uXXXX**              | Editor Intention                  | `Alt+Enter` on `"..."` containing raw `> 0x7F`    |
| `StvnUnescapeUnicodeInStringIntention`                               | **Unescape \uXXXX sequences to UTF-8**                 | Editor Intention                  | `Alt+Enter` on `"..."` containing safe `\uXXXX`   |
| `StvnExpandContainerIntention`                                       | **Expand container to multiple lines**                 | Editor Intention                  | `Alt+Enter` on single-line container              |
| `StvnCollapseContainerIntention`                                     | **Collapse container to single line**                  | Editor Intention                  | `Alt+Enter` on multi-line container               |
| `StvnCollapseChildElementsIntention`                                 | **Collapse child elements to single lines**            | Editor Intention                  | `Alt+Enter` on multi-line parent container        |
| `StvnExpandMapEntryIntention`                                        | **Expand map entry to multiple lines**                 | Editor Intention                  | `Alt+Enter` on single-line `[key value]` entry    |
| `StvnCollapseMapEntryIntention`                                      | **Collapse map entry to single line**                  | Editor Intention                  | `Alt+Enter` on multi-line `[key value]` entry     |
| `StvnExpandAllMapEntriesIntention`                                   | **Expand all map entries to multiple lines**           | Editor Intention                  | `Alt+Enter` on `:Map` `{ ... }` literal           |
| `StvnCollapseAllMapEntriesIntention`                                 | **Collapse all map entries to single lines**           | Editor Intention                  | `Alt+Enter` on multi-line `:Map` `{ ... }` literal|
| `StvnConsolidateDuplicateUseEntryQuickFix`                           | **Consolidate into earlier ':use' entry**              | Quick-Fix Intention               | `Alt+Enter` on complementary duplicate `:use`     |
| `StvnRemoveEmptyDirectiveStmtQuickFix`                               | **Remove empty ':use' / ':include' statement**         | Quick-Fix Intention               | `Alt+Enter` on empty `:use []` or `:include []`   |
| `StvnReorderEnumFilterVariantsQuickFix`                              | **Sort variants to match root enum declaration order** | Quick-Fix Intention               | `Alt+Enter` on out-of-order filter list           |
| `StvnUseExistingNominalTypeForConstantQuickFix`                      | **Use existing nominal type ':Type'**                  | Quick-Fix Intention               | `Alt+Enter` on Law 2 `E008` inline `#CONST` schema|
| `StvnExtractNominalTypeForConstantQuickFix`                          | **Extract nominal type ':Type' in ':defs'**            | Quick-Fix Intention               | `Alt+Enter` on Law 2 `E008` inline `#CONST` schema|
| `StvnChangeConstantTypeQuickFix`                                     | **Change '#CONST' type to ':TargetType'**              | Quick-Fix Intention               | `Alt+Enter` on Law 1 `E027` `#CONST` brand mismatch|
| `StvnInlineConstantValueQuickFix`                                    | **Inline constant '#CONST' value**                     | Quick-Fix Intention               | `Alt+Enter` on Law 1 `E027` `#CONST` brand mismatch|

---

## Inspection Registrations

All **30** `<localInspection>` registrations declared in [`plugin.xml`](file:///c:/Projects/Java/stvnadore/ij_stvnadore_plugin/src/main/resources/META-INF/plugin.xml):

| Inspection Class                              | Short Name                        | Display Name                                          | Group Path                      | Default Level  |
|:----------------------------------------------|:----------------------------------|:------------------------------------------------------|:--------------------------------|:--------------:|
| `StvnVariantStyleInspection`                  | `StvnVariantStyle`                | Variant tag style inspection                          | `STVN / Style`                  |   `WARNING`    |
| `StvnBooleanValidityInspection`               | `StvnBooleanValidity`             | Boolean validity inspection                           | `STVN / Validity`               |    `ERROR`     |
| `StvnMapStructuralInspection`                 | `StvnMapStructural`               | Flat list in map slot inspection                      | `STVN / Structural`             |    `ERROR`     |
| `StvnDegradedSchemaInspection`                | `StvnDegradedSchema`              | Degraded schema payload evaluation                    | `STVN / Quality & Semantics`    | `WEAK WARNING` |
| `StvnDegenerateCompositeInspection`           | `StvnDegenerateComposite`         | Degenerate arity-1 composite schema                   | `STVN / Schema Design`          |   `WARNING`    |
| `StvnEnumSubsetInspection`                    | `StvnEnumSubset`                  | Enum subset filtering inspection                      | `STVN / Semantics`              |    `ERROR`     |
| `StvnFencedStringInspection`                  | `StvnFencedString`                | Fenced string delimiter inspection                    | `STVN / Syntax`                 |    `ERROR`     |
| `StvnLhsReservedTypeInspection`               | `StvnLhsReservedType`             | LHS reserved type inspection                          | `STVN / Semantics`              |    `ERROR`     |
| `StvnConstantRangeInspection`                 | `StvnConstantRange`               | Constant integer range inspection                     | `STVN / Validity`               |    `ERROR`     |
| `StvnFlatDocumentIncludeInspection`           | `StvnFlatDocumentInclude`         | Flat document include inspection                      | `STVN / Structural`             |    `ERROR`     |
| `StvnNestedPackageInspection`                 | `StvnNestedPackage`               | Nested package inspection                             | `STVN / Structural`             |    `ERROR`     |
| `StvnTrailingSlashInspection`                 | `StvnTrailingSlash`               | Trailing slash inspection                             | `STVN / Syntax`                 |    `ERROR`     |
| `StvnMapCapacityInspection`                   | `StvnMapCapacity`                 | Map capacity governance inspection                    | `STVN / Governance / Capacity`  |   `WARNING`    |
| `StvnSeqCapacityInspection`                   | `StvnSeqCapacity`                 | Sequence capacity governance inspection               | `STVN / Governance / Capacity`  |   `WARNING`    |
| `StvnSetCapacityInspection`                   | `StvnSetCapacity`                 | Set capacity governance inspection                    | `STVN / Governance / Capacity`  |   `WARNING`    |
| `StvnStringCapacityInspection`                | `StvnStringCapacity`              | String capacity governance inspection                 | `STVN / Governance / Capacity`  |   `WARNING`    |
| `StvnExcessiveExactFloatPrecisionInspection`  | `StvnExcessiveExactFloatPrecision`| Excessive exact float mantissa precision inspection   | `STVN / Governance`             |   `WARNING`    |
| `StvnFloatPrecisionLossInspection`            | `StvnFloatPrecisionLoss`          | Continuous float precision loss inspection            | `STVN / Numeric & Floating-Point`|  `WARNING`    |
| `StvnMetadataFacetInspection`                 | `StvnMetadataFacet`               | Metadata facet and block governance inspection        | `STVN / Governance`             |    `ERROR`     |
| `StvnStringCardinalityInspection`             | `StvnStringCardinality`           | String cardinality facet governance inspection        | `STVN / Governance`             |    `ERROR`     |
| `StvnDiscreteIntervalInspection`              | `StvnDiscreteInterval`            | Discrete interval bound governance inspection         | `STVN / Governance`             |    `ERROR`     |
| `StvnTemporalModeInspection`                  | `StvnTemporalMode`                | Temporal mode and unit facet governance inspection    | `STVN / Governance`             |    `ERROR`     |
| `StvnMetadataOrderInspection`                 | `StvnMetadataOrder`               | Metadata facet canonical ordering inspection          | `STVN / Governance`             |    `ERROR`     |
| `StvnRedundantFacetOverrideInspection`        | `StvnRedundantFacetOverride`      | Redundant metadata facet override inspection          | `STVN / Governance`             |   `WARNING`    |
| `StvnUnresolvedTypeInspection`                | `StvnUnresolvedType`              | Unresolved type reference inspection                  | `STVN / Semantics`              |    `ERROR`     |
| `StvnTabCharacterInspection`                  | `StvnTabCharacter`                | Tab character forbidden inspection                    | `STVN / Governance`             |    `ERROR`     |
| `StvnMissingMetaInspection`                   | `StvnMissingMeta`                 | Missing root metadata block inspection                | `STVN / Governance`             |    `ERROR`     |
| `StvnStemMismatchInspection`                  | `StvnStemMismatch`                | Document stem mismatch inspection                     | `STVN / Governance`             |   `WARNING`    |
| `StvnSuspiciousEpochMagnitudeInspection`      | `StvnSuspiciousEpochMagnitude`    | Suspicious epoch magnitude inspection                 | `STVN / Governance`             |   `WARNING`    |
| `StvnStringEscapeScrutinyInspection`          | `StvnStringEscapeScrutiny`        | Hazardous or ambiguous string escape sequence         | `STVN`                          |   `WARNING`    |

---

## IDE Settings & Configuration

Configure STVN language options under **Settings | Languages & Frameworks | STVN** and schema registry connection profiles under **Settings | Tools | STVN Schema Registries**.

```
Settings
├── Tools
│   └── STVN Schema Registries
│       ├── Active workspace registry profile (.idea/workspace.xml)
│       ├── [ ] Skip follow-up receipt dialog on clean HTTP 201 Created in Local Sandbox mode
│       ├── Profiles Table (IDE stvnadore-registries.xml + Project .idea/stvnadore-registries.xml)
│       ├── Bearer token stored exclusively in OS PasswordSafe
│       ├── Connect & Read Timeouts (100..120000 ms)
│       └── Test Connection (application/stvn-bin GET /api/v1/health + #LOCAL_SANDBOX tier latch)
└── Languages & Frameworks
    └── STVN
        ├── [X] Use long-form variants for algebraic sum types (e.g., #Left instead of #L)
        ├── [X] Show type inlay hints in editor
        ├── [ ] Always show full package paths (FQNIs) in nominal type hints (synced with Editor | Inlay Hints | STVN)
        ├── [X] Show type information on hover (Quick Doc)
        ├── [X] Enable redundant tag warnings (e.g., explicit #Some when implied)
        ├── [X] Enable tag form discrepancy warnings (e.g., #S vs #Some)
        ├── [X] Prefer implied algebraic sum types
        ├── [X] Prompt before in-place canonicalization removes authoring constructs
        ├── [ ] Escape non-ASCII characters as \uXXXX when converting to simple strings
        ├── [ ] Start in-place fence tag rename after converting to fenced strings
        ├── [X] Restore original caret position after fence tag rename
        ├── [X] Confirm before removing '//' comments when collapsing to a single line
        ├── [X] Confirm before converting fenced strings to escaped strings when collapsing to a single line
        ├── Nominal type alias expansion display mode: FULL | FIRST_HOP | ALIAS_TO_BASE | SYMBOL_ONLY | NONE
        ├── Fenced string Enter-key auto-closing style: EXPANDED_THREE_LINE | TIGHT_TWO_LINE
        ├── Reformat Code (Ctrl+Alt+L) engine mode: CORE_SOURCE_FORMATTER | PSI_STRUCTURE_PRESERVING | ...
        ├── Schema nested container wrapping (:defs & :type): PRESERVE_AUTHORED | EXPAND_NESTED
        ├── Payload nested container wrapping (:body & #CONST): PRESERVE_AUTHORED | EXPAND_NESTED
        ├── TimeEpoch Formatting: 12-Hour / 24-Hour UTC preview + suspicious magnitude warning toggle
        ├── Namespace Dependencies Browser
        │   ├── Cell ellipsis placement: Middle — Preserve Prefix & Suffix (Default) | Trailing — Preserve Prefix Only
        │   ├── Preserved suffix length (characters): 12 [4..32]
        │   ├── [ ] Default :type scope in Namespace Browser to direct references only
        │   └── Instantiated :body analysis time limit (ms): 500 [50..30000]
        └── Bootstrap Templates: Payload (.stvn) | Payload Include (.stvn_i) | Defs Schema (.stvn_d) | Defs Include (.stvn_di)
```

---

## Building and Verification

### Prerequisites

* JDK 21 LTS
* Local installation of `stvnadore-core:2.1.0` (`mvn clean install` in `ij_stvnadore_core`) and `stvnadore-repository-client:2.1.0` (`mvn clean install` in `ij_stvnadore_repository`)

### Build Commands

```bash
# Build plugin archive
./gradlew buildPlugin

# Run headless unit & architectural hygiene tests
./gradlew unitTest

# Run full verification, platform conformance & Javadoc gates
./gradlew check javadoc

# Launch sandboxed IntelliJ IDEA instance with STVN plugin loaded
./gradlew runIde
```

---

# Support

**Website:** <https://github.com/chaotic3quilibrium/stvnadore-plugin>

**Email:** [jim.oflaherty.jr@gmail.com](mailto:jim.oflaherty.jr+sprms@gmail.com)

---

## License

### [GNU AFFERO GENERAL PUBLIC LICENSE](https://github.com/chaotic3quilibrium/stvnadore-plugin/blob/main/LICENSE.md)

The stvnadore-plugin files are free software: you can redistribute it and/or modify it under the terms of the GNU Affero General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License for more details.

You should have received a copy of the [GNU Affero General Public License](https://www.gnu.org/licenses/agpl-3.0.en.html) along with this program. If not, see <https://www.gnu.org/licenses/>.

---

### REALLY HATE the GNU AFFERO GENERAL PUBLIC LICENSE, a.k.a. AGPLv3?

- It was chosen entirely because of Amazon's/AWS's (and many other wealthy corporations) historic abuses and exploitation of FOSS (Free Open Source Software)
- No Worries, I'd Love to Work with You

If the AGPLv3 doesn't work for you, I would LOVE to work with you to generate a **custom/different/commercial/non-profit/government license** for stvnadore-plugin.

Please email: <jim.oflaherty.jr+sprml@gmail.com>, letting us know what license you would prefer. I am happy to discuss this with you.

---

### FYI, I'd prefer to move stvnadore-plugin to an Apache 2.0 license

---

### I'm not looking to win the lottery, I just don't want to work for free

---

## Release Notes

### 2.1.0

- 2026.12.29
- **Phase 5C — Escaped Post-Publish Receipt Balloons, `ColumnSchemaConfig` Remote Schema Registry Browser & Final `2.1.0` Marketplace Sign-Off (`US-PUB-14`):** Wires `StvnPublishWorkflowCoordinator` and `StvnConflictResolutionDialog` by default so clicking **Open in Remote Browser** on any XML-escaped `201 Created`, `200 Idempotent Match`, `202 Accepted` (`NotificationType.WARNING`), or `200 Local Sandbox Draft Replaced` receipt balloon persists `lastBrowserDomainFilter` in `StvnWorkspaceRegistryState` and opens `StvnRemoteRegistryBrowserPopup` pre-targeted to the publishing profile and pre-selecting the published `cas_hash` row; extends `StvnNamespaceColumnManager.ColumnSchemaConfig` with per-column `NamespaceEllipsisMode` overrides (`MIDDLE` on 64-hex `Document CAS Hash` and `Supersedes`, `TRAILING` on `Domain`, `Schema Name`, and UTC ISO-8601 `Created At`) with zero duplicate table-layout code; introduces pure-Java `StvnRemoteRegistryBrowserFilter`, `StvnRemoteRegistryCatalogTableModel`, `StvnRemoteRegistryBrowserPopup`, and **Browse Remote Schema Registry...** (`Stvn.BrowseRemoteSchemaRegistry` in `STVN >` and `ToolsMenu`, `19` active `ActionUpdateThread.BGT` `<actions>`) supporting generation-cancelled off-EDT `:CatalogPage` pagination, `Enter` read-only `LightVirtualFile` inspection, side-by-side active-editor diffing (comparing against 2-space pretty-projected hermetic `.stvn_d` on modular `.stvn_di` buffers), path-traversal-guarded pure-Unix-`LF` workspace `.stvn_d` saving under `WriteCommandAction`, and fail-closed `TamperedPayloadRejected` blocking; and synchronizes `1:1` `2.1.0` Marketplace metadata across `META-INF/plugin.xml` and `build.gradle.kts`.
- **Phase 5B — Environment-Tiered Pre-Publish Review, `409` Public `DiffManager` Viewer, Sandbox Rebind & Nominal Epoch Evolution (`US-PUB-12` & `US-PUB-13`):** Upgrades `StvnPublishWorkflowCoordinator` with per-file concurrent submission locking (`StvnInFlightPublishGuard`), background `LOCAL_SANDBOX` fast-publication (`X-STVN-Expected-CAS`), XML-escaped `201`/`200`/`202`/rebind receipt balloons (`Copy CAS Hash`, `Copy CAS URI`, and Phase 5C `RemoteBrowserLauncher` hook), and modal `StvnPrePublishReviewDialog` presenting target profile selection, `<name>.<domain>.stvn_d` identity, 64-hex Document `cas_hash`, Strategy `0x07`/`0x06` `:Type` wire digest `JBTable`, collapsible read-only `EditorTextField` `.stvn_d` preview, async same-`#domain` `Supersedes CAS Hash` lineage selector, generation-cancelled off-EDT `X-STVN-Dry-Run: true` status badge with inline diff comparison, and the mandatory `Production` irreversible confirmation gate; adds `StvnConflictResolutionDialog` and `StvnDiffViewerLauncher` matching `#Right :SchemaConflictDetail` vs. `#Left :AliasConflictDetail` exhaustively over public IntelliJ OpenAPI `DiffManager` / `DiffContentFactory` / `SimpleDiffRequest` (`0` internal diff API usages) with cryptographic `TamperedPayloadRejected` blocking, optimistic `If-Match-CAS` sandbox draft replacement with in-place `#STALE_SANDBOX_CAS` refresh, and authoritative alias navigation; and registers **Evolve Schema to Next Nominal Epoch...** (`Stvn.EvolveSchemaNominalEpoch`, `18` active `ActionUpdateThread.BGT` `<actions>`) backed by `StvnNominalEpochPlanner`, `StvnPendingLineageService`, and single-step `Ctrl+Z` undoable `StvnNominalEpochEvolver`.
- **Phase 5A — Three-Tier Schema Registry Profiles, Bundled `:org/stvnadore/repo/v1` PSI Parity & Client-Side Gate 1/2 Pre-Flight (`US-PUB-10` & `US-PUB-11`):** Integrates unshaded `stvnadore-repository-client:2.1.0` (`0` JSON, web-server, or JDBC transitive dependencies) with automatic sibling `target/classes` sandbox hot-sync; extends `StvnPreludeBridge` with an immutable read-only `LightVirtualFile` (`repo_api_v1.stvn_repo.stvn_d`) resolving all `36` `:org/stvnadore/repo/v1` control-plane types and enum variants across `Ctrl+Click` navigation, hover cards, code completion, `:use` quick-fixes, and all `30` local inspections with strict direct-package `:use` isolation (`0` transitive Prelude or bare-name leakage); replaces the retired pre-GA single-URL prototype with the Three-Tier Registry Settings architecture (`StvnApplicationRegistries` pre-seeded with `local-sandbox` at `http://127.0.0.1:8080`, VCS-shareable zero-secret `.idea/stvnadore-registries.xml` `StvnProjectRegistries`, developer-local `workspace.xml` `StvnWorkspaceRegistryState`, public OpenAPI `PasswordSafe` Bearer credential storage with orphan cleanup, and **Settings | Tools | STVN Schema Registries** with cancellable `application/stvn-bin; proto=1` `Test Connection` probes blocking `Staging` / `Production` saves against `#LOCAL_SANDBOX` servers); and registers **Publish Schema to Repository...** (`Stvn.PublishSchemaToRepository`, `ActionUpdateThread.BGT`, strictly enabled on non-system `.stvn_d` and `.stvn_di` files) running cancellable off-EDT `StvnCatalogSchemaValidator.prepareForPublication` pre-flight over live unsaved `Document` buffers with `StvnSourceOffsets` astral USV-to-UTF-16 diagnostic coordinate projection, XML-escaped multi-diagnostic balloons, and clickable `[Open <file> at Line L:C]` editor links.

### 2.0.1

- 2026.12.18
- **Two-Tier IEEE-754 & RFC 8259 JSON Standard Library Prelude Alignment (`stvnadore-core` `2.0.1`):** Aligns `:use` package completion, multi-segment terminal short-name slicing (`lastIndexOf('/')`), direct-package `:use` membership isolation (`0` child `:org/stvnadore/prelude/ieee754/bits` symbol leakage into `:org/stvnadore/prelude/ieee754`), and `Pass A` / `Pass B` `Alt+Enter` `:use` quick-fixes across all `4` Standard Library Prelude packages (`55` authoritative symbols = `47` nominal `:Type`s + `8` regex `#CONST`s); upgrades `StvnTypeResolver` (`descendSchemaPath`, `matchesSchemaPattern`, and `resolvePsiBranchTraceWithIr`) with hybrid Pure-IR + `:EnumSubset`- and tuple-element-aware PSI `:Union` descent (including Guard 3 single-tuple and prefix/discriminator-matched multi-tuple fallback safety) so untagged `(#QUIET_NAN #POSITIVE 0)` on `:Ieee754BitExact64` and `#NEGATIVE_ZERO` on RFC 8259 `:JsonValue` render full clickable `[#3]` / `[#4]` / `[#2]` trajectories, interior element inlays, in-flight completion, 3-Zone sub-package hover cards, and multi-hop `#VARIANT` `Ctrl+Click` navigation (halting safely at `#filterExcl` boundaries); synchronizes `Pass A` (`0` inspections) and `Pass B` (`30` active inspections) `1:1` across all `12` contract rows of `ieee754_and_json_prelude_bridge_violations.contract.stvn_i` (`0` stacked duplicates, canonical packaged `:EnumSubset` FQNIs across direct, explicit `#k`, and implicit sum slots, `PW006` redundant tag detection on `#3 (#QUIET_NAN #POSITIVE 0)`, `Replace with '#NEGATIVE_ZERO'`, and `'1'` sNaN payload clamping); and aligns `Ctrl+Alt+N` `State B` PSI `:body` union pruning with `State A` across the `55`-symbol `Alt+P` Prelude catalog.
- 2026.12.13
- **Universal Unsigned Zero & Finite Numeric Domain Alignment (`stvnadore-core` `2.0.1`):** Synchronizes `Pass A` (`StvnExternalAnnotator`) and `Pass B` (`30` local PSI inspections) `1:1` on `E009-ERR_INVALID_NUMERIC_LITERAL` across all `4` new `shared-fixtures/syntax/invalid/bounds/` contracts (`53` `E009` rows, including astral USV-to-UTF-16 offset projection and IEEE-754 `2^-150` / `2^-1075` subnormal zero-tie boundaries) with zero secondary `WARN_FLOAT_PRECISION_LOSS`, `E011`, `E012`, `E010`, `WARN_SUSPICIOUS_EPOCH_MAGNITUDE`, or `W003` stacking; attaches `Priority.TOP` `IntentionPreviewInfo.DIFF` quick-fixes (**`Replace negative zero with '0.0'`** / **`'0.00'`**, **`Replace underflowing literal with '0.0'`**, and **`Replace negative zero with '0'`**) across metadata facets, `#CONST` declarations, and `:body` values (including implicit `:Option`/`:Either`/`:Union` unwrapping) while suppressing `'0'`/`'0.0'` on `#size`, `#maxSize`, unsigned `#maxExcl`, and `#maxExcl 0.0`; hardens `isValidFloatCandidateLiteral` against synthesizing negative zero or subnormal zero-ties; reports `In Violation` `E009` cards across `:body`, `#CONST`, and `MetadataValue` facet hovers while preserving Case B `Suspended (Degraded Schema)` `PW006` hover cards; and suppresses scalar inlays on `E009` literals while retaining `100%` of valid container sibling inlays.

### 2.0.0

- 2026.12.06
- Clean-Sheet Pure-IR Baseline
- **Gauntlet v12 Consolidated Plugin Remediation (`Targets 1` through `7`):** Integrates `StvnSourceOffsets` active-file USV-to-UTF-16 diagnostic coordinate projection (preserving cross-file `:include` string-literal pinning) and astral `4`-code-point `\u` / surrogate-pair invalid-escape scanning across `StvnSimpleStringHighlightingLexer`, `StvnStringEscapeHoverSupport`, and `StvnStringEscapeScrutinyInspection`; eliminates duplicate same-keyword `E009-ERR_MUTUALLY_EXCLUSIVE_FACETS` stacking across all `6` mutex groups (`Pass A` & `Pass B`) with `Pass A` **Remove duplicate facet** quick-fixes and keyword-only facet hover headers; adds magnitude-aware `#s`/`#ms`/`#us`/`#ns` `:TimeEpoch` scale synthesis across Law 2 **Use existing nominal type** and **Extract nominal type** quick-fixes; extends yellow `Degraded Schema Warning` hover cards across `[` / `]` map-entry brackets and interior container whitespace with balanced `PW006` parentheses; aligns `State B` pure-PSI nested nominal sum `#CONST` brand checks with `State A`; refines clickable `[#Tag]` inlay materialization to insert the minimal sound tag subset without redundant outer tags; and upgrades **STVN Available Packages** to full spreadsheet parity (`Alt+W` workspace module toggle, `0`-symbol `:package` exclusion, unbracketed `Origin`, untruncated `Exported Symbols` filtering, default-locked `Symbols` count column, and shared `Alt+R` / `Ctrl+Alt+R` + `Alt+Shift+R` water-filling window fitting across both STVN popups).
- **VOP Nominal `#CONST` Discipline (Law 1 Symmetric Brand Partition & Law 2 Nominal `#CONST` Schema Discipline):** Synchronizes `Pass A` (`StvnExternalAnnotator`) and `Pass B` (`StvnMetadataFacetInspection` + `StvnConstantSchemaDisciplineUtil`) `1:1` on `E008-ERR_INLINE_CONST_SCHEMA_PROHIBITED` with zero secondary diagnostic stacking across all `30` local inspections, adds `IntentionPreviewInfo.DIFF` quick-fixes for Law 2 (**`Use existing nominal type ':Type'`** at `Priority.TOP` `#1` and **`Extract nominal type ':Type' in ':defs'`** with temporal mode synthesis and `Ctrl+Alt+L` fixed-point alignment) and Law 1 `E027-ERR_INCOMPATIBLE_NOMINAL_TYPE` (multi-file `:include`-aware **`Change '#CONST' type to ':TargetType'`** with shared-constant collateral-regression protection and **`Inline value of '#CONST'`**), surfaces `PW006` + `:Type ⚠` degraded inlay badges and `Poisoned Constant Definition` hover cards on poisoned `#CONST` references across `State A` and `State B` while keeping brand-mismatched valid constants at `0` inlays, and enforces symmetric nominal brand and derived metadata bound lineage filtering in `#CONST` and facet auto-completion.
- **Confirmation-Guarded Single-Line Container & Map-Entry Collapse:** Enables **`Collapse container to single line`**, **`Collapse child elements to single lines`**, **`Collapse map entry to single line`**, and **`Collapse all map entries to single lines`** on multi-line containers and `[key value]` entries containing interior `//` comments or valid `"""[TAG]...[TAG]"""` fenced strings, stripping interior `//` comments while preserving standalone sibling and trailing `//` comments, converting enclosed fenced strings into canonically escaped `"..."` literals via schema-aware `#preserveIndent` decoding (`false` on `MetadataMap` string facets per Spec § 5.3 Rule 6) and the 4-Rule Simple-String Escape Bijection, rendering zero-dialog `IntentionPreviewInfo.DIFF` previews with single-step `Ctrl+Z` undo, and adding two independent confirmation toggles (`Confirm before removing '//' comments when collapsing to a single line` and `Confirm before converting fenced strings to escaped strings when collapsing to a single line`, both `true` by default) with per-toggle *Do not ask again* routing under **Settings | Languages & Frameworks | STVN**.
- **Surgical Complementary `:use` Consolidation Quick-Fix (`StvnConsolidateDuplicateUseEntryQuickFix`):** Attaches **`Consolidate into earlier ':use' entry`** (`Priority.TOP`, `IntentionPreviewInfo.DIFF`) ahead of **`Remove duplicate ':use' entry`** (`Priority.NORMAL`) across `Pass A` (`StvnExternalAnnotator`) and `Pass B` (`StvnFlatDocumentIncludeInspection`) whenever a duplicate same-scope `:use` entry (`E005-DUPLICATE_MODULE_IMPORT`) contributes `{ #strip }` or non-redundant `(canonicalLhs, rhs)` alias pairs (including 1-to-many VOP nominal rebrandings), relocating immediately attached `//` comments, collapsing consecutive blank lines, and maintaining `100%` `Ctrl+Alt+L` fixed-point parity while suppressing `Consolidate` on purely redundant duplicates.
- **Full-Span Fenced String `Shift+F6` Tag Rename, Unified Canonical Delimiter Anchors & `Ctrl+Hover` Delimiter Tooltips:** Expands `Shift+F6` across `[startOffset, endOffset]` of balanced `"""[TAG]...[TAG]"""` blocks with line-then-offset nearest-delimiter snapping and configurable interior caret/viewport restoration (`Restore original caret position after fence tag rename`, `true` default), adds optional post-conversion in-place tag renaming (`Start in-place fence tag rename after converting to fenced strings`, `false` default) across both forward fencing intentions, and unifies `Ctrl+[` / `Ctrl+]` (`StvnCodeBlockNavigationActionHandler` + `StvnFencedStringCodeBlockSupportHandler` with 2nd-press outward container climb), `Ctrl+Shift+M` (`StvnMatchBraceActionHandler`), `Ctrl+Click` / `Ctrl+B` (`StvnGotoDeclarationHandler` + `StvnFenceDelimiterNavigationTarget` with STE `Ctrl+Hover` target-line tooltips), and `Ctrl+Alt+Left` / `Ctrl+Alt+Right` history on the canonical `[` anchors of `"""[TAG]` and `[TAG]"""`.
- **Coordinate-Pinned `:use` / `:include` Quick-Fixes, 1-to-Many VOP Rebranding, Symmetric 4-Slot `MapEntry` Formatting & `\uXXXX` String Intentions:** Synchronizes `E006-NAMESPACE_COLLISION`, `E005-DUPLICATE_MODULE_IMPORT`, and illegal `:include` modifier `E002-STVN_SYNTAX_ERROR` across `Pass A` and `Pass B` (`count == 1`) with surgical `IntentionPreviewInfo.DIFF` quick-fixes (`Replace '#strip' with explicit symbol aliases`, `Remove duplicate ':use' entry`, `Remove duplicate ':use' alias mapping`, `Remove illegal modifier from ':include'`), supports 1-to-many VOP nominal rebranding across PSI and `Ctrl+Alt+N`, aligns all `24` golden formatting quartets and container layout intentions on 4-slot `MapEntry` symmetry, and adds symmetric `\uXXXX` simple-string escape/unescape intentions plus a configurable `Settings | Languages & Frameworks | STVN` toggle.
- **Repo-Wide `:package` Lexical Scope Isolation & Nominal `Resolved Type` Lineage:** Centralizes context-sensitive `:Type`, `#CONST`, `:Enum`, and Pure-IR schema resolution across all 30 inspections, quick-fixes, literal evaluators, hover cards, and completion contributors (`0` sibling `:package` or root `#strip` leakage), and renders merged 5-tier narrowed facets plus `(-> ... -> :Base)` parent lineage on derived nominal types in `STVN Namespace Dependencies` (`Ctrl+Alt+N`).
- **Unified `:use` Alias Inlay Hints & 3-Scope Namespace Browser:** Prepends renamed `UseMapAlias` head hops with independent per-hop `Ctrl+Click` navigation across all `:body` inlay slots (`State A` and `State B`) and upgrades `STVN Namespace Dependencies` (`Ctrl+Alt+N`) with a live `:defs` / `:type` / `:body` scope switcher, live symbol filter, disabled-section tooltips, and a 5-column zero-bracket-padded STVN 2.0.0 schema view.
- **Pure-IR Architecture:** Coupled exclusively to `stvnadore-core:2.0.0` immutable `org.stvnadore.core.ir.*` records (`StvnDocument`, `StvnDefsCatalog`, `StvnSchema`, `StvnValue`) via `StvnCompiledDocumentCache` with zero ANTLR CST coupling.
- **Canonical 6-File Taxonomy:** Supports `.stvn`, `.stvn_i`, `.stvn_d`, `.stvn_di`, `.stvn_b`, and `.stvn_bd` documents plus reserved multi-part system substrates (`<name>.stvn_ir.stvn_i`, `<sha256>.stvn_cas.stvn`).
- **95-Row Facet Matrix & Zero-Argument Bare Flags:** Enforces 5-tier canonical facet ordering, standalone bare flags (`#unsigned`, `#exact`, `#invertible`, `#ns`, `#us`, `#ms`, `#s`, `#offset`, `#zoned`, `#audited`, `#strip`), and inductive `#equatable` / `#comparable` trait healing.
- **CPU-Bias-Free Expression Space:** Evaluates integer widths, capacities, ordinals, union branch tags, and decimal bounds directly in `BigInteger` and `BigDecimal`.
- **Hermetic CAS Schema & Payload Projection (`STVN >` & `BuildMenu`):** Extracts non-destructive Pretty and Compact CAS hermetic `.stvn_d` (`#DEFS`) schemas and `.stvn` (`#BODY`) payloads for offline and CI repository staging alongside confirmation-guarded undoable in-place IR canonicalization.
