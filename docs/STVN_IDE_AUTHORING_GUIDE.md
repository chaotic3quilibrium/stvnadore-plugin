# STVN IDE Authoring Guide & Feature Handbook

- **Strongly Typed Value Notation (STVN 2.1.0) for IntelliJ Platform**
- *An Authoritative, Example-Driven Guide for Software Engineers, Data Engineers, and System Architects*

---

**Table of Contents**

<!-- TOC -->
* [STVN IDE Authoring Guide & Feature Handbook](#stvn-ide-authoring-guide--feature-handbook)
  * [1. Core Philosophy & Quick Start](#1-core-philosophy--quick-start)
    * [1.1 Mathematical Typing Meets IDE Ergonomics](#11-mathematical-typing-meets-ide-ergonomics)
    * [1.2 The Dual-Track Lexical Partition (Colon `:` vs. Hash `#`)](#12-the-dual-track-lexical-partition-colon--vs-hash-)
    * [1.3 Comparison Matrix: JSON vs. YAML vs. TOML vs. STVN 2.0.0](#13-comparison-matrix-json-vs-yaml-vs-toml-vs-stvn-200)
    * [1.4 60-Second Quick Start: Your First Valid STVN 2.0.0 Document](#14-60-second-quick-start-your-first-valid-stvn-200-document)
  * [2. Interactive Authoring & Scaffolding](#2-interactive-authoring--scaffolding)
    * [2.1 Schema-Driven Skeleton Generator (`Alt+Enter` on `:body`)](#21-schema-driven-skeleton-generator-altenter-on-body)
    * [2.2 Trap 2 Map Auto-Healer (`Alt+Enter` on Flat Lists in `:Map` Slots)](#22-trap-2-map-auto-healer-altenter-on-flat-lists-in-map-slots)
    * [2.3 Enum Subset Variant Reordering (`Alt+Enter` on Out-of-Order Filter Lists)](#23-enum-subset-variant-reordering-altenter-on-out-of-order-filter-lists)
    * [2.4 Resilient Payload Value Quick-Fixes & Container Layout Intentions](#24-resilient-payload-value-quick-fixes--container-layout-intentions)
  * [3. Visual Grammar & Inlay Hint Badging Guide](#3-visual-grammar--inlay-hint-badging-guide)
    * [3.1 Explicit vs. Inferred Sum Variant Tags](#31-explicit-vs-inferred-sum-variant-tags)
    * [3.2 Unified Renamed `:use` Alias Head Hops & Per-Hop `Ctrl+Click` Navigation](#32-unified-renamed-use-alias-head-hops--per-hop-ctrlclick-navigation)
    * [3.3 Temporal Primitives Inlay Hints & Four-Locus Hover Inspection](#33-temporal-primitives-inlay-hints--four-locus-hover-inspection)
    * [3.4 Container Closing Delimiter Signatures & `AliasExpansionMode` Settings](#34-container-closing-delimiter-signatures--aliasexpansionmode-settings)
    * [3.5 Enum Subset Domain Completion & Inlay Badging](#35-enum-subset-domain-completion--inlay-badging)
  * [4. Sub-Token Precision Diagnostics & Real-Time Inspections](#4-sub-token-precision-diagnostics--real-time-inspections)
    * [4.1 Pinpoint Leaf-Token Error Targeting](#41-pinpoint-leaf-token-error-targeting)
    * [4.2 Structural Immunity for `:meta`, `:defs`, `:type`, and Root Enclosures](#42-structural-immunity-for-meta-defs-type-and-root-enclosures)
    * [4.3 Real-Time Semantic & Governance Checkpoints](#43-real-time-semantic--governance-checkpoints)
    * [4.4 STVN 2.0.0 Structural, Validity & Governance Inspections](#44-stvn-200-structural-validity--governance-inspections)
  * [5. Navigation, Namespace Browser, Quick Documentation & Polyglot Fenced Strings](#5-navigation-namespace-browser-quick-documentation--polyglot-fenced-strings)
    * [5.1 Two-Hop `:use` Navigation & Module Hierarchies (`Ctrl+Click` / `Ctrl+B`)](#51-two-hop-use-navigation--module-hierarchies-ctrlclick--ctrlb)
    * [5.2 Interactive 3-Scope Namespace Dependencies Browser (`Ctrl+Alt+N`)](#52-interactive-3-scope-namespace-dependencies-browser-ctrlaltn)
    * [5.3 Quick Documentation & Nominal Lineage (`Ctrl+Q` / Hover)](#53-quick-documentation--nominal-lineage-ctrlq--hover)
    * [5.4 Polyglot Fenced Strings (Rule STR-04)](#54-polyglot-fenced-strings-rule-str-04)
    * [5.5 VOP Projection & Canonicalization Menu Matrix (`STVN >`)](#55-vop-projection--canonicalization-menu-matrix-stvn-)
    * [5.6 Package Enclaves (`:package`) & Lexical Imports (`:use`)](#56-package-enclaves-package--lexical-imports-use)
    * [5.7 Canonical 6-File Taxonomy (`.stvn`, `.stvn_i`, `.stvn_d`, `.stvn_di`, `.stvn_b`, `.stvn_bd`)](#57-canonical-6-file-taxonomy-stvn-stvn_i-stvn_d-stvn_di-stvn_b-stvn_bd)
    * [5.8 Sum Disambiguation, Hash Sigil Completion & Fault Isolation](#58-sum-disambiguation-hash-sigil-completion--fault-isolation)
    * [5.9 VOP Nominal `#CONST` Discipline (Law 1 & Law 2)](#59-vop-nominal-const-discipline-law-1--law-2)
  * [6. STVN 2.0.0 Data Type Cheat Sheet for Data Engineers](#6-stvn-200-data-type-cheat-sheet-for-data-engineers)
    * [6.1 Atomic Primitives & Metadata Facet Qualifications](#61-atomic-primitives--metadata-facet-qualifications)
    * [6.2 Composite & Collection Constructors: Tuples, Maps, Sequences & Sets](#62-composite--collection-constructors-tuples-maps-sequences--sets)
    * [6.3 Algebraic Sum Constructors: Options, Eithers & Unions](#63-algebraic-sum-constructors-options-eithers--unions)
    * [6.4 Enumerations & Subset Filter Facets (`#filterIncl`, `#filterExcl`)](#64-enumerations--subset-filter-facets-filterincl-filterexcl)
    * [6.5 Temporal Types: `:TimeEpoch` Scales & Tripartite `:DateTime` Modes](#65-temporal-types-timeepoch-scales--tripartite-datetime-modes)
    * [6.6 Two-Tier IEEE-754 & RFC 8259 JSON Standard Library Prelude](#66-two-tier-ieee-754--rfc-8259-json-standard-library-prelude)
    * [6.7 Bundled `:org/stvnadore/repo/v1` Control-Plane Schema, Pre-Publish Review, `409` Diff, Nominal Epoch Evolution & Remote Browser](#67-bundled-orgstvnadorerepov1-control-plane-schema-pre-publish-review-409-diff-nominal-epoch-evolution--remote-browser)
  * [7. Keyboard Shortcut Quick Reference](#7-keyboard-shortcut-quick-reference)
<!-- TOC -->

---

## 1. Core Philosophy & Quick Start

### 1.1 Mathematical Typing Meets IDE Ergonomics

Strongly Typed Value Notation (STVN 2.1.0) is a deterministic, human-readable data serialization language and algebraic type system governed by Value-Oriented Programming (VOP). Every payload compilation unit (`.stvn` or `.stvn_i`) establishes a single-pass verified contract between its root metadata (`:meta`), optional definitions (`:defs`), root schema (`:type`), and data payload (`:body`).

The STVN IntelliJ Platform Plugin (`ij_stvnadore_plugin`) couples directly to the immutable `org.stvnadore.core.ir` model to provide real-time authoring assistance:
* **Generates complete data skeletons** matching nominal and composite `:type` schemas with interactive tab-stops.
* **Renders multi-hop nominal and renamed `:use` alias inlay badges** with independent per-hop `Ctrl+Click` navigation and inferred sum-tag materialization.
* **Inspects symbol closures interactively** across `:defs`, `:type`, and `:body` scopes in a 5-column Namespace Dependencies Browser (`Ctrl+Alt+N`).
* **Pinpoints syntax, constraint, and trait violations** directly to the offending leaf token with 1-click remediation quick-fixes.

Live Link: [Mathematical Typing Meets IDE Ergonomics](https://mermaid.live/view#pako:eNp1U2FP2zAQ_Sun2xcmkiorbdrkA1JJ6dYJSiHZJlbzwcSXNsKxI8ehFMR_nxyohtjwp7P83rv37uQnzLUgjLGQeptvuLFwdsUMUwAATXu7NrzeQJpvqOKJVtbw3MKK4UybiktIs58L6PeCXgD7V4Y3e74709PZimEsqGgg29XUAFcCPiUXizRrGN6A7x9Ddr10ILurCa60tq8N30nNF4lDlSqXrSA416KV9FZjDyYlXPlPjLmghKt73rgEc2XJ-S3vCVwtZfkdlpLbQpsK0tYUPKd3DrLrZdcrTSYzFyu9I0lWK0hzXhRaCjJwMJH28NSJf_6APV-cTa5XDJdk_G-6hrmSfAcnXKypgYN4IkvegH8MsZvXRyInVxe_0tMVwyM_zXVNsOAVNTXPCU6M3jbOSWKNPHR2Fh-pTOeTry5He-tn-o4UTEu-VrqxZf6yqMu2zO_8WfnQDfq_EhduKx0OpjrvWD-yBJaG7kvavrq4fOuAlEAP16YUGFvTkocVmYq7Kz45CEO7oYoYxsDQkGgf_FxLbRgy9Ywe1lz91rras41u1xuMCy4b8rCtBbfkghj-F0JKkEl0qyzGw04B4yd8wLg_CHtRGI5G4zAKwmAc9T3cYTw46o3DMBqGw2g8Hg0H_fDZw8euadAbjwZRFEWjaPgliIJg5CGJ0mpz_vKXui_1_Ae9lweR)

TinyURL Link: [Mathematical Typing Meets IDE Ergonomics](https://tinyurl.com/ydby2puz)

```mermaid
flowchart LR
    subgraph SchemaContract ["Formal STVN 2.0.0 Contract"]
        DEF[":defs Types and #CONSTs"] --> TYP[":type Root Schema"]
        INC[":include Modules"] --> TYP
    end

    subgraph IdeCanvas ["Interactive IntelliJ Platform Surface"]
        TYP --> SCAFF["Skeleton Scaffolder (Alt+Enter)"]
        TYP --> INLAY["Per-Hop Inlay Badges (:Alias -> :Type)"]
        TYP --> BROWSE["3-Scope Namespace Browser (Ctrl+Alt+N)"]
        TYP --> DIAG["Sub-Token Diagnostics and Quick-Fixes"]
        TYP --> DOC["Quick Doc and UTC Preview (Ctrl+Q)"]
    end
```

---

### 1.2 The Dual-Track Lexical Partition (Colon `:` vs. Hash `#`)

STVN partitions all symbolic identifiers into two disjoint lexical tracks:

1. **The Typic Track (`:`)**: Every structural section keyword, built-in type constructor, package path, and nominal type identifier begins with `:` (`:meta`, `:defs`, `:type`, `:body`, `:Int`, `:Float`, `:String`, `:Boolean`, `:TimeEpoch`, `:DateTime`, `:Tuple`, `:Seq`, `:Set`, `:Map`, `:Option`, `:Either`, `:Union`, `:Enum`, `:UserId`).
2. **The Value & Facet Track (`#`)**: Every boolean literal, algebraic sum constructor tag, enumeration variant, named constant, and metadata constraint facet begins with `#` (`#TRUE`, `#FALSE`, `#Some`, `#None`, `#Left`, `#Right`, `#1`, `#2`, `#ADMIN`, `#MAX_RETRIES`, `#unsigned`, `#size`, `#minSize`, `#maxSize`, `#preserveIndent`).

```stvn
// service_status.telemetry.stvn
{
  :meta {
    #name   "service_status"
    #domain "telemetry"
    #kind   #BODY
  }
  :defs {
    :Status :Option({ #minSize 1 #maxSize 64 } :String)
  }
  :type :Status
  :body #Some "active"
}
```

---

### 1.3 Comparison Matrix: JSON vs. YAML vs. TOML vs. STVN 2.0.0

| Feature / Dimension    | JSON                          | YAML                            | TOML                    | STVN 2.0.0 (`.stvn` / `.stvn_i`)                  |
|:-----------------------|:------------------------------|:--------------------------------|:------------------------|:--------------------------------------------------|
| **Type Rigor**         | Untyped                       | Implicit (Loose)                | Primitive Tables        | Algebraic Sum & Product Types + Opaque Nominals   |
| **Schema Binding**     | Out-of-band (JSON Schema)     | Out-of-band (SchemaStore)       | None                    | Embedded `:type` & Modular `:include` / `:use`    |
| **Sum Types (Unions)** | Ad-hoc discriminator fields   | Tagged union conventions        | Unsupported             | First-Class (`:Option`, `:Either`, `:Union`)      |
| **Map Syntax**         | `{"k": "v"}`                  | `k: v` (Indentation-sensitive)  | `k = "v"`               | `{["k" "v"]}` (Ordered Unique Key-Value Pairs)    |
| **Null Safety**        | Ambiguous `null`              | Multi-form (`null`, `~`, empty) | Omitted keys            | Explicit `:Option` (`#Some` / `#None`), Zero Null |
| **Multiline Strings**  | Escaped `\n` only             | Indentation block scalars       | Triple quotes           | Rule `STR-04` Tagged Fences (`"""[TAG]...[TAG]"""`)|
| **Editor Inlays**      | None                          | Limited                         | None                    | Per-Hop Nominal Chains & Inferred `[#Tag]` Badges |

---

### 1.4 60-Second Quick Start: Your First Valid STVN 2.0.0 Document

Create `user_profile.identity.stvn` and author the following document:

```stvn
// user_profile.identity.stvn
{
  :meta {
    #name   "user_profile"
    #domain "identity"
    #kind   #BODY
  }
  :defs {
    :UserId       { #unsigned #size 64 } :Int
    :NonEmptyText { #minSize 1 #maxSize 256 } :String
    :UserRole     :Enum[#ADMIN #ENGINEER #ANALYST]
    :Coordinates  :Tuple(:Float :Float)
  }
  :type :Tuple(
    :UserId
    :NonEmptyText
    :UserRole
    :Coordinates
    :Option(:NonEmptyText)
  )
  :body (
    10042
    "ada.lovelace@stvnadore.org"
    #ENGINEER
    (51.5074 -0.1278)
    "London Office"
  )
}
```

The IDE validates every slot in real time:
* `10042` satisfies `:UserId` (`{ #unsigned #size 64 } :Int`).
* `"ada.lovelace@stvnadore.org"` satisfies `:NonEmptyText` (`{ #minSize 1 #maxSize 256 } :String`).
* `#ENGINEER` resolves directly to `:UserRole` (`:Enum[#ADMIN #ENGINEER #ANALYST]`).
* `(51.5074 -0.1278)` matches `:Coordinates` (`:Tuple(:Float :Float)`).
* `"London Office"` is inferred under Rule A as `#Some "London Office"` and displays the clickable inlay badge `:Option(:NonEmptyText) [#Some] (-> :NonEmptyText -> :String)`.

---

## 2. Interactive Authoring & Scaffolding

### 2.1 Schema-Driven Skeleton Generator (`Alt+Enter` on `:body`)

When authoring a nested STVN payload, place the caret on an empty `:body` section (or an empty `:body ()` placeholder) and press `Alt+Enter` (macOS: `⌥Enter`) to invoke **Generate STVN data skeleton** (family: *Generate schema data skeleton*).

`StvnSchemaSkeletonScaffolder` traverses the resolved `:type` contract across local `:defs`, `:package` / `:use` imports, and `:include` modules to emit a canonically indented payload attached to interactive `TemplateBuilderImpl` tab-stops:
* `:Tuple(...)` &rarr; `(...)`
* `:Map(:K :V)` &rarr; `{[key val]}`
* `:Seq(:T)` / `:Set(:T)` &rarr; `[item]`
* `:Option(:T)` &rarr; `#Some val`
* `:Either(:L :R)` &rarr; `#Right val`
* `:Union(:T1 :T2 ...)` &rarr; `#1 val`
* `:Enum[#A #B ...]` &rarr; `#A`
* Scalars &rarr; `0`, `0.0`, `"placeholder"`, `#FALSE`, `"2026-08-18T18:00:00-05:00"` (`{ #offset } :DateTime`), `"2026-08-18T18:00:00[America/Chicago]"` (`{ #zoned } :DateTime`), `"2026-08-18T18:00:00-05:00[America/Chicago]"` (`{ #audited } :DateTime`).

```stvn
// metrics.telemetry.stvn
{
  :meta {
    #name   "metrics"
    #domain "telemetry"
    #kind   #BODY
  }
  :defs {
    :MetricPoint :Tuple(:String :Float :Boolean)
  }
  :type :Map(:String :MetricPoint)
  :body {
    ["placeholder" (
      "placeholder"
      0.0
      #FALSE
    )]
  }
}
```

Use **`Tab`** and **`Shift+Tab`** to step across generated placeholders and **`Enter`** or **`Esc`** to finish.

---

### 2.2 Trap 2 Map Auto-Healer (`Alt+Enter` on Flat Lists in `:Map` Slots)

Under STVN 2.0.0 Specification § 5.5.1, a `:Map` literal is an ordered sequence of bracketed `[key value]` pairs enclosed in braces `{ ... }`. Supplying a flat list `[k1 v1 k2 v2]` in a `:Map` slot triggers `StvnMapStructuralInspection`:

```stvn
// INVALID: flat list in a :Map slot triggers StvnMapStructuralInspection
{
  :meta {
    #name   "service_ports"
    #domain "network"
    #kind   #BODY
  }
  :type :Map(:String :Int)
  :body ["api_port" 8080 "grpc_port" 9090]
}
```

After pressing `Alt+Enter` -> **`Convert flat list to canonical map literal '{ [ ... ] }'`**:

```stvn
// service_ports.network.stvn
{
  :meta {
    #name   "service_ports"
    #domain "network"
    #kind   #BODY
  }
  :type :Map(:String :Int)
  :body {["api_port" 8080] ["grpc_port" 9090]}
}
```

---

### 2.3 Enum Subset Variant Reordering (`Alt+Enter` on Out-of-Order Filter Lists)

Under STVN 2.0.0 Specification § 4.8, `#filterIncl` and `#filterExcl` lists must preserve the declaration order of the root `:Enum` (`StvnReorderEnumFilterVariantsQuickFix` swaps only the individual variant tokens right-to-left with an exact `0`-character width delta, preserving all authored bracket spacing, column alignment, and comments):

```stvn
:defs {
  :Priority      :Enum[#LOW #MEDIUM #HIGH #CRITICAL]
  // Before Quick-Fix (E015 order violation):
  :AlertPriority { #filterIncl [#CRITICAL #MEDIUM] } :Priority
  // After Alt+Enter -> "Sort variants to match root enum declaration order":
  :FixedPriority { #filterIncl [#MEDIUM #CRITICAL] } :Priority
}
```

Transitive subset derivations resolve back to the root `:Enum` declaration automatically:

```stvn
:defs {
  :LifecycleState :Enum[#PENDING #ACTIVE #SUSPENDED #DELETED]
  :WorkingState   { #filterExcl [#DELETED] } :LifecycleState
  :UrgentState    { #filterIncl [#ACTIVE #SUSPENDED] } :WorkingState
}
```

---

### 2.4 Resilient Payload Value Quick-Fixes & Container Layout Intentions

* **Prohibited Numeric Underscore Removal (`E002`):** Strips `_` separators from numeric literals (`Remove prohibited underscores from numeric literal '...'`).
* **Universal Unsigned Zero & Subnormal Underflow Normalization (`E009`):** Offers `Replace negative zero with '0.0'` (or scale-preserving `'0.00'` on `{ #exact } :Float`), `Replace underflowing literal with '0.0'` on continuous 32-bit and 64-bit IEEE-754 subnormal zero-ties, and `Replace negative zero with '0'` across decimal, hexadecimal (`-0x0`), binary (`-0b0`), and octal (`-0o0`) integers and `:TimeEpoch` ticks across metadata facets, `#CONST` declarations, and `:body` payloads (automatically suppressing `'0'` / `'0.0'` replacement on `#size`, `#maxSize`, unsigned `#maxExcl`, and `#maxExcl 0.0` where zero violates the governing bound).
* **Exact Decimal Precision Rounding & Truncation (`E012`):** On `{ #exact #maxSize N } :Float` overflow, offers `Round value to #maxSize N significant digits '...'` (`Priority.TOP`) and `Truncate value to #maxSize N significant digits '...'` (`Priority.HIGH`).
* **Container & Map-Entry Layout Intentions (`Alt+Enter`):**
  * **Expand container to multiple lines** (`StvnExpandContainerIntention`)
  * **Collapse container to single line** (`StvnCollapseContainerIntention` — collapses multi-line schema/payload containers onto one canonical line, removing interior `//` comments and converting enclosed `"""[TAG]...[TAG]"""` fenced strings into canonically escaped `"..."` literals while keeping trailing `//` comments after the closing delimiter intact)
  * **Collapse child elements to single lines** (`StvnCollapseChildElementsIntention` — bounded strictly to schema and payload containers without crossing declaration or `:package`/`:defs` boundaries; preserves standalone `//` comments between sibling elements and trailing `//` comments after closing delimiters)
  * **Expand map entry to multiple lines** (`StvnExpandMapEntryIntention` — expands `[key value]` into 4-slot symmetry)
  * **Collapse map entry to single line** (`StvnCollapseMapEntryIntention` — collapses a multi-line `[key value]` slice onto one line, stripping interior `//` comments inside `[` ... `]` and converting enclosed `"""[TAG]...[TAG]"""` fenced strings while preserving standalone sibling comments and trailing `//` comments after `]`)
  * **Expand all map entries to multiple lines** (`StvnExpandAllMapEntriesIntention` — expands every single-line `[key value]` entry in a `:Map` into 4-slot symmetry while preserving comments)
  * **Collapse all map entries to single lines** (`StvnCollapseAllMapEntriesIntention` — collapses every multi-line `[key value]` entry inside a `:Map` onto single lines while preserving outer `{ ... }`, standalone `//` comments between entries, and trailing `//` comments after `]` and `}`)
  * Container and map-entry layout intentions activate strictly inside `[container.startOffset, container.endOffset]` inclusive (`|{ ... }|`, `|[ ... ]|`, `|( ... )|`). Collapse intentions fail closed (`isAvailable == false`) when the target slice contains syntax errors (`PsiErrorElement`) or malformed fenced strings (`MALFORMED_FENCE`).
  * Enclosed `"""[TAG]...[TAG]"""` fenced strings convert using schema-aware `#preserveIndent` resolution (`true` on `#preserveIndent #TRUE` `:body` / `#CONST` string slots, `false` on `MetadataMap` string facets such as `#regex` per STVN 2.0.0 Spec § 5.3 Rule 6) and the 4-Rule Simple-String Escape Bijection, honoring **Escape non-ASCII characters as \uXXXX when converting to simple strings** while leaving existing `"..."` simple strings verbatim.
  * All four collapse intentions provide zero-dialog `IntentionPreviewInfo.DIFF` previews, execute inside a single `WriteCommandAction` (`1`-step `Ctrl+Z` undo), and prompt at most once before removing interior `//` comments or converting fenced strings as governed by **Confirm before removing '//' comments when collapsing to a single line** (`true` default) and **Confirm before converting fenced strings to escaped strings when collapsing to a single line** (`true` default) under **Settings | Languages & Frameworks | STVN** (with independent per-toggle *Do not ask again* persistence).
  * Fencing a plain or escaped `"..."` key or value inside a `:Map` entry automatically expands the enclosing entry into canonical 4-slot symmetry with zero interior bracket padding on sibling entries.

---

## 3. Visual Grammar & Inlay Hint Badging Guide

### 3.1 Explicit vs. Inferred Sum Variant Tags

* **Unbracketed Tag (`#Some`, `#Right`, `#2`)**: Explicitly authored in `:body` (or inside a referenced `#CONST`).
* **Bracketed Tag (`[#Some]`, `[#Right]`, `[#2]`)**: Inferred by the STVN 2.0.0 sum-inference rules. Clicking a `:body`-level `[#Tag]` segment in the inlay badge materializes the minimal sound explicit tag subset directly into the buffer (for example, clicking `[#Right]` on `["W7X_01" 8500]` in a `:Map(:String :Option(:Either(:String :Int)))` slot inserts strictly `#Right 8500` without redundant outer `#Some`, while clicking inner `[#Some]` on `:Option(:Option(:Int))` inserts `#Some #Some` so the outer `:Option` cannot capture a single `#Some`).

| `:defs` Declaration                           | `:body` Value | Rendered Inlay Badge (`FULL`)        | Interpretation                         |
|:----------------------------------------------|:--------------|:-------------------------------------|:---------------------------------------|
| `:OptDesc :Option(:String)`                   | `#Some "ok"`  | `:OptDesc #Some (-> :String)`        | Explicit `:Option` `#Some`             |
| `:OptDesc :Option(:String)`                   | `"ok"`        | `:OptDesc [#Some] (-> :String)`      | Rule A inferred `#Some`                |
| `:OptDesc :Option(:String)`                   | `#None`       | `:OptDesc #None`                     | Explicit `:Option` `#None`             |
| `:Outcome :Either(:Int :String)`              | `#Left -1`    | `:Outcome #Left (-> :Int)`           | Explicit `:Either` `#Left`             |
| `:Outcome :Either(:Int :String)`              | `"ok"`        | `:Outcome [#Right] (-> :String)`     | Rule B inferred `#Right`               |
| `:Payload :Union(:Int :String :Boolean)`      | `#1 100`      | `:Payload #1 (-> :Int)`              | Explicit `:Union` branch `#1`          |
| `:Payload :Union(:Int :String :Boolean)`      | `"data"`      | `:Payload [#2] (-> :String)`         | Rule C inferred `:Union` branch `#2`   |

* **Recursive Explicit & Mixed Sum-Wrapped Container Descent:** When an explicit or mixed sum wrapper (`#1..#N`, `#Some`/`#S`, `#Left`/`#Right`/`#L`/`#R`) wraps a composite container (`:Map`, `:Seq`, `:Set`, or `:Tuple`), `StvnInlayHintsCollector` emits one unified outer trajectory badge on the closing delimiter (`}`, `]`, or `)`) while descending recursively to render every interior key, value, and element inlay:

```stvn
// rfc8259_json.json_schema.stvn_d
{
  :meta {
    #name "rfc8259_json"
    #domain "json_schema"
    #kind #DEFS
  }
  :defs {
    :package :org/ietf/rfc8259/json {
      :JsonNull    :Enum[#NULL]
      :JsonBoolean :Boolean
      :JsonInt     { #size 54 } :Int
      :JsonFloat   :Float
      :JsonString  :String
      :JsonObject  :Map(:JsonString :JsonValue)
      :JsonArray   :Seq(:JsonValue)
      :JsonValue   :Union(
        :JsonNull
        :JsonBoolean
        :JsonInt
        :JsonFloat
        :JsonString
        :JsonObject
        :JsonArray
      )
    }
  }
}
```

```stvn
// post_6_json_in_stvn.json.stvn_i
{
  :meta {
    #name "post_6_json_in_stvn"
    #domain "json"
    #kind #BODY_INCLUDE
  }
  :defs {
    :include [ "rfc8259_json.json_schema.stvn_d" ]
    :use [ :org/ietf/rfc8259/json { #strip } ]
  }
  :type :JsonValue
  :body #6 {
    ["format" "STVN"]
    ["version" "2.0.0"]
    ["typed" #TRUE]
    ["legacy" #NULL]
    ["mixed" #7 ["text" 42 3.14 #FALSE]]
    ["metadata" #6 { ["epoch_ms" 1773579600000] ["rating" 4.95] }]
  }
}
```

---

### 3.2 Unified Renamed `:use` Alias Head Hops & Per-Hop `Ctrl+Click` Navigation

When a document imports a packaged type via a renamed `UseMapAlias` (`localSimpleName != targetSimpleName`), every `:body` inlay slot (scalar, `:Enum`, temporal, sum outer/branch, composite `#CONST`, composite literal, and degraded `⚠ ` badge) begins with the in-scope local alias and traces through the upstream FQNI to the terminal base type across both Clean Pass 3 (`State A`) and Pass-3-Suspended (`State B`) editing:

```stvn
// manifold_probe.cooling.stvn
{
  :meta {
    #name   "manifold_probe"
    #domain "cooling"
    #kind   #BODY
  }
  :defs {
    :package :cooling/manifold {
      :CoolantValveMode :Enum[#OPEN #BYPASS #CLOSED]
      :ManifoldTempC    { #minIncl -40 #maxExcl 250 } :Int
      :FlowTargetLpm    { #minIncl 0 #maxExcl 1000 } :Int
      #DEFAULT_VALVE    :CoolantValveMode #OPEN
    }

    :use [
      :cooling/manifold {
        :CoolantValveMode :ValveMode
        :ManifoldTempC    :LoopTempC
        :FlowTargetLpm    :LoopFlowLpm
        #DEFAULT_VALVE    #INIT_VALVE
      }
    ]

    :ZoneFlowMap    :Map(:String :LoopFlowLpm)
    :ManifoldReport :Tuple(:ValveMode :LoopTempC :ZoneFlowMap)
  }
  :type :ManifoldReport
  :body (
    #INIT_VALVE          // Inlay: :ValveMode (-> :cooling/manifold/CoolantValveMode -> :Enum)
    120                  // Inlay: :LoopTempC (-> :cooling/manifold/ManifoldTempC -> :Int)
    {["zone_a" 480]}     // 480 Inlay: :LoopFlowLpm (-> :cooling/manifold/FlowTargetLpm -> :Int)
  )
}
```

* **Per-Hop `Ctrl+Click` Navigation:** Clicking `:ValveMode` in the inlay badge jumps to `:ValveMode` inside `:use`; clicking `:cooling/manifold/CoolantValveMode` jumps directly to `:CoolantValveMode` inside `:package :cooling/manifold` (or its external `.stvn_d` / `.stvn_di` file).
* **Scope-Verified `#strip` Shortening & Zero Duplicate-Hop Stutter:** Unrenamed `{ #strip }` imports render concise in-scope short names by default (`:Photoelectrons (-> :Int)`, or `:neutrino/optics/Photoelectrons (-> :Int)` when **Always show full package paths (FQNIs) in nominal type hints** is enabled) and identity `:Port :Port` projections (`:Port` for Prelude `:org/stvnadore/prelude/Port`) omit redundant head hops, while unimported or colliding (`E006`) FQNIs fall back automatically to full canonical paths.

---

### 3.3 Temporal Primitives Inlay Hints & Four-Locus Hover Inspection

STVN 2.0.0 represents epoch counters via `:TimeEpoch` qualified by a mandatory scale flag (`#s`, `#ms`, `#us`, `#ns`) and calendar timestamps via `:DateTime` qualified by a mandatory mode flag (`#offset`, `#zoned`, `#audited`):

```stvn
// audit_window.chronology.stvn
{
  :meta {
    #name   "audit_window"
    #domain "chronology"
    #kind   #BODY
  }
  :defs {
    :InstantUtc   { #offset } :DateTime
    :ScheduleWall { #zoned } :DateTime
    :AuditStamp   { #audited } :DateTime
    :EventEpochMs { #ms } :TimeEpoch
  }
  :type :Tuple(:InstantUtc :ScheduleWall :AuditStamp :EventEpochMs)
  :body (
    "2026-08-18T18:00:00-05:00"
    "2026-08-18T18:00:00[America/Chicago]"
    "2026-08-18T18:00:00-05:00[America/Chicago]"
    1787094000000
  )
}
```

Hovering (`Ctrl+Q`) over temporal `#CONST` declarations, `#CONST` RHS values, `:body` `#CONST` references, or `:body` literals displays deterministic ISO-8601 `UTC Preview` and configurable 12-hour / 24-hour `UTC Time` rows while validating DST spring-forward gaps and `#audited` offset-vs-IANA-zone consistency.

---

### 3.4 Container Closing Delimiter Signatures & `AliasExpansionMode` Settings

Multi-line composite literals project closing delimiter signatures (`):ManifoldReport`, `]:Seq(:Int)`, `}:ZoneFlowMap`). Configure nominal chain verbosity under **Settings | Languages & Frameworks | STVN | Nominal type alias expansion display mode**:
* `FULL`: `:ValveMode (-> :cooling/manifold/CoolantValveMode -> :Enum)`
* `FIRST_HOP`: `:ValveMode (-> :cooling/manifold/CoolantValveMode)`
* `ALIAS_TO_BASE`: `:ValveMode (-> ... -> :Enum)`
* `SYMBOL_ONLY`: `:ValveMode`
* `NONE`: Base constructor hints only

Configure package-prefix qualification across all five expansion modes via **Settings | Editor | Inlay Hints | STVN | Type Inlay Hints | Always show full package paths (FQNIs) in nominal type hints** (synchronized with **Settings | Languages & Frameworks | STVN**):
* **Unchecked (Default — Prefer In-Scope Short Names):** Displays `:TypeName` whenever `:pkg/path/TypeName` is unambiguously bound as `:TypeName` at the active PSI lexical scope via `:use [ ... { #strip } ]`, an identity `UseMapAlias` (`{ :JsonValue :JsonValue }`), or same-`:package` co-location (`:JsonValue #6 (-> :JsonObject)`), while preserving two-hop renamed `UseMapAlias` traces (`:ValveMode (-> :cooling/manifold/CoolantValveMode -> :Enum)`) and falling back to full canonical FQNIs when unimported or colliding.
* **Checked (Always Show Full FQNIs):** Displays full canonical FQNIs on every nominal hop (`:org/ietf/rfc8259/json/JsonValue #6 (-> :org/ietf/rfc8259/json/JsonObject)`). Toggling the checkbox refreshes open editors immediately without reopening files, and `Ctrl+Click` on every nominal hop resolves to the exact same `TypeDefinition` or `UseMapAlias` declaration in both display modes.

---

### 3.5 Enum Subset Domain Completion & Inlay Badging

* **Filter Bracket Completion:** Inside `#filterIncl [<caret>]` or `#filterExcl [<caret>]`, `StvnValueCompletionContributor` suggests only parent variants not yet listed, sorted in canonical root `:Enum` order.
* **Payload Domain Filtering:** In `:body` and `#CONST` slots governed by an enum subset, completion offers only active allowed variants with `(k/N)` cardinality tail text.

---

## 4. Sub-Token Precision Diagnostics & Real-Time Inspections

### 4.1 Pinpoint Leaf-Token Error Targeting

`StvnExternalAnnotator` maps `StvnDiagnostic` byte/character spans directly to the offending leaf literal without painting enclosing containers red:

```stvn
// union_check.diagnostics.stvn
{
  :meta {
    #name   "union_check"
    #domain "diagnostics"
    #kind   #BODY
  }
  :defs {
    :DisjointUnion :Union(:Int :Boolean :Float :String)
  }
  :type :Tuple(:DisjointUnion)
  :body (
    #1 1024.0 // Error highlights strictly 1024.0: Expected :Int, got :Float
  )
}
```

### 4.2 Structural Immunity for `:meta`, `:defs`, `:type`, and Root Enclosures

Errors inside `:body` values never highlight root braces `{ ... }`, `:meta`, `:defs`, or `:type`. Diagnostics originating inside an `:include` module route directly to the matching `:include` path literal with a 1-click `OpenIncludedFileQuickFix`.

### 4.3 Real-Time Semantic & Governance Checkpoints

* **Collection Cardinality Bounds (`#minSize` / `#maxSize`):** Empty collections `[]` or `{}` supplied to `{ #minSize 1 } :Seq(:String)` or `{ #minSize 1 } :Map(:String :Int)` highlight immediately (`E012`).
* **Unique `:Map` Keys & `#invertible` Values (§ 5.5.1 & § 6.1):** Duplicate keys in `:Map` and duplicate values in `{ #invertible } :Map` highlight at the colliding entry.
* **Zero-Shadowing (§ 4.2):** Duplicate `:Type` or `#CONST` bindings across local `:defs`, `:use` projections, and `:include` modules highlight immediately.

### 4.4 STVN 2.0.0 Structural, Validity & Governance Inspections

The plugin registers **30** real-time local inspections synchronized 1:1 with `stvnadore-core` diagnostic codes (`[stvn-(core|plugin):<CODE>-<SYMBOLIC_ID>]`), including:
* **`StvnMetadataOrder` (`ERROR`):** Enforces 3-tier `:meta` ordering (`#name -> #domain -> #kind`) and 5-tier schema `MetadataMap` ordering (§ 6.1) with comment-preserving 1-click reordering.
* **`StvnDiscreteInterval` (`ERROR`):** Enforces half-open discrete intervals `[#minIncl, #maxExcl)` on `:Int`, `{ #exact } :Float`, `:TimeEpoch`, and `:DateTime`, offering `#maxIncl N -> #maxExcl N+1` and bound-swap quick-fixes.
* **`StvnTemporalMode` (`ERROR`):** Requires explicit scale flags (`#s`, `#ms`, `#us`, `#ns`) on `:TimeEpoch` and explicit mode flags (`#offset`, `#zoned`, `#audited`) on `:DateTime`.
* **`StvnStringCardinality` & `STVN | Governance | Capacity` (`StvnMapCapacity`, `StvnSeqCapacity`, `StvnSetCapacity`, `StvnStringCapacity`):** Prohibits `#size` on `:String` (`ERROR`, converting to `#maxSize` / `#minSize`) and independently governs `:Map` (`entries`), `:Seq` (`elements`), `:Set` (`elements`), and `:String` (`characters`) capacity bounds (`WARNING`, with optional `:body` and `#CONST` literal overflow checks).
* **`StvnStringEscapeScrutiny` (`WARNING`):** Flags hazardous control, bidirectional text-direction, and invisible format escapes (`PW007`) across `:meta`, `:include`, `:defs`, `:type`, and `:body`, and warns by default on shorthand `\r` escapes (`PW008`) with 1-click **`Replace '\r' with explicit '\u000D'`** quick-fixes while exempting explicit `\u000D`, emoji joiners (`\u200C`, `\u200D`), and printable escapes.
* **`StvnFlatDocumentInclude` (`ERROR`):** Flags illegal `:include` statements (`E005`) and unresolved external `:use` packages (`E035`) in hermetic `.stvn` and `.stvn_d` documents, flags illegal modifier blocks inside `:include [...]` (`E002`, offering **`Remove illegal modifier from ':include'`**), flags same-scope duplicate `:use` package targets and duplicate `(LHS, RHS)` alias pairs (`E005`, offering **`Consolidate into earlier ':use' entry`** at `Priority.TOP` ahead of **`Remove duplicate ':use' entry`** at `Priority.NORMAL` on complementary duplicates, standalone **`Remove duplicate ':use' entry`** at `Priority.TOP` on purely redundant duplicates, and **`Remove duplicate ':use' alias mapping`**), flags coordinate-pinned `:use` and unpackaged `:include` namespace collisions (`E006`, offering **`Replace '#strip' with explicit symbol aliases`** on colliding `{ #strip }` directives), and offers 3-tier `:use` package remediation (`Include '<path>'`, interactive package locator popup, or `:use` target removal) in modular `.stvn_i` and `.stvn_di` units.

---

## 5. Navigation, Namespace Browser, Quick Documentation & Polyglot Fenced Strings

### 5.1 Two-Hop `:use` Navigation & Module Hierarchies (`Ctrl+Click` / `Ctrl+B`)

* **Hop 1 (Usage Site &rarr; Local `UseMapAlias`):** `Ctrl+Click` on a renamed `:use` symbol (`:ValveMode`, `#INIT_VALVE`) in `:defs`, `:type`, or `:body` jumps to the local alias binding inside `:use`.
* **Hop 2 (`UseMapAlias` &rarr; Upstream Declaration):** `Ctrl+Click` on either token inside `:use { :CoolantValveMode :ValveMode }` jumps directly to the upstream declaration in `:package` or an included `.stvn_d` / `.stvn_di` module.
* **1-Hop `#strip` & FQNI Resolution:** Unrenamed `{ #strip }` imports and explicit FQNIs (`:cooling/manifold/CoolantValveMode`) jump directly to the upstream declaration in 1 hop.

---

### 5.2 Interactive 3-Scope Namespace Dependencies Browser (`Ctrl+Alt+N`)

Press **`Ctrl+Alt+N`** (macOS: **`Cmd+Alt+N`**) or click any section gutter icon (`:defs`, `:type`, `:body`) to launch **STVN Namespace Dependencies**:

* **Static Title, Flush-Left Bold Prefixes, `Alt+P` Prelude Toggle (`55` Symbols), `Alt+D` Direct `:type` Mode & Type-Anywhere Filter:** Displays a static **STVN Namespace Dependencies** popup title above three flush-left (`x = 0`) rows with bold metadata prefixes (`**File:**`, `**Scope:**`, `**Scope:**`) and regular-weight values: Row 1 (`**File:** <filename>` with a project-relative path tooltip + `Show Standard Library Prelude (Alt+P)` toggled via `Alt+P` / `⌥P` with STE hover tooltip across all `4` Prelude packages: `47` nominal types + `8` `#CONST`s = `55` symbols), Row 2 (`**Scope:** <scope> — <title> (<count> symbols)` dynamic summary + right-aligned `Direct :type references only (Alt+D)` checkbox toggling `Scope: :type` between full `Root :type Schema Closure` by default and `Direct :type References Only`, with a persistent default checkbox and configurable `500 ms` `[50..30000 ms]` instantiated `:body` analysis limit under **Settings | Languages & Frameworks | STVN | Namespace Dependencies Browser**), and Row 3 (`**Scope:**` + clean `:defs` / `:type` / `:body` radio buttons via `Alt+1..3` + live `SearchTextField` via `Alt+F` or `Ctrl+F` / `Cmd+F`). `Scope: :body` walks live instantiated sum branches and `#CONST` dependencies without expanding unchosen `:Union`, `:Either`, or `:Option` (`#None`) branches (including discriminated multi-tuple `:Union`s such as `:Ieee754BitExact64`, pruning `:SignalingNan64` when `:body` instantiates only `(#QUIET_NAN #POSITIVE 0)` across both `State A` Pure-IR and `State B` PSI fallback) or empty `[]` / `{}` element schemas (for example, omitting `["legacy" #NULL]` from `post_6_json_in_stvn.json.stvn_i` prunes `:JsonNull` from `:body` [`7 symbols`] while keeping `:JsonNull` in `:type` [`8 symbols`]), short-circuits container scans in `O(prefix)` time without pre-scanning `:body`, and falls back cleanly to the conservative `:type` + `:defs` `#CONST` upper bound with a Row 2 STE notice if the configured time limit expires. Typing any unmodified STVN character (`[A-Za-z0-9:#/_.-]`) or `BackSpace` anywhere inside the popup focuses `SearchTextField` directly without opening a competing floating speed-search bubble, ranks matches by `Name -> Upstream Target -> Source -> Resolved Type`, and keeps `Up` / `Down` / `PageUp` / `PageDown` / `Enter` navigating the symbol table seamlessly. On `#DEFS` / `#DEFS_INCLUDE` schemas, `:type`, `:body`, and `Alt+D` remain disabled with explanatory STE tooltips and `Alt+2` / `Alt+3` / `Alt+D` act as strict no-ops.
* **Automatic Initial Water-Fill Window Fit, Spreadsheet-Grade Column Sizing & Finder-Style `…` Cell Ellipses:** Automatically runs center-preserving Two-Layer water-filling column and window fitting on initial `Ctrl+Alt+N` open so all 5 columns (`Name`, `Source`, `Upstream Target`, `Resolved Type`, `Use Depth`) appear unclipped with zero horizontal scrollbar out of the box whenever monitor width permits. Supports native left-aligned `JBTableHeader` column headers (`Name` through `Resolved Type`), independent manual column resizing down to `56px` with horizontal scrolling as needed, Unicode-code-point-safe single-glyph `…` (`U+2026`) cell truncation (`Middle — Preserve Prefix & Suffix (Default)` with configurable `[4, 32]` trailing suffix length or `Trailing — Preserve Prefix Only` under **Settings | Languages & Frameworks | STVN | Namespace Dependencies Browser**) paired with full-value hover tooltips on truncated cells, a compact default-locked right-aligned `Use Depth` column with header lock icon and constructive VOP grounding header tooltip, double-click header divider right-sizing without toggling column sort order, a 2-stage progressive `Alt+R` / `Ctrl+Alt+R` (`⌥R` / `⌃⌥R`) shortcut (Press 1 expands unlocked columns to full unconstrained widths with horizontal scrolling; Press 2 water-fills and fits the popup window), a direct 1-step `Alt+Shift+R` (`⌥⇧R`) water-filling window-fit shortcut (keeping narrow columns at `100%` natural width, capping only overflowing wide columns so `Use Depth` remains `100%` visible with zero horizontal scrollbar, and cycling cleanly with `Alt+R` / `Ctrl+Alt+R`), and a 4-item right-click column header context menu (`Lock Column Width`, `Right-Size Column`, `Right-Size All Unlocked Columns (Alt+R)`, `Fit Window to Rows & Columns (Alt+Shift+R)`).
* **5-Column Closure Schema:**
  1. **`Name`**: In-scope local identifier (`:ValveMode`, `#INIT_VALVE`, `:ManifoldReport`).
  2. **`Source`**: Origin module, `:package` enclave (`:cooling/manifold`), or Prelude.
  3. **`Upstream Target`**: Canonical upstream FQNI (`:cooling/manifold/CoolantValveMode`), or `—` for local root `:defs` declarations.
  4. **`Resolved Type`**: Zero-bracket-padded STVN 2.0.0 schema signature (`:Enum[#OPEN #BYPASS #CLOSED]`, `{ #minSize 4 #maxSize 24 #minIncl "PKT-0000" #maxIncl "PKT-ZZZZ" #preserveIndent #TRUE #regex "^PKT-[A-Z0-9-]+$" } :String`) rendered strictly in § 6.1 5-tier decimal facet order (`1.1.1` through `5.0`), with derived nominal `TypeDefinition`s merging inherited and overridden facets and preserving full nominal parent lineage (`{ #unsigned #size 16 #minIncl 100 #maxExcl 500 } :RepeaterId (-> :Int)`, `{ #filterIncl [#LOCKED #DEGRADED] } :PoweredLaserState (-> :LaserState -> :Enum)`).
  5. **`Use Depth`**: Unified **Bottom-Up VOP Grounding Depth** across all three scopes (`:defs`, `:type`, and `:body`: `0` when grounded on built-in primitives or root `:Enum`; `1 + max(referenced symbol depths)` across derived types, subsets, composites, and constants via Tarjan SCC condensation) with deterministic declaration/import tie-breaking so switching `:defs` <-> `:type` <-> `:body` or toggling `Alt+D` / `Alt+P` filters rows vertically in place without reordering.

---

### 5.3 Quick Documentation & Nominal Lineage (`Ctrl+Q` / Hover)

Press **`Ctrl+Q`** (macOS: **`F1`**) or hover over any `:Type`, `#CONST`, `#VARIANT`, facet keyword, `:body` literal, or backslash escape sequence (`\...`) inside `"..."` to inspect:
* **Nominal Resolution Path & Effective Facets Table:** Displays inherited, overridden, and default 5-tier facets and `#equatable` / `#comparable` traits with status badges and verified `Exemplar Value` previews.
* **`:body` Slot Compliance Cards:** Shows `Slot Schema`, `Compliance Status` (`Satisfied`, `In Violation`, or `Suspended`), active diagnostic codes, and `Expanded Value` sum spines on `#CONST` references.
* **String Escape Sequence Glyph & Emoji Hover Preview:** Hovering strictly inside a valid escape sequence (`\n`, `\r`, `\u000D`, `\u2705`, paired UTF-16 surrogates `\uD83D\uDE80`, or multi-codepoint ZWJ / variation-selector emoji clusters such as `"\uD83D\uDC68\u200D\uD83D\uDCBB"` and `"👨\u200D💻"`) renders the color glyph or `[Non-Printable / Invisible Character]` indicator, composed grapheme preview, source escape, Unicode scalar ID, character name, UTF-8 byte sequence, and STE hygiene notes while preserving standard slot/facet hover cards on surrounding characters.

---

### 5.4 Polyglot Fenced Strings (Rule STR-04)

Under STVN 2.0.0 Specification § 5.3 (**Rule `STR-04`**):
1. **Opening Delimiter:** `"""[TAG]` followed by optional horizontal spaces/tabs and a mandatory line break (`\r\n`, standalone `\r`, or `\n`), with all fenced line endings normalized uniformly to `LF` (`U+000A`).
2. **Closing Delimiter:** Matching `[TAG]"""` (`TAG` matches `^[a-zA-Z0-9_.-]{1,256}$`).
3. **Indentation Stripping:** By default (`#preserveIndent #FALSE`), common leading ASCII space (`0x20`) indentation across non-empty lines is stripped while preserving horizontal tabs (`0x09`) verbatim; `{ #preserveIndent #TRUE } :String` retains all leading spaces verbatim.

```stvn
// analytics_query.reporting.stvn
{
  :meta {
    #name   "analytics_query"
    #domain "reporting"
    #kind   #BODY
  }
  :defs {
    :QueryPair :Tuple(:String :String)
  }
  :type :QueryPair
  :body (
    "active_users"
    """[SQL]
      SELECT u.user_id, u.email
      FROM users u
      WHERE u.active = 1;
    [SQL]"""
  )
}
```

* **Enter-Key Auto-Closing:** Pressing `Enter` after `"""[SQL]` inserts the matching `[SQL]"""` closing delimiter using your configured **Fenced string Enter-key auto-closing style** (`EXPANDED_THREE_LINE` or `TIGHT_TWO_LINE`).
* **Symmetric Simple, Escaped & Fenced String Conversion Intentions (`Alt+Enter`, `Priority.TOP`):**
  * On an escape-free `"..."` simple string literal (or incomplete fenced opener) that round-trips losslessly under `StvnStringCharacterPolicy.canRepresentVerbatimInFencedString`, invoke **Convert string literal to fenced string block** (`StvnCreateFencedStringIntention`) to convert into `"""[RAW]...[RAW]"""` with bidirectional collision-safe tag escalation (`RAW_1`, `RAW_2` when either `"""[TAG]` or `[TAG]"""` appears in the body; incomplete openers heal into `"""[FENCE]...[FENCE]"""`).
  * On an escaped `"..."` string containing `\"`, `\\`, `\/`, `\n`, `\t`, or printable `\uXXXX` / emoji escapes (`"🚀\n👨‍💻"`), invoke **Convert escaped string to fenced string** (`StvnConvertEscapedStringToFencedIntention`) to convert into `"""[RAW]...[RAW]"""`. The two forward fencing intentions are strictly mutually exclusive, exclude all `:DateTime`, `:meta`, and `:include` literals, and reject strings containing `\r` (`\r` or `\u000D`), hazardous control/bidi/invisible scalars, unpaired surrogates, or unpreserved leading spaces.
  * On any valid `"""[TAG]...[TAG]"""` fenced string block, invoke **Convert fenced string to escaped string** (`StvnConvertFencedStringToSimpleIntention`) to decode the fenced body using context-sensitive `#preserveIndent` rules (always stripping common leading ASCII spaces on inline `#regex` and string bound facets per § 5.3 item 6) and emit a canonically escaped `"..."` literal under the 4-Rule Simple-String Escape Bijection (`\"`, `\\`, `\n`, `\t`; unescaped `/`; uppercase `\u000D`, `\u0008`, `\u000C`, and `\uXXXX` for § 1.3 forbidden scalars, plus uppercase `\uXXXX` for characters `> 0x7F` when **Escape non-ASCII characters as \uXXXX when converting to simple strings** is enabled under **Settings | Languages & Frameworks | STVN**). Leaf string conversion intentions rank #1 (`Priority.TOP`) ahead of enclosing container expand/collapse actions.
  * On any valid single-line `"..."` simple string literal, invoke **Escape non-ASCII characters as \uXXXX** (`StvnEscapeNonAsciiInStringIntention`, `Priority.NORMAL`) to encode raw UTF-16 code units `> 0x7F` as uppercase 4-hex `\uXXXX` sequences while preserving existing escapes verbatim, or invoke **Unescape \uXXXX sequences to UTF-8** (`StvnUnescapeUnicodeInStringIntention`, `Priority.NORMAL`) to decode paired UTF-16 surrogate escapes (`\uD83D\uDE80`), `\u200D` ZWJ, `\uFE0F` variation selectors, and printable Unicode scalars back to UTF-8 while keeping lone surrogates, controls, line breaks, `"`, `\`, and forbidden bidirectional/invisible scalars safely escaped.
  * Enable **Start in-place fence tag rename after converting to fenced strings** under **Settings | Languages & Frameworks | STVN** (disabled by default) to launch linked live-template tag editing immediately after conversion (placing the post-`Enter` caret on the blank indented body line when recovering an incomplete opener, or immediately before `[TAG]` in `"""[TAG]` when converting an existing string).
* **Full-Span Synchronized Tag Rename (`Shift+F6`):** Invoke `Shift+F6` anywhere inside `[startOffset, endOffset]` of a balanced `"""[TAG]` ... `[TAG]"""` block (even when both delimiters are scrolled off-screen). The editor snaps to the nearest delimiter (by line distance first, then character offset, breaking ties toward `"""[TAG]`), scrolls the active `[TAG]` slot into view, synchronizes both delimiters in real time with Rule `STR-04` collision protection, and restores your original interior body caret and viewport scroll position when **Restore original caret position after fence tag rename** (`true` by default under **Settings | Languages & Frameworks | STVN**) is enabled.
* **Three Complementary Fence-Delimiter Jump Shortcuts (`"""[TAG]` &harr; `[TAG]"""`):**
  * **`Ctrl+[` / `Ctrl+]`** (`Ctrl+Shift+[` / `Ctrl+Shift+]` with selection): Jump or select directly to the canonical bracket anchor immediately left of `[` in `"""[TAG]` or `[TAG]"""`; pressing `Ctrl+[` or `Ctrl+]` a second time from that anchor climbs cleanly outward to the enclosing `[...]`, `{...}`, or `(...)` container while preserving matched-delimiter highlighting and sticky off-screen scope headers.
  * **`Ctrl+Shift+M`** (*Move Caret to Matching Brace*): Ping-pong symmetrically between the canonical bracket anchors immediately left of `[` in `"""[TAG]` and `[TAG]"""`.
  * **`Ctrl+Click` / `Ctrl+B`**: Hover with `Ctrl` on `"""[TAG]` or `[TAG]"""` to inspect the opposite delimiter tag and target line number, and click or press `Ctrl+B` to jump directly to the opposite canonical `[` anchor with `Ctrl+Alt+Left` / `Ctrl+Alt+Right` navigation history (interior body text is never underlined on `Ctrl+Hover`).

---

### 5.5 VOP Projection & Canonicalization Menu Matrix (`STVN >`)

Right-click any textual STVN unit (`.stvn`, `.stvn_i`, `.stvn_d`, `.stvn_di`) and open **STVN >**:
1. **Extract Hermetic Schema (`.stvn_d` — `#DEFS` Only):** Copies or exports a flattened `#DEFS` schema in **Pretty** or **Compact CAS** format (`Compact CAS` emits the exact zero-padded `#DEFS` preimage for offline and CI/CD schema repository staging; also accessible from **Build | Export Hermetic STVN Schema (`.stvn_d`, Compact CAS)** on `.stvn`, `.stvn_i`, and `.stvn_di` units).
2. **Extract Hermetic Payload (`.stvn` — Includes `:body`):** Copies or exports a self-contained `#BODY` payload in **Pretty** or **Compact** format.
3. **Canonicalize Active Buffer In-Place:** Replaces the active editor buffer with **Pretty IR** or **Compact IR** (guarded when comments or authoring sugar would be removed, undoable via `Ctrl+Z`).

> **Note on Remote Schema Registry Publishing & Browsing (`2.1.0`):** On non-system `.stvn_d` and `.stvn_di` schema files, **STVN >** surfaces **Publish Schema to Repository...** (also available under **Build**) and **Evolve Schema to Next Nominal Epoch...** (`_v2` / `_v<N+1>` sibling refactoring with `supersedes_cas_hash` lineage tracking). On any open project, **STVN >** and **Tools | Browse Remote Schema Registry...** open the interactive 5-column remote catalog browser (see § 6.7).

---

### 5.6 Package Enclaves (`:package`) & Lexical Imports (`:use`)

Package enclaves declare hierarchical namespace paths directly with `:org/stvnadore/domain` typic path tokens (never bracketed lists), and `:use` imports direct members of the target package via `{ #strip }` and/or `{ :Remote :Local #REMOTE #LOCAL }` alias maps across local/included `:package` blocks and all **4** Standard Library Prelude packages (`:org/stvnadore/prelude` [`17` types, `8` `#CONST`s], `:org/stvnadore/prelude/meta` [`4` types], `:org/stvnadore/prelude/ieee754` [`11` types], and `:org/stvnadore/prelude/ieee754/bits` [`15` types], without leaking child sub-package symbols):

```stvn
// ledger_entry.finance.stvn_d
{
  :meta {
    #name   "ledger_entry"
    #domain "finance"
    #kind   #DEFS
  }
  :defs {
    :package :acme/telemetry {
      :SpanId  { #minSize 16 #maxSize 32 } :String
      :TraceId { #minSize 32 #maxSize 32 } :String
    }

    :use [
      :org/stvnadore/prelude {
        :UuidLowerCase :RequestUuid
      }
      :acme/telemetry {
        :SpanId  :LocalSpanId
        :TraceId :LocalTraceId
      }
    ]

    :TransactionEnvelope :Tuple(:RequestUuid :LocalSpanId :LocalTraceId)
  }
}
```

* **1-Click Complementary `:use` Consolidation (`E005`):** When two `:use` entries in the same lexical scope (`root :defs` or one `:package` enclosure) target the same package—for example, `:use [ :com/nyse/primitives { #strip } ]` followed by `:use [ :com/nyse/primitives { #DEFAULT_MIC #PRIMARY_EXCHANGE } ]`—pressing `Alt+Enter` offers **Consolidate into earlier ':use' entry** (`Priority.TOP` `#1`, with side-by-side `IntentionPreviewInfo.DIFF` preview) ahead of **Remove duplicate ':use' entry** (`Priority.NORMAL` `#2`), merging `{ #strip }` and deduplicated `(LHS, RHS)` aliases into a single `Ctrl+Alt+L` fixed-point entry while relocating any immediately attached `//` comments above the merged alias.
* **Interactive `STVN Available Packages` Locator Popup (`Alt+Enter` on Unresolved `:use` Targets):** Invoking **Browse available packages for ':pkg'...** opens **STVN Available Packages** with a flush-left 3-row header (`**File:**`, `**Target:**`, `**Filter:**`), a popup-scoped `Show External Workspace Modules (Alt+W)` toggle (`true` by default on modular `.stvn_i`/`.stvn_di` units; `false` by default on hermetic `.stvn`/`.stvn_d` units), non-empty package filtering (excluding `0`-symbol `:package` blocks), unbracketed `Origin` labels, untruncated `Exported Symbols` filtering with Finder-style `…` cell ellipses, a default-locked right-aligned `Symbols` count column, and shared `Alt+R` / `Ctrl+Alt+R` + `Alt+Shift+R` water-filling window-fit shortcuts.

---

### 5.7 Canonical 6-File Taxonomy (`.stvn`, `.stvn_i`, `.stvn_d`, `.stvn_di`, `.stvn_b`, `.stvn_bd`)

| Extension  | `:meta` `#kind` | `:include` Allowed? | Purpose                                                |
|:-----------|:----------------|:-------------------:|:-------------------------------------------------------|
| `.stvn`    | `#BODY`         |         No          | Hermetic self-contained payload document               |
| `.stvn_i`  | `#BODY_INCLUDE` |         Yes         | Modular payload document importing `.stvn_d`/`.stvn_di`|
| `.stvn_d`  | `#DEFS`         |         No          | Hermetic self-contained definitions schema             |
| `.stvn_di` | `#DEFS_INCLUDE` |         Yes         | Modular definitions schema with `:include` DAGs        |
| `.stvn_b`  | Binary `#BODY`  |         No          | Zero-trust binary wire payload                         |
| `.stvn_bd` | Binary `#DEFS`  |         No          | Zero-trust binary definitions archive                  |

---

### 5.8 Sum Disambiguation, Hash Sigil Completion & Fault Isolation

* **Ambiguous Sum Wrapping (`E024`):** When an untagged literal matches multiple branches of `:Either` or `:Union`, `Alt+Enter` offers `Wrap with #Right (-> ...)` / `Wrap with #Left (-> ...)` or `Wrap with #k (-> ...)`.
* **Bare `#` Completion Quick-Fixes:** Typing `#` in a sum or enum slot triggers immediate tag completion and `Complete with #Right` / `Complete with #k` quick-fixes without cascading arity errors onto enclosing tuples.
* **Strict Hover Boundary Guard:** Hovering over whitespace, comments, or incomplete sigils (`#`, `:`, `/`) returns `null` and never leaks parent container documentation.

---

### 5.9 VOP Nominal `#CONST` Discipline (Law 1 & Law 2)

Under STVN 2.0.0 Specification § 3.8.2, § 6.1 Rule 6, § 7.3, § 8.1, and § 9.1:
* **Law 2 — Nominal `#CONST` Schema Discipline (`E008-ERR_INLINE_CONST_SCHEMA_PROHIBITED`):** Every `#CONST` declaration must reference an in-scope nominal `:Type` or an unadorned bootstrap scalar primitive (`:Boolean`, `:Int`, `:Float`, or `:String`). Inline metadata blocks (`#MAX { #unsigned } :Int 1`), inline composite constructors (`#PAIR :Tuple(:Int :Int) (1 2)`), inline `:Enum[...]` declarations, and unadorned `:TimeEpoch` or `:DateTime` schemas on `#CONST` definitions are prohibited.
  * **Quick-Fix 1 (`Priority.TOP`):** **`Use existing nominal type ':Type'`** rewrites the prohibited inline schema to a matching in-scope nominal `:Type` whose domain accepts the constant value.
  * **Quick-Fix 2 (`Priority.TOP` / `Priority.HIGH`):** **`Extract nominal type ':Type' in ':defs'`** inserts a collision-free PascalCase `:Type` declaration immediately above `#CONST` (inferring magnitude-matched `{ #s / #ms / #us / #ns } :TimeEpoch` scales across scalar, radix, chained `#CONST`, and composite `:TimeEpoch` slots, or `{ #offset / #zoned / #audited } :DateTime` modes when extracting bare temporal schemas) with `Ctrl+Alt+L` fixed-point alignment.
* **Law 1 — Symmetric Nominal Brand Partition (`E027-ERR_INCOMPATIBLE_NOMINAL_TYPE`):** Value-domain slots (`:body`, `#CONST` RHS references, and composite elements) enforce symmetric nominal brand equality (`brand(source) == brand(target)`), while metadata bound facets (`#minIncl`, `#minExcl`, `#maxIncl`, `#maxExcl`) accept unadorned bootstrap scalar `#CONST`s universally and nominal `#CONST`s matching the derived ancestor lineage on derived `:Type`s.
  * **Law 1 Quick-Fixes (`Alt+Enter`):** Offers **`Change '#CONST' type to ':TargetType'`** (probe-verified across `:include` DAGs so shared `#CONST` declarations with other consumers are never broken) and **`Inline constant '#CONST' value`**.
* **Poisoned `#CONST` Recovery (`PW006` & `:Type ⚠`):** References to Law-2-violating or circular `#CONST` definitions surface `PW006` degraded-schema notices, `:Type ⚠` inlay badges, and `Compliance Status: Poisoned Constant Definition` hover cards while valid brand-mismatched `#CONST` references emit `E027` with `0` inlay hints.

---

## 6. STVN 2.0.0 Data Type Cheat Sheet for Data Engineers

### 6.1 Atomic Primitives & Metadata Facet Qualifications

STVN 2.0.0 defines **6** built-in atomic types qualified by canonical metadata facet blocks (`{ ... }`):

| STVN 2.0.0 Type Expression                   | Physical Domain / Semantics                     | Example Literal            | Notes & Facet Rules (§ 5.1 & § 6.1)            |
|:---------------------------------------------|:------------------------------------------------|:---------------------------|:-----------------------------------------------|
| `:Boolean`                                   | Logical truth value                             | `#TRUE`, `#FALSE` (`#T`/`#F`)| Uppercase value keywords only                 |
| `:Int`                                       | Default signed 32-bit integer                   | `0`, `-42`, `0xFF`         | Default `#size 32`; discrete `[#minIncl, #maxExcl)` |
| `{ #size 64 } :Int`                          | Signed `N`-bit integer (`1 <= N <= 128`)        | `9223372036854775807`      | Arbitrary bit width `1..128`                   |
| `{ #unsigned #size 16 } :Int`                | Unsigned `N`-bit integer (`[0, 2^N)`)           | `8080`, `65535`            | Standalone `#unsigned` bare flag               |
| `:Float`                                     | IEEE-754 64-bit binary floating-point           | `3.14159`, `-0.5`          | `#size 32` or `#size 64`; `#equatable #FALSE`  |
| `{ #exact #maxSize 38 } :Float`              | Arbitrary-precision exact decimal               | `1099.995`                 | Restores `#equatable #TRUE` & discrete bounds  |
| `:String`                                    | UTF-8 text (`#minSize 0 #maxSize 16777216`)     | `"hello"`                  | Prohibits `#size`; use `#minSize` / `#maxSize` |
| `{ #minSize 1 #maxSize 64 } :String`         | Non-empty bounded UTF-8 string                  | `"alpha"`                  | Unicode code-point cardinality                 |
| `{ #minSize 2 #maxSize 2 } :String`          | Fixed-length 2-character UTF-8 string           | `"US"`                     | Exact cardinality via `#minSize == #maxSize`   |
| `{ #preserveIndent #TRUE } :String`          | Verbatim indentation-preserving string          | `"""[RAW]\n  x[RAW]"""`    | Retains leading ASCII spaces in fenced strings |

---

### 6.2 Composite & Collection Constructors: Tuples, Maps, Sequences & Sets

| Constructor                           | Delimiters                  | Payload Example               | Description                                |
|:--------------------------------------|:----------------------------|:------------------------------|:-------------------------------------------|
| `:Tuple(:T1 :T2 ...)`                 | Parentheses `(...)`         | `(100 "active" #TRUE)`        | Heterogeneous fixed-arity product          |
| `:Seq(:T)`                            | Brackets `[...]`            | `[10 20 30]`                  | Ordered homogeneous sequence               |
| `{ #minSize 1 } :Seq(:T)`             | Brackets `[...]`            | `[10]`                        | Non-empty sequence via `#minSize 1`        |
| `:Set(:T)`                            | Brackets `[...]`            | `["a" "b" "c"]`               | Unique homogeneous set (`T` `#equatable`)  |
| `:Map(:K :V)`                         | Braces + Brackets `{[k v]}` | `{["k1" 10] ["k2" 20]}`       | Unique-key ordered map (`K` `#equatable`)  |
| `{ #invertible } :Map(:K :V)`         | Braces + Brackets `{[k v]}` | `{["k1" 10] ["k2" 20]}`       | Bijective map (`K` and `V` `#equatable`)   |

---

### 6.3 Algebraic Sum Constructors: Options, Eithers & Unions

| Sum Constructor         | Explicit Syntax             | Inferred Syntax        | Inlay Badge (`FULL`)                 |
|:------------------------|:----------------------------|:-----------------------|:-------------------------------------|
| `:Option(:T)`           | `#Some "value"` / `#None`   | `"value"` (Rule A)     | `:Option(:T) [#Some]` / `#None`      |
| `:Either(:L :R)`        | `#Left 400` / `#Right "ok"` | `"ok"` (Rule B)        | `:Either(:L :R) #Left` / `[#Right]`  |
| `:Union(:T1 :T2 ...)`   | `#1 100` / `#2 "text"`      | `100` / `"text"` (Rule C)| `:Union(...) [#1]` / `[#2]`        |

---

### 6.4 Enumerations & Subset Filter Facets (`#filterIncl`, `#filterExcl`)

Enumerations use bracketed uppercase variant lists (`:Enum[#VARIANT_A #VARIANT_B]`):

```stvn
// task_workflow.ops.stvn
{
  :meta {
    #name   "task_workflow"
    #domain "ops"
    #kind   #BODY
  }
  :defs {
    :TaskStatus      :Enum[#BACKLOG #TODO #IN_PROGRESS #REVIEW #DONE #CANCELLED]
    :ActiveStatus    { #filterExcl [#BACKLOG #DONE #CANCELLED] } :TaskStatus
    :ExecutionStatus { #filterIncl [#TODO #IN_PROGRESS] } :ActiveStatus
  }
  :type :ExecutionStatus
  :body #IN_PROGRESS
}
```

---

### 6.5 Temporal Types: `:TimeEpoch` Scales & Tripartite `:DateTime` Modes

STVN 2.0.0 represents temporal types directly via `:TimeEpoch` and `:DateTime` qualified by mandatory standalone bare flags (§ 5.6):

| STVN 2.0.0 Temporal Schema  | Semantic Role                        | Example Literal                                 | Key Compiler Invariant                             |
|:----------------------------|:-------------------------------------|:------------------------------------------------|:---------------------------------------------------|
| `{ #s } :TimeEpoch`         | Unix epoch seconds                   | `1773792000`                                    | Signed integer seconds since `1970-01-01T00:00:00Z`|
| `{ #ms } :TimeEpoch`        | Unix epoch milliseconds              | `1773792000000`                                 | Millisecond telemetry timestamp                    |
| `{ #us } :TimeEpoch`        | Unix epoch microseconds              | `1773792000000000`                              | Microsecond event timestamp                        |
| `{ #ns } :TimeEpoch`        | Unix epoch nanoseconds               | `1773792000000000000`                           | Nanosecond trace timestamp                         |
| `{ #offset } :DateTime`     | Physical universal timeline instant  | `"2026-08-18T18:00:00-05:00"`                   | Requires `±HH:mm` or `Z`; prohibits `[Zone]`       |
| `{ #zoned } :DateTime`      | Civil wall-clock jurisdictional time | `"2026-08-18T18:00:00[America/Chicago]"`        | Requires `[Region/City]`; rejects DST gaps         |
| `{ #audited } :DateTime`    | Audited regulatory compliance record | `"2026-08-18T18:00:00-05:00[America/Chicago]"`  | Requires both offset and `[Region/City]` parity    |

Live Link: [Tripartite `:DateTime` Modes](https://mermaid.live/view#pako:eNplksFu2zAMhl-F4C4b4HhyNke2b0HcAjk0GWp3h1Q7aBZjC7AlQ5bXpkHefUjSYIXHmwj-30cBPGJlFWGG-9a-VI10HspcOGEAAIbxd-1k30BJXW-dbIvD4KmDZ4FF-XMD85CFDEqne-m89gRZLj2VuiN4sIoGgb9uqHNt7--Lu_JZ4BE-2f1-IA-nD5EZ_GgOg65kC2szeGk8fF4X21myYBG8aN_AU7mC96B1sPsy4e-2m7v8in-zhtSEvtJ_dAtF1ZAaW5qy18vNEh6p1tZ8XWl_mMKXT_m6vOHlqLT_T7B87z5SZZ2aCjrpq0ab-vYDadRVet71o42MwgBrpxVm3o0UYEeuk-cnHs8jAn1DHQnMQKAjNb7OKttaJ1CYEwbYS7OztrulnR3rBrO9bAcKcOyV9JRrWTv5b4SMIreyo_GYxRcCZkd8xYzPw298MY8jzngaJTzAA2ZRnITxPIoTzpIFj6I0PgX4dlGyMOHf0zRNeRpHLGWMB0hKe-sernd2ObfTX1sZw6E)

TinyURL Link: [Tripartite `:DateTime` Modes](https://tinyurl.com/9h63jujb)

```mermaid
flowchart TD
    subgraph TemporalSystem ["STVN 2.0.0 Tripartite :DateTime Modes"]
        OFFSET["{ #offset } :DateTime - Physical Instant (ISO-8601 with UTC offset or Z)"]
        ZONED["{ #zoned } :DateTime - Civil Schedule (ISO-8601 with IANA Region/City)"]
        AUDITED["{ #audited } :DateTime - Audited Record (ISO-8601 with matching offset and IANA zone)"]
    end
```

---

### 6.6 Two-Tier IEEE-754 & RFC 8259 JSON Standard Library Prelude

While built-in `:Float` remains a strictly finite, unsigned-zero continuous or `{ #exact }` decimal domain (`0.0` only; `-0.0`, `NaN`, and `±Infinity` prohibited), STVN `2.0.1` provides **26** opt-in IEEE-754 and RFC 8259 JSON interchange types across two dedicated Standard Library Prelude sub-packages (`55` total Prelude symbols across **4** packages):

| Prelude Package | Symbols | Representative Types & Domain Semantics |
|:---|:---:|:---|
| `:org/stvnadore/prelude` | `25` (`17` types, `8` `#CONST`s) | `:Port`, `:IPv4`, `:UuidLowerCase`, `:SemVer`, `:Currency`, `:PosixId`, `#POSIX_ID_REGEX` |
| `:org/stvnadore/prelude/meta` | `4` (`4` types) | `:StvnPosixId64`, `:StvnDocumentKind`, `:StvnDocumentMeta`, `:StvnCatalogMeta` |
| `:org/stvnadore/prelude/ieee754` | `11` (`11` types) | Tier 1 practical profiles: `:FiniteFloat32`, `:FiniteFloat64`, `:JsonRfc8259Float32`, `:JsonRfc8259Float64` (`0.0` + `#NEGATIVE_ZERO`), `:Ieee754NonFiniteFloat32`, `:Ieee754NonFiniteFloat64`, `:Ieee754Float32`, `:Ieee754Float64` |
| `:org/stvnadore/prelude/ieee754/bits` | `15` (`15` types) | Tier 2 bit-exact `2^32` / `2^64` bijection: `:Ieee754Sign`, `:QuietNan32`, `:QuietNan64`, `:SignalingNan32`, `:SignalingNan64` (`#minIncl 1`), `:Ieee754BitExact32`, `:Ieee754BitExact64` |

```stvn
// ieee754_sensor_sample.telemetry.stvn
{
  :meta {
    #name   "ieee754_sensor_sample"
    #domain "telemetry"
    #kind   #BODY
  }
  :defs {
    :use [
      :org/stvnadore/prelude/ieee754 { #strip }
      :org/stvnadore/prelude/ieee754/bits { #strip }
    ]

    :SensorSample :Tuple(
      :JsonRfc8259Float64
      :Ieee754Float64
      :Ieee754BitExact64
    )
  }
  :type :SensorSample
  :body (
    #NEGATIVE_ZERO
    #POSITIVE_INFINITY
    (#QUIET_NAN #POSITIVE 0)
  )
}
```

---

### 6.7 Bundled `:org/stvnadore/repo/v1` Control-Plane Schema, Pre-Publish Review, `409` Diff, Nominal Epoch Evolution & Remote Browser

STVN `2.1.0` bundles the immutable repository control-plane schema (`repo_api_v1.stvn_repo.stvn_d`, package `:org/stvnadore/repo/v1`, `36` nominal types) directly inside `StvnPreludeBridge` as a read-only `LightVirtualFile` alongside three-tier registry settings, Environment-Tiered Pre-Publish Review, `409` side-by-side diffing, undoable Nominal Epoch Evolution, and the interactive Remote Schema Registry Browser:

1. **Configure Registry Profiles (`Settings | Tools | STVN Schema Registries`)**:
   * **IDE Scope (`stvnadore-registries.xml`)**: Pre-seeded with `Local Sandbox` (`http://127.0.0.1:8080`, `AuthMode.NONE`, `3000 ms` connect / `10000 ms` read timeout).
   * **Project Scope (`.idea/stvnadore-registries.xml`)**: Commit team-shared `Staging` and `Production` HTTPS endpoints (`schemaVersion = 1`) to Git with zero secret fields; each engineer stores personal Bearer tokens in OS `PasswordSafe`.
   * **Workspace Scope (`.idea/workspace.xml`)**: Tracks your active registry profile and optional Local Sandbox fast-publish toggle locally without Git churn. Click **Test Connection** to probe `GET /api/v1/health` over `application/stvn-bin; proto=1` and verify `#IMMUTABLE` vs. `#LOCAL_SANDBOX` governance before saving.
2. **Run Client-Side Gate 1/2 Pre-Flight (`STVN > Publish Schema to Repository...` or `Build | Publish Schema to Repository...`)**:
   * Enabled strictly on non-system `.stvn_d` and `.stvn_di` schema files.
   * Validates live unsaved editor buffers offline via `StvnCatalogSchemaValidator.prepareForPublication` (enforcing explicit `#name` and `#domain`, promoting filename stem mismatches to `E031`/`E033`, and projecting modular `.stvn_di` units to 2-space hermetic `.stvn_d` with identical 64-hex `casHash`).
   * On failure, opens zero network sockets and presents an XML-escaped **STVN Schema Pre-Flight Failed** balloon with clickable `[Open <file> at Line L:C]` links projected from `0`-based USV spans to exact UTF-16 editor offsets via `StvnSourceOffsets`.
3. **Review Wire Digests, Dry-Run Verdict & Production Confirmation Gate (`Publish STVN Schema to Repository`)**:
   * When **Skip follow-up receipt dialog on clean HTTP 201 Created in Local Sandbox mode** is enabled on a `Local Sandbox` profile (with `0` compiler warnings and no pending `supersedes_cas_hash`), publication executes directly in a per-file-locked background task, emitting an XML-escaped receipt balloon (**Copy CAS Hash**, **Copy CAS URI**, **Open in Remote Browser**) or automatically opening `409` Conflict Resolution on collision.
   * On standard `Local Sandbox`, `Staging`, and `Production` workflows, the **Publish STVN Schema to Repository** review dialog displays the target profile selector, `<name>.<domain>.stvn_d` identity, 64-hex Document `cas_hash`, exported `:Type` Strategy `0x07` SHA-256 and Strategy `0x06` UUIDv8 wire digest table, collapsible `.stvn_d` source preview, async same-`#domain` `Supersedes CAS Hash` selector, and live `X-STVN-Dry-Run: true` status badge. Selecting a `Production` profile disables **Publish** until **I confirm permanent, irreversible publication to Production** is checked.
4. **Resolve `409` Conflicts with 1-Click Side-by-Side Diff, Sandbox Rebind, or Nominal Epoch Evolution**:
   * On `#Right :SchemaConflictDetail` (`#SCHEMA_CONFLICT` or `#STALE_SANDBOX_CAS`), click **Compare in Diff Viewer** to fetch and SHA-256-verify the remote `.stvn_d` in IntelliJ's native side-by-side STVN Diff Viewer, click **Replace Draft in Local Sandbox** (`If-Match-CAS`) during inner-loop sandbox iteration, or click **Evolve Schema to Next Nominal Epoch...** on `#IMMUTABLE` registries.
   * On `#Left :AliasConflictDetail` (1:1 Nominal Bijectivity collision), click **Compare with Existing Authoritative Schema** or **Navigate to Existing Authoritative Schema**.
5. **Evolve Breaking Schemas Undoably (`STVN > Evolve Schema to Next Nominal Epoch...`)**:
   * Mints a sibling `<base>_v<N+1>.<domain>.<ext>` file inside a single `Ctrl+Z`-undoable command, advancing `:meta #name`, local `:package .../v<N+1>` paths, intra-file `:use` targets, and qualified `:pkg/Type` / `#pkg/CONST` references while preserving `//` comments and pre-filling `Supersedes CAS Hash` for publication review.
6. **Browse, Inspect, Diff & Pull Verified Remote Schemas (`STVN > Browse Remote Schema Registry...` or `Tools | Browse Remote Schema Registry...`)**:
   * Opens **STVN Remote Schema Registry** across any configured profile (or directly pre-filtered and pre-selected when clicking **Open in Remote Browser** on any `201`, `200`, `202` warning, or sandbox-rebind receipt balloon).
   * Displays the 5-column `ColumnSchemaConfig` spreadsheet grid (`Domain | Schema Name | Document CAS Hash | Supersedes | Created At`) with `MIDDLE` ellipsis on 64-character SHA-256 columns, `Alt+R` / `Alt+Shift+R` water-filling window fit, and zero-latency live filtering across all five columns persisted in `.idea/workspace.xml`.
   * Press `Enter` (**Open Read-Only**) to open a SHA-256-verified remote `.stvn_d` in a read-only `LightVirtualFile` tab, click **Diff with Active Editor** to compare the remote `.stvn_d` against your active editor (automatically comparing against the 2-space pretty-projected hermetic `.stvn_d` when editing a modular `.stvn_di` file), or click **Save `.stvn_d` to Workspace...** to write pure-Unix-`LF` UTF-8 bytes into your project with fail-closed `TamperedPayloadRejected` and path-traversal protection:

```stvn
// orders_v2.commerce.stvn_d
{
  :meta {
    #name "orders_v2"
    #domain "commerce"
    #kind #DEFS
  }
  :defs {
    :package :commerce/orders/v2 {
      :use [
        :org/stvnadore/prelude { #strip }
      ]

      :OrderId         :PosixId
      :OrderTotalCents { #unsigned #size 64 } :Int
      :OrderSummary    :Tuple(
        :OrderId
        :OrderTotalCents
      )
    }
  }
}
```

```stvn
// registry_health_check.ops.stvn
{
  :meta {
    #name   "registry_health_check"
    #domain "ops"
    #kind   #BODY
  }
  :defs {
    :use [
      :org/stvnadore/repo/v1 { #strip }
    ]
  }
  :type :ServerHealth
  :body (
    "2.1.0"
    "2.1.0"
    #IMMUTABLE
    #API_TOKEN
    #FALSE
    #TRUE
    #TRUE
    "ci_publisher"
    ["commerce" "telemetry"]
  )
}
```

---

## 7. Keyboard Shortcut Quick Reference

| Feature                             | Action Name                                         | Windows / Linux         | macOS                      |
|:------------------------------------|:----------------------------------------------------|:------------------------|:---------------------------|
| **Browse Namespace Dependencies**   | `STVN Namespace Dependencies` (`:defs`/`:type`/`:body`) | `Ctrl+Alt+N`        | `Cmd+Alt+N`                |
| **Switch Browser Scope**            | Scope `:defs` / `:type` / `:body` inside popup      | `Alt+1` / `Alt+2` / `Alt+3` | `⌥1` / `⌥2` / `⌥3`    |
| **Focus Browser Symbol Filter**     | Focus & select filter in `Namespace Dependencies`, `Available Packages`, or `Remote Schema Registry` | `Alt+F` / `Ctrl+F`      | `⌥F` / `⌘F`               |
| **Open Selected Remote Schema**     | Open SHA-256-verified remote `.stvn_d` read-only inside `STVN Remote Schema Registry` | `Enter`                 | `↩`                        |
| **Toggle Standard Library Prelude** | Show or hide Prelude definitions inside popup       | `Alt+P`                 | `⌥P`                       |
| **Toggle Direct `:type` References**| Toggle `Direct :type references only` in `Scope: :type` | `Alt+D`             | `⌥D`                       |
| **Toggle External Workspace Modules**| Show or hide un-included workspace modules in `STVN Available Packages` | `Alt+W` | `⌥W`          |
| **Right-Size Columns / Fit Window** | 2-stage unconstrained right-size <-> water-fill fit | `Alt+R` / `Ctrl+Alt+R`  | `⌥R` / `⌃⌥R`               |
| **Fit Browser Window Directly**     | Water-fill `Fit Window to Rows & Columns`           | `Alt+Shift+R`           | `⌥⇧R`                      |
| **Initialize Document Structure**   | Initialize STVN document structure                  | `Alt+Enter`             | `⌥Enter`                   |
| **Scaffold Data Skeleton**          | Generate schema data skeleton                       | `Alt+Enter`             | `⌥Enter`                   |
| **Convert Simple / Fenced String**  | Convert string literal / escaped / fenced string    | `Alt+Enter`             | `⌥Enter`                   |
| **Expand / Collapse Container**     | Expand or collapse single/multi-line container      | `Alt+Enter`             | `⌥Enter`                   |
| **Heal Flat Map List**              | Convert flat list to canonical map literal          | `Alt+Enter`             | `⌥Enter`                   |
| **Reorder Metadata / Enum Variants**| Canonical facet or enum filter reordering           | `Alt+Enter`             | `⌥Enter`                   |
| **Reformat STVN Document**          | Native / Core Source Formatter                      | `Ctrl+Alt+L`            | `Cmd+Alt+L`                |
| **Quick Documentation**             | Show Schema Lineage, Compliance & UTC Preview       | `Ctrl+Q`                | `F1` / `Ctrl+J`            |
| **Jump to Definition / Opposite Fence** | Two-Hop `:use`, Inlay Hop, or `"""[TAG]` &harr; `[TAG]"""` `[` Anchor Jump | `Ctrl+B` / `Ctrl+Click` | `⌘B` / `⌘Click`    |
| **Jump to Code Block / Fence Start or End** | Move Caret to Fence `[` Anchor, Then Climb to Enclosing Container | `Ctrl+[` / `Ctrl+]`     | `⌥⌘[` / `⌥⌘]`              |
| **Match Brace / Ping-Pong Fence**   | Jump Between Matching Braces or `"""[TAG]` &harr; `[TAG]"""` `[` Anchors | `Ctrl+Shift+M`         | `⌃M`                       |
| **Rename Symbol or Fence Tag**      | Symbol Rename or Full-Span Nearest-Delimiter Fence Rename | `Shift+F6`             | `⇧F6`                      |

---

*Authored by the STVN Lead Technical Documentation Architecture & IntelliJ Platform SDK Engineering Team.*
