/*
 * Copyright 2017-2018 Michael Hoffer <info@michaelhoffer.de>. All rights reserved.
 * Copyright 2017-2018 Goethe Center for Scientific Computing, University Frankfurt. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * If you use this software for scientific research then please cite the following publication(s):
 *
 * M. Hoffer, C. Poliwoda, & G. Wittum. (2013). Visual reflection library:
 * a framework for declarative GUI programming on the Java platform.
 * Computing and Visualization in Science, 2013, 16(4),
 * 181–192. http://doi.org/10.1007/s00791-014-0230-y
 */
package eu.mihosoft.vmftext.tests;

import eu.mihosoft.vmf.runtime.core.UndoHistory;
import eu.mihosoft.vmftext.tests.arraylang.Array;
import eu.mihosoft.vmftext.tests.arraylang.ArrayLangModel;
import eu.mihosoft.vmftext.tests.arraylang.parser.ArrayLangModelParser;
import eu.mihosoft.vmftext.tests.arraylang.unparser.ArrayLangModelUnparser;
import eu.mihosoft.vmftext.tests.arraylang.unparser.ArrayLangUnparseResult.Kind;
import eu.mihosoft.vmftext.tests.arraylang.unparser.Formatter;
import eu.mihosoft.vmftext.tests.entrycollision.parser.ConfigModelParser;
import eu.mihosoft.vmftext.tests.entrycollision.unparser.ConfigModelUnparser;
import eu.mihosoft.vmftext.tests.json.parser.JSONModelParser;
import eu.mihosoft.vmftext.tests.json.unparser.JSONModelUnparser;
import eu.mihosoft.vmftext.tests.matchcorrectalt.parser.MatchCorrectAltTestModelParser;
import eu.mihosoft.vmftext.tests.matchcorrectalt.unparser.MatchCorrectAltTestModelUnparser;
import java.io.PrintWriter;
import java.util.ArrayList;
import org.junit.Test;

import static org.junit.Assert.*;

public class CheckedUnparseTest {
    private final ArrayLangModelParser parser = new ArrayLangModelParser();
    private final ArrayLangModelUnparser printer = new ArrayLangModelUnparser();

    @Test
    public void checkedUnparseSeesTentativeEditsWithoutAddingHistory() {
        String source = "(1.00 , // keep\r\n 2.0, 3.000 )";
        String edited = source.replace("2.0", "4.0");
        var model = parser.parse(source);
        var events = new ArrayList<String>();
        model.vmf().changes().addRecursiveListener(change -> events.add(change.propertyName()));
        try (var history = UndoHistory.open(model)) {
            model.vmf().atomicEdit(() -> assertCheckedText(source, model));
            assertTrue(events.isEmpty());
            assertFalse(history.canUndo());

            model.vmf().atomicEdit(() -> {
                model.getRoot().getValues().set(1, 4.0);
                model.vmf().atomicEdit(() -> assertCheckedText(edited, model));
                assertCheckedText(edited, model);
                assertTrue(events.isEmpty());
            });
            assertFalse(events.isEmpty());
            assertEquals(UndoHistory.Result.APPLIED, history.undo());
            assertFalse(history.canUndo());
            assertEquals(source, printer.unparse(model));
            assertEquals(UndoHistory.Result.APPLIED, history.redo());
            assertEquals(edited, printer.unparse(model));
        }
    }

    private void assertCheckedText(String expected, ArrayLangModel model) {
        var result = printer.unparseChecked(model);
        if (!result.isValid()) {
            fail(result.getDiagnostics().get(0).getMessage());
        }
        assertEquals(expected, result.getText().orElseThrow());
    }

    @Test
    public void invalidDraftCanBeRepairedAndCheckedAgainBeforeCommit() {
        var model = parser.parse("(1)");
        model.vmf().atomicEdit(() -> {
            var values = model.getRoot().getValues();
            values.clear();
            var invalid = printer.unparseChecked(model);
            assertTrue(invalid.getText().isEmpty());
            assertEquals(Kind.MULTIPLICITY, invalid.getDiagnostics().get(0).getKind());
            values.add(2.0);
            assertCheckedText("(2.0)", model);
        });
        assertEquals("(2.0)", printer.unparse(model));
    }

    @Test
    public void rejectingInvalidSpellingRollsBackTheEditAndItsOriginalLexeme() {
        String source = "(1, 2.00)";
        var model = parser.parse(source);
        var values = model.getRoot().getValues();
        var spellings = model.getRoot().getLexicalInfo().getOriginalLexemes();
        var original = spellings.get(1);
        var reject = new IllegalArgumentException("Invalid output");
        try (var history = UndoHistory.open(model)) {
            assertSame(reject, assertThrows(IllegalArgumentException.class, () ->
                    model.vmf().atomicEdit(() -> {
                        values.set(1, 1.0E7);
                        var result = printer.unparseChecked(model);
                        assertTrue(result.getText().isEmpty());
                        var error = result.getDiagnostics().get(0);
                        assertEquals(Kind.SYNTAX, error.getKind());
                        assertEquals("/root/values", error.getPath());
                        assertEquals(1, error.getIndex());
                        assertEquals("DOUBLE", error.getExpected());
                        throw reject;
                    })));
            assertFalse(history.canUndo());
            assertSame(original, spellings.get(1));
            assertCheckedText(source, model);
        }
    }

    @Test
    public void missingRequiredValuesAreDeferredUntilValidation() {
        var model = parser.parse("(1)");
        model.getRoot().getValues().clear();
        assertFalse(model.vmf().content().validate().isValid());
        var result = printer.unparseChecked(model);
        assertFalse(result.isValid());
        assertTrue(result.getText().isEmpty());
        var error = result.getDiagnostics().get(0);
        assertEquals(Kind.MULTIPLICITY, error.getKind());
        assertEquals("Array", error.getRule());
        assertEquals("/root/values", error.getPath());
        assertEquals(-1, error.getIndex());
        assertEquals("at least 1", error.getExpected());
        assertEquals(model.getRoot().getCodeRange(), error.getRange().orElseThrow());

        var fresh = ArrayLangModel.newInstance();
        assertEquals("/root", printer.unparseChecked(fresh).getDiagnostics().get(0).getPath());
        fresh.setRoot(Array.newInstance());
        assertTrue(printer.unparseChecked(fresh).getDiagnostics().get(0).getRange().isEmpty());
    }

    @Test
    public void invalidSpellingIdentifiesTheRenderedPropertyAndIndex() {
        for (String source : new String[] { "(1)", "(1.00, // \uD83E\uDD5D\r\n 2, 1)" }) {
            var model = parser.parse(source);
            int index = model.getRoot().getValues().size() - 1;
            model.getRoot().getValues().set(index, 10000000.0);
            assertTrue(model.vmf().content().validate().isValid());
            assertTrue(printer.unparse(model).endsWith("1.0E7)"));
            var result = printer.unparseChecked(model);
            assertFalse(result.isValid());
            assertTrue(result.getText().isEmpty());
            var error = result.getDiagnostics().get(0);
            assertEquals(Kind.SYNTAX, error.getKind());
            assertEquals("Array", error.getRule());
            assertEquals("/root/values", error.getPath());
            assertEquals(index, error.getIndex());
            assertEquals("DOUBLE", error.getExpected());
            assertEquals(model.getRoot().getCodeRange(), error.getRange().orElseThrow());
        }
    }

    @Test
    public void optionalAndAlternativeSpecificPropertiesRemainOptional() {
        var config = new ConfigModelParser().parse("set(mode); set(mode);");
        var configPrinter = new ConfigModelUnparser();
        assertTrue(configPrinter.unparseChecked(config).isValid());
        config.getRoot().getEntries().get(1).setKey(null);
        var diagnostic = configPrinter.unparseChecked(config).getDiagnostics().get(0);
        assertEquals("/root/entries/1/key", diagnostic.getPath());

        for (String input : new String[] { "[]", "{}", "[1,2]" }) {
            var json = new JSONModelParser().parse(input);
            assertTrue(json.vmf().content().validate().isValid());
            assertEquals(input, new JSONModelUnparser().unparseChecked(json).getText().orElseThrow());
        }
    }

    @Test
    public void nestedInvalidTokenUsesTheOwningElementPath() {
        var config = new ConfigModelParser().parse("set(mode) = low; set(mode) = low;");
        var entry = config.getRoot().getEntries().get(1);
        entry.setValue("123");
        var error = new ConfigModelUnparser().unparseChecked(config).getDiagnostics().get(0);
        assertEquals("Entry", error.getRule());
        assertEquals("/root/entries/1/value", error.getPath());
        assertEquals("ID", error.getExpected());
        assertEquals(entry.getCodeRange(), error.getRange().orElseThrow());
    }

    @Test
    public void validEditPreservesAdjacentTriviaAndOriginalSpellings() {
        String source = "(1.00 , // keep\r\n 2.0, 3.000 )";
        var model = parser.parse(source);
        model.getRoot().getValues().set(1, 4.0);
        var result = printer.unparseChecked(model);
        assertTrue(result.isValid());
        assertEquals(source.replace("2.0", "4.0"), result.getText().orElseThrow());
        assertEquals(printer.unparse(model), result.getText().orElseThrow());
        assertEquals(model, parser.parse(result.getText().orElseThrow()));

        String buffered = "name: /* keep */ abc";
        var alt = new MatchCorrectAltTestModelParser().parse(buffered);
        assertEquals(buffered, new MatchCorrectAltTestModelUnparser().unparseChecked(alt).getText().orElseThrow());
    }

    @Test
    public void syntacticallyValidButDifferentOutputFails() {
        printer.setFormatter(new Formatter() {
            @Override
            public void render(ArrayLangModelUnparser unparser, RuleInfo info, PrintWriter w, String s) {
                w.print("1".equals(s) ? "2" : s);
            }
        });
        var model = parser.parse("(1)");
        assertEquals("(2)", printer.unparse(model));
        var result = printer.unparseChecked(model);
        assertTrue(result.getText().isEmpty());
        assertEquals(Kind.SEMANTIC_MISMATCH, result.getDiagnostics().get(0).getKind());
        model.vmf().atomicEdit(() -> {
            var checked = printer.unparseChecked(model);
            assertTrue(checked.getText().isEmpty());
            assertEquals(Kind.SEMANTIC_MISMATCH, checked.getDiagnostics().get(0).getKind());
        });
    }

    @Test
    public void fullVerificationRejectsASecondDocument() {
        var printer = new JSONModelUnparser();
        printer.setFormatter(new eu.mihosoft.vmftext.tests.json.unparser.Formatter() {
            @Override
            public void done(eu.mihosoft.vmftext.tests.json.CodeElement e, boolean success, PrintWriter w) {
                if (e.getParent() == null) {
                    w.print(" [2]");
                }
            }
        });
        var model = new JSONModelParser().parse("[1]");
        assertEquals("[1] [2]", printer.unparse(model));
        var result = printer.unparseChecked(model);
        assertFalse(result.isValid());
        assertTrue(result.getDiagnostics().get(0).getMessage().contains("unexpected trailing input"));
    }
}
