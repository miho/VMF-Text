# How VMF-Text Unparsing Works

This document explains parse → model → edit → unparse in detail: what is
preserved, what metadata is stored, how the formatter consumes it, and what
happens when you edit the model. It is the companion to
[`LEXICAL_PRESERVATION_ASSESSMENT.md`](../LEXICAL_PRESERVATION_ASSESSMENT.md)
(design history and gaps) and the runnable ladder under [`examples/`](../examples/).

Requires VMF-Text **0.2.1+** for the behaviors described here.

---

## 1. Pipeline overview

```text
ANTLR grammar (labeled)
        │
        ▼
  codegen (Gradle plugin)
        │
        ├─► typed VMF model (rule classes, properties, LexicalInfo types)
        ├─► ModelParser  (ANTLR parse → VMF objects + lexical attach)
        └─► ModelUnparser + DefaultFormatter (VMF → text)
```

At **parse** time the converter walks the ANTLR parse tree, builds VMF
`CodeElement`s, and attaches a `LexicalInfo` payload to each element.

At **unparse** time the generated unparser walks the model according to the
grammar’s alternatives and asks `DefaultFormatter` for each terminal/lexer
rule: whether an optional is present, which hidden text to emit before the
token, and what text to use for the token itself (value vs original lexeme).

Nothing in this design is a concrete syntax tree (CST). Trivia is **not**
owned by individual tokens as first-class nodes; it is an ordered slot list
on each rule instance. That is enough for library-grade round-trip and
surgical edits; it is not an IDE node model.

---

## 2. What lives on `LexicalInfo`

```text
LexicalInfo
  TriviaPiece[]      triviaPieces      // hidden text before each terminal of this rule
  OptionalState[]    optionalStates    // path-keyed optional presence
  ListShapeHint[]    listShapeHints    // codegen list geometry for splice
  OriginalLexeme[]   originalLexemes   // type-mapped spellings
  String             grammarElementPath
  CodeRange          originalRange
```

### 2.1 Trivia slots (`TriviaPiece`)

For a rule instance, the parse-time text between terminals (and some empty
pads) is stored as an ordered list: **one slot before each terminal** of that
rule’s footprint, plus a trailing empty pad for EOF-less / end-of-rule cases.

A slot holds the input text between the previous default-channel token and the
terminal, taken **by character position** (#61). It therefore contains what the
lexer sent to another channel (`-> channel(HIDDEN)`) *and* what it skipped
(`-> skip`): grammars-v4 grammars that skip white-space or comments round-trip
unchanged. This needs exact token positions. When the tokens do not lie in the
input in stream order — a lexer base class that synthesizes tokens with
computed ranges, or emits a token after one that lies behind it — the slots are
built from the hidden-channel tokens between two terminals instead (the earlier
behaviour), for the whole input.

Token **text** is not in trivia. Values are rendered from properties (or from
`OriginalLexeme` when applicable). Trivia only holds the whitespace/comments
*between* those terminals.

Example — ArrayLang `'(', INT, ',', INT, ')', EOF`:

| Slot index | Typical content | Before |
|------------|-----------------|--------|
| 0 | `""` or leading WS | `(` |
| 1 | `" "` or `""` | first value |
| 2 | `""` | `,` |
| 3 | `"  "` / `"\n "` | second value |
| 4 | `" "` | `)` |
| 5 | `""` | EOF / pad |

### 2.2 Optional presence (`OptionalState`)

Each optional grammar element records:

| Field | Meaning |
|-------|---------|
| `grammarElementPath` | Stable path in the rewritten grammar (e.g. `/r1/a0/sr0/a0/e0`) |
| `occurrenceIndex` | Per-path occurrence on this rule instance (`0`, `1`, …) |
| `present` | Whether that occurrence was present in the input |

The formatter looks up `(path, occurrenceIndex)` when unparsing an optional
terminal:

- Match found ⇒ use `present`
- Path recorded for other occurrences but not this one ⇒ **absent**
- No `optionalStates` at all:
  - parsed element (original range / trivia / grammar path) ⇒ **absent**
    (parse often omits absent optionals from the state list)
  - programmatic bare model ⇒ **present** (pretty-print), unless nothing in
    the model asks for the construct (`RuleInfo.isUnbackedOptional()`, #60):
    optional punctuation such as `';'?` or `(',' '...')?` is left out, and a
    block like `('(' arglist? ')')?` is left out while its properties are all
    unset and printed once one is set; an optional keyword label
    (`('anchor:')?`) stays printed as the fuller form
- Wildcard state `path="*"` with `present=true` ⇒ **force all present**
  (used when null→value on a fully unrecorded optional group)

An optional list label such as `args+=typeArguments?` also records absent
occurrences (#80). In `java.util.List<T>`, the first identifier has no
arguments. The repeated part has two occurrences, absent for `util` and
present for `List`. The generated unparser advances the occurrence counter
on each visit and consumes a list value only at a present position. This
happens before any formatter callback, including for parser-rule children.

The model still stores just the values, with no placeholders. If the number
of recorded present positions differs from the list size, or the model has
no recorded positions, the unparser consumes values from left to right.
When every optional position follows an item from the same required list,
shortening that list can leave too few positions. The unparser then uses
the remaining positions to avoid dropping values.

### 2.3 List shape hints (`ListShapeHint`)

Codegen analyzes the unparser model and attaches hints so structural list
edits can splice trivia without guessing from `trivia.size()` alone:

| Field | Role |
|-------|------|
| `propertyName` | List property (`values`, `ids`, …) |
| `kind` | `PRIMITIVE_DELIMITED` or `MODEL_DELIMITED` |
| `prefixCount` / `suffixCount` | Terminals before first / after last item (fixed suffix excludes trailing `','?`) |
| `separatorCount` (`K`) | Terminals between consecutive items (`1` for `,`, `2` for `',' 'and'`, `0` for `ID (ID)*`) |
| `optionalTrailingCount` (`T`) | Optional trailing separator terminals (`1` for `','?`); present/absent from trivia size |
| `orderIndex` | Left-to-right list order on the same alternative |
| `alternativeIndex` | Top-level alternative the shape was derived from |
| `modelTyped` | Children are `CodeElement`s vs primitives |

**Primitive size:** `prefix + n + (n-1)*K + suffix` (+ `T` when trailing present and `n > 0`)  
**Model-typed parent size:** `prefix + (n-1)*K + suffix` (+ `T` likewise; values live on children)

Every top-level alternative is analyzed. When several candidates share a
property name, the converter picks the hint whose expected size matches the
actual trivia footprint (`alternativeIndex` scopes sibling multi-list math).

### 2.4 Original lexemes

Type-mapped lexer rules (e.g. `DOUBLE → Double`) store `{property, index, text, valueKey}`
at parse time. On unparse, if `String.valueOf(currentValue)` still equals
`valueKey`, the original spelling is emitted (`1` stays `1`, not `1.0`).

---

## 3. Formatter algorithm (per terminal)

For each terminal / lexer-rule step in the unparser:

1. **Optional?** — only for terminals that are optional *for the formatter*:
   under a `?`, or inside a literal-only repetition. A terminal inside a
   property-driven repetition such as the `','` of `(',' item)*` is present by
   construction (the unparser only enters the iteration when there is an item),
   so recorded states are not consulted for it — this is what lets a list grow
   beyond the iterations that existed at parse time.  
   - Resolve `OptionalState` by `(rulePath, occurrenceCounter)` (see §2.2).  
   - If absent → mark consumed, emit nothing, do **not** advance trivia.  
   - If present (including wildcard force-all) → continue.
2. **Trivia**  
   - If `triviaPieces` is non-empty, emit `triviaPieces[counter]` and increment.  
   - If empty → **programmatic / cleared** path: ask
     `ProgrammaticSeparatorPolicy` (default: one space before lexer-rule
     tokens, none before string terminals like `,`).
3. **Token text**  
   - Prefer matching `OriginalLexeme`; else type-map / `String.valueOf`.

Root elements may emit a final trailing trivia slot after the walk.

### Checking tentative output

`unparseChecked()` validates the model, renders its current text and strictly
reparses the complete document for semantic equality. Its comparison parser
skips the original lexemes and trivia that would install edit rules during
`atomicEdit()`. The renderer still uses the live model's lexical metadata.
For a `RuleMap`, it attaches a detached copy of the target to a temporary
wrapper so the check preserves the live child's parent.

An invalid result carries diagnostics. Throw from the edit body to reject
the edit, or fix the model and run the check again before returning.

---

## 4. Edit invalidation

When a `CodeElement` first receives its `LexicalInfo`, the generated setter
binds VMF maintenance rules to eligible scalars, lists and single contained children. These
rules see each write immediately, even when two list edits reuse an index
within one `atomicEdit()`. The resulting lexical changes participate in the
same rollback and undo history. Replay restores those changes directly.

When a setter replaces a single child, its rule adjusts the new child's
leading separator after the parent links settle. Undo restores the detached
fragment's original whitespace as well as the old child. A local listener
handles ordinary edits to unsupported properties. It skips maintained sources.

| Edit | Trivia / lexical effect |
|------|-------------------------|
| In-place primitive/string rewrite (`list.set`, non-null→non-null property) | **Keep** all trivia; invalidate that index’s original lexeme |
| Model-typed child insert/replace | **Keep** parent trivia; ensure leading space on new child if needed |
| Structural list add/remove (recognized shape) | **Splice** slots using `ListShapeHint` (or heuristic for single lists) |
| Optional null↔value | **Update** `OptionalState.present` (or default-present + trivia footprint); keep leading rule trivia |
| Unrecognized structural shape | **Clear** trivia on that element → conservative separators |

### 4.1 List splice (primitive)

Layout: `[P prefix][val][sep×K]…[val][S suffix]`

- Remove item `i`: drop the value slot and its coupling `K` separator slots
  (last remaining item drops **only** the value — prefix/suffix stay, so
  `()` can remain after emptying a parenthesized one-or-more list).
- Insert at `0`: insert value (+ `K` seps); pad so the new head is not glued
  to a previous terminal (e.g. after `;` in a multi-list rule).
- Insert into empty (`n=0`): insert a single value slot inside `P…S`.

### 4.2 List splice (model-typed)

Parent holds only brackets/commas (or bare commas + pad). Children own their
leading whitespace. `K=0` (separator-less) is a no-op on the parent.

### 4.3 Multi-list rules

Inter-list terminals (e.g. `;`) belong to the **previous** list’s suffix.
Trailing openers (`(` after `;`) belong to the **next** list’s prefix.
`computeTriviaBaseForList` sums earlier lists’ sizes so each splice is local.

---

## 5. Grammar shapes that work well

| Shape | Notes |
|-------|-------|
| `'(' t (',' t)* ')'` | Parenthesized primitive — ArrayLang |
| `t (',' t)*` | Bare primitive |
| `t ('\|' t)*` | Non-comma single-terminal sep |
| `t (',' 'and' t)*` | Multi-token sep (`K=2`) |
| `t (t)*` | Separator-less (`K=0`); prefer this over a lone `t+` for unparse |
| `'(' t (',' t)* ','? ')'` | Optional trailing comma (`T=1`) |
| Multi-alt lists | Shapes on every alt; prefer distinct properties/keywords per alt |
| Two lists + trailer/opener | `ids… ';' '(' nums… ')'` |
| Model-typed `'[' v (',' v)* ']'` | JSON arrays/objects |
| Bare model-typed `item (',' item)*` | Parent commas only |

**User recommendation (not a codegen feature):** if a shape is still
unrecognized, wrap items as model types (`value: n=INT`) so add/remove only
touches a leaf and parent trivia is not cleared.

**Separator-less lists:** both spellings unparse. `items+=ID (items+=ID)*`
additionally gets a `ListShapeHint` (`K=0`) so add/remove splice trivia;
`items+=ID+` round-trips unedited input and in-place edits exactly, and falls
back to conservative separators after a structural add/remove.

```antlr
items+=ID (items+=ID)*   // two labeled occurrences, K=0: splice-aware
items+=ID+               // single EBNF element: exact round trip, conservative splice
```

---

## 6. What still clears / needs a CST leap

Doable on this model and already handled where noted above. Still **out of
scope without richer per-gap or CST state**:

| Case | Why |
|------|-----|
| Separators that differ by **index** (Oxford comma: `,` then `, and`) | Needs per-gap separator kind |
| Unlabeled alt separators (`(('+'\|'-') t)*` with no property) | Choice not on the model |
| Optional separator **per gap** (`(','? item)*`) | Presence varies by index |
| Arbitrary cross-rule moves keeping outer container trivia perfectly | Trivia is rule-scoped |

See assessment § *Remaining gaps* for the CST leap boundary.

---

## 7. Programmatic models and mixed-mode formatting

Elements created without parsing have empty `triviaPieces` and usually empty
`optionalStates`. For every terminal of such an element — and for every
terminal of an element whose trivia a structural edit cleared — the default
formatter asks its `ProgrammaticSeparatorPolicy` what to emit *before* the
terminal. Parsed terminals never consult the policy, so a policy can only
change text that has no original to preserve.

The policy sees a `FormattingContext`: the previously rendered terminal, the
element depth, whether the output is at a line start, and the position / line.
It is also told about **every** rendered terminal (`terminal(ruleInfo,
programmatic)`), parsed or not, so it can track structure such as brace depth
through regions it is never asked about. Two built-ins:

| Policy | Output for programmatic parts |
|---|---|
| `ConservativeSeparatorPolicy` (default) | single spaces, never glues word-like tokens; flat |
| `BlockIndentSeparatorPolicy` (`Formatter.newBlockIndentFormatter()`) | line break after `{` `}` `;`, indentation by block depth, no space before `; , ) ] . (` or after `( [ .` — all sets configurable |
| `IndentationTokenSeparatorPolicy` (`Formatter.newIndentationTokenFormatter()`) | for languages whose line ends and blocks are tokens (Python's `NEWLINE` / `INDENT` / `DEDENT`): tracks the indentation in effect through every rendered `INDENT`/`DEDENT`, starts a statement after a `NEWLINE`/`DEDENT` on a new line at that depth, never glues word-like tokens, no space before `) ] } , : ; .` or after `( [ { .`, a bracket follows an identifier directly — token names and sets configurable |

```java
unparser.setFormatter(Formatter.newBlockIndentFormatter());
String out = unparser.unparse(model);               // parsed bytes exact, inserted subtree indented
for (Formatter.OutputRange r : unparser.getFormatter().programmaticRanges()) {
    r.getElement(); r.getStart(); r.getEnd();         // char offsets, end exclusive
    r.getStartLine(); r.getEndLine();                 // 1-based, inclusive → external formatter --lines
}
```

A separator policy only ever writes *between* tokens. In an
indentation-structured language the structure itself is tokens, so a block
built from scratch needs its `NEWLINE`, `INDENT` (the indentation of the
block's first line) and `DEDENT` (empty) values — they are ordinary
properties of the block. `<Grammar>TriviaSupport.fillIndentationTokens(root,
indentUnit)` sets every unset one by nesting depth: an `INDENT` becomes the
enclosing block's indentation (parsed or filled) plus one unit, so a new block
inside a parsed one continues the parsed indentation; values that are set are
left alone (idempotent). It finds the token properties through the VMF
annotation `vmf-text:token` that every token-typed property carries (its
value is the token's grammar name, `TriviaSupport.tokenOf(property)`):

```java
Python3TriviaSupport.fillIndentationTokens(model.getRoot(), "    ");   // "\n", NEWLINE/INDENT/DEDENT by default
unparser.setFormatter(Formatter.newIndentationTokenFormatter());
String out = unparser.unparse(model);               // parsed bytes exact, new blocks at their depth
```

Policies that track structure are told when a new document starts
(`documentStart()`), so one formatter instance can be reused.

`programmaticRanges()` lists the elements rendered without lexical
information after the last top-level unparse, outermost first. Everything
outside those ranges reproduces the parsed input byte for byte, which is what
makes them safe input for google-java-format `--lines` or clang-format
`-lines`. The pre-0.2.4 route — a custom `Formatter` passed to
`setFormatter(...)` — still exists but replaces lexical preservation entirely.

---

## 8. Source bundles vs unparse-after-edit

Source bundles store original source for persistence / restore-when-semantics-
match. They are **orthogonal** to unparse-after-edit: editing the model and
calling `unparse()` always goes through the formatter + `LexicalInfo`, not
through bundle restore.

---

## 9. How to verify

```bash
# full chain (mirrors CI)
sh ./build-and-test-all.sh

# focused lexical suite
cd test-suite
sh ./gradlew test --tests "eu.mihosoft.vmftext.tests.lexicalpreservation.*" --no-daemon

# examples (0.2.1 from Central, or mavenLocal after local publish)
cd examples/list-separators && ./gradlew run
```

Runnable demos: [`examples/README.md`](../examples/README.md).
