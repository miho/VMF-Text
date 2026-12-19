# LSP Integration Guide

VMF-Text deliberately ships **no editor tooling** — no Eclipse plugin, no
VS Code extension, no language-server framework. That is a scope decision,
not an accident (see the non-goals in [ROADMAP.md](ROADMAP.md)): if you want
a framework that *generates* the language server for you, use
[Langium or Xtext](COMPARISON.md).

What VMF-Text gives you instead is a generated, typed API that maps cleanly
onto a language server you write yourself, e.g. with
[LSP4J](https://github.com/eclipse-lsp4j/lsp4j) (`org.eclipse.lsp4j` on
Maven Central). This guide documents that mapping. Code snippets use the
Java 24 grammar from
[`examples/java24-roundtrip`](examples/java24-roundtrip); everything works
the same for any generated grammar API.

## Capability map

| LSP capability | Generated building block |
|---|---|
| `publishDiagnostics` | ANTLR syntax errors via `parser.getErrorListeners().add(…)` |
| `documentSymbol` | `model.vmf().content().stream(…)` + `CodeElement.getCodeRange()` |
| `rename`, code actions, refactorings | typed model edit + `unparse` — untouched text stays byte-identical, so edits are minimal and safe |
| `formatting` | a custom formatter passed to the unparser (`unparser.setFormatter(…)`) |
| hover, definition, completion | yours to build — VMF-Text has no name resolution or scoping; the model plus `pathToRoot()` gives you the syntactic context |

## Converting original source ranges

A parsed `CodeElement` carries a `CodeRange` in the original input. ANTLR
lines start at 1. Absolute indices and columns start at 0 and count Unicode
code points. The stop position is **inclusive**, including on the last line
of a multiline token. LF advances the line, so CRLF advances it once. EOF
adds no character. For a rule that matches EOF the last input character can
be the stop. An empty match has length zero, stop index `start - 1` and the
insertion line and column at both ends. A newly built node may have no range.

LSP ranges use zero-based lines and an **exclusive** end. For the default
UTF-16 encoding, use the same source revision that produced the model.
Convert both absolute boundaries, including any supplementary characters
before or inside the selection. For example, in `["🥝", 123]` the number has
code-point columns 6 through 8 and UTF-16 span `[7, 10)`.

```java
static Position position(String text, int codePointIndex) {
    int offset = text.offsetByCodePoints(0, codePointIndex);
    int line = 0;
    int lineStart = 0;
    for (int i = 0; i < offset; i++) {
        if (text.charAt(i) == '\n') {
            line++;
            lineStart = i + 1;
        }
    }
    return new Position(line, offset - lineStart);
}

static Range toLspRange(String text, CodeRange r) {
    int start = r.getStart().getIndex();
    return new Range(position(text, start), position(text, start + r.getLength()));
}
```

[SourceCoordinatesTest](test-suite/src/test/java/eu/mihosoft/vmftext/tests/SourceCoordinatesTest.java)
checks the selected substrings without an editor dependency. For many queries,
cache line starts and code-point offsets per source revision. If the client
negotiates another position encoding, count UTF-8 bytes or UTF-32 code points
from the start of the line as appropriate.

## Diagnostics

Reparse on `didOpen`/`didChange` and publish the collected syntax errors.
Parsing is whole-file — there is no incremental reparse; debounce change
events if your grammar or files are large:

```java
void reparse(String uri, String text) {
    Java24ModelParser parser = new Java24ModelParser();
    List<Diagnostic> diagnostics = new ArrayList<>();
    parser.getErrorListeners().add(new BaseErrorListener() {
        @Override
        public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol,
                                int line, int charPositionInLine, String msg,
                                RecognitionException e) {
            int from = 0;
            for (int i = 1; i < line; i++) {
                from = text.indexOf('\n', from) + 1;
            }
            int offset = text.offsetByCodePoints(from, charPositionInLine);
            Position p = new Position(line - 1, offset - from);
            diagnostics.add(new Diagnostic(new Range(p, p), msg,
                    DiagnosticSeverity.Error, "vmf-text"));
        }
    });
    try {
        models.put(uri, parser.parse(text));
    } catch (Java24ModelParser.SyntaxErrorException ex) {
        models.remove(uri); // the listener has already collected the diagnostics
    }
    client.publishDiagnostics(new PublishDiagnosticsParams(uri, diagnostics));
}
```

## Document symbols

Stream the typed model, map ranges:

```java
List<DocumentSymbol> symbols = model.vmf().content()
        .stream(MethodDeclaration.class)
        .map(m -> new DocumentSymbol(
                m.getMethodName().getText(),
                SymbolKind.Method,
                toLspRange(text, m.getCodeRange()),           // full declaration
                toLspRange(text, m.getMethodName().getCodeRange()))) // selection
        .collect(Collectors.toList());
```

The same pattern serves classes, fields, records — any rule type the
grammar defines.

## Rename (and why round-trip fidelity matters here)

A rename provider is the
[round-trip showcase](examples/java24-roundtrip) wearing an LSP hat: edit
the model, unparse, and return the new text. Because everything you did not
touch is reproduced byte-identically, replacing the whole document produces
a minimal effective change — no reformatting noise in the user's diff:

```java
model.vmf().content().stream(MethodDeclaration.class)
     .filter(m -> contains(toLspRange(text, m.getMethodName().getCodeRange()), params.getPosition()))
     .forEach(m -> m.getMethodName().setText(params.getNewName()));

String newText = new Java24ModelUnparser().unparse(model);
// return newText as a full-document TextEdit
```

Two honest caveats:

- **Declaration only.** VMF-Text does not resolve references; renaming all
  *usages* requires your own resolution logic on top of the model.
- **Ranges reflect the original parse.** After model edits, reparse the
  unparsed text to refresh `getCodeRange()` values before serving further
  requests.

## Persistence for open editors

The generated source bundles (see "Source-Preserving Persistence" in the
[README](README.md)) store the semantic model together with the exact source
text and a checksum — useful when a server wants to persist state between
sessions without losing lexical fidelity.

## What this guide will not grow into

Content assist, cross-file linking, semantic validation and workspace
indexing are language-workbench territory. VMF-Text stays a
grammar-to-model library; the comparison page tells you
[when Xtext or Langium is the better choice](COMPARISON.md).
