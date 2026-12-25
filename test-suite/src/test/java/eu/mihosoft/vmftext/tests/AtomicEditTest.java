/*
Copyright 2017-2026 Michael Hoffer <info@michaelhoffer.de>. All rights reserved.
Copyright 2017-2026 Goethe Center for Scientific Computing, University Frankfurt. All rights reserved.

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.

If you use this software for scientific research then please cite the following publication(s):

M. Hoffer, C. Poliwoda, & G. Wittum. (2013). Visual reflection library:
a framework for declarative GUI programming on the Java platform.
Computing and Visualization in Science, 2013, 16(4),
181–192. http://doi.org/10.1007/s00791-014-0230-y
*/
package eu.mihosoft.vmftext.tests;

import com.fasterxml.jackson.databind.ObjectMapper;
import eu.mihosoft.vmf.jackson.VMFJacksonModule;
import eu.mihosoft.vmf.runtime.core.UndoHistory;
import eu.mihosoft.vmftext.tests.arraylang.Array;
import eu.mihosoft.vmftext.tests.arraylang.ArrayLangModel;
import eu.mihosoft.vmftext.tests.arraylang.parser.ArrayLangModelParser;
import eu.mihosoft.vmftext.tests.arraylang.unparser.ArrayLangModelUnparser;
import eu.mihosoft.vmftext.tests.json.parser.JSONModelParser;
import eu.mihosoft.vmftext.tests.json.unparser.JSONModelUnparser;
import eu.mihosoft.vmftext.tests.lexicalpreservation.optoccurrence.parser.OptOccurrenceModelParser;
import eu.mihosoft.vmftext.tests.lexicalpreservation.optoccurrence.unparser.OptOccurrenceModelUnparser;
import eu.mihosoft.vmftext.tests.listgrow.Param;
import eu.mihosoft.vmftext.tests.listgrow.parser.ListGrowModelParser;
import eu.mihosoft.vmftext.tests.listgrow.unparser.ListGrowModelUnparser;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class AtomicEditTest {

    @Test
    public void repeatedPositionsKeepExactSpellingsAndRestoreTheSameMetadata() throws Exception {
        var parser = new ArrayLangModelParser();
        var printer = new ArrayLangModelUnparser();
        var mapper = new ObjectMapper().registerModule(VMFJacksonModule.newInstance());
        String source = "(1 ,  2.00, 2.0,\r\n 3 )";
        String edited = "(1,\r\n 3 )";
        var parsed = parser.parse(source);
        var copy = Array.newBuilder().withValues(parsed.getRoot().getValues())
                .withLexicalInfo(parsed.getRoot().getLexicalInfo().clone()).build();
        for (var model : List.of(ArrayLangModel.newBuilder().withRoot(copy).build(), parsed.clone(),
                mapper.readValue(mapper.writeValueAsBytes(parsed), ArrayLangModel.class),
                parser.restoreFromSourceBundle(parser.toSourceBundle(parsed, source)), parsed)) {
            var root = model.getRoot();
            var info = root.getLexicalInfo();
            var trivia = List.copyOf(info.getTriviaPieces());
            var spellings = List.copyOf(info.getOriginalLexemes());
            var events = new ArrayList<String>();
            model.vmf().changes().addRecursiveListener(e -> events.add(e.propertyName()));
            try (var history = UndoHistory.open(model)) {
                Runnable remove = () -> {
                    root.getValues().remove(1);
                    assertEquals(3, info.getOriginalLexemes().size());
                    model.vmf().atomicEdit(() -> root.getValues().remove(1));
                    assertEquals(2, info.getOriginalLexemes().size());
                    assertEquals(edited, root.asString());
                    assertTrue(events.isEmpty());
                };
                var abort = new IllegalArgumentException("cancel");
                assertSame(abort, assertThrows(IllegalArgumentException.class, () ->
                        model.vmf().atomicEdit(() -> {
                            remove.run();
                            throw abort;
                        })));
                assertTrue(events.isEmpty());
                assertFalse(history.canUndo());
                assertFalse(history.canRedo());
                assertEquals(source, printer.unparse(model));
                sameItems(trivia, info.getTriviaPieces());
                sameItems(spellings, info.getOriginalLexemes());

                model.vmf().atomicEdit(remove);
                assertFalse(events.isEmpty());
                assertEquals(edited, printer.unparseChecked(model).getText().orElseThrow());
                for (int pass = 0; pass < 2; pass++) {
                    assertEquals(UndoHistory.Result.APPLIED, history.undo());
                    assertFalse(history.canUndo());
                    assertEquals(source, printer.unparse(model));
                    sameItems(trivia, info.getTriviaPieces());
                    sameItems(spellings, info.getOriginalLexemes());
                    assertThrows(IllegalArgumentException.class, () -> model.vmf().atomicEdit(() -> {
                        root.getValues().set(0, 9.0);
                        throw abort;
                    }));
                    assertEquals(source, printer.unparse(model));
                    assertTrue(history.canRedo());
                    assertEquals(UndoHistory.Result.APPLIED, history.redo());
                    assertFalse(history.canRedo());
                    assertEquals(edited, printer.unparse(model));
                }
            }
        }
    }

    private static void sameItems(List<?> before, List<?> after) {
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) assertSame(before.get(i), after.get(i));
    }

    @Test
    public void optionalScalarChangesAreVisibleInTheBodyAndReversible() {
        var parser = new OptOccurrenceModelParser();
        var printer = new OptOccurrenceModelUnparser();
        String source = "x (keep), x";
        var model = parser.parse(source);
        var item = model.getRoot().getItems().get(1);
        try (var history = UndoHistory.open(model)) {
            model.vmf().atomicEdit(() -> {
                item.setName("new");
                assertEquals("x (keep), x (new)", printer.unparse(model));
            });
            assertEquals(UndoHistory.Result.APPLIED, history.undo());
            assertEquals(source, printer.unparse(model));
            assertEquals(UndoHistory.Result.APPLIED, history.redo());
            assertEquals("x (keep), x (new)", printer.unparse(model));
        }
    }

    @Test
    public void childListRestoresParentIdentityAndAllowsConstructionInsideTheEdit() {
        var parser = new ListGrowModelParser();
        var printer = new ListGrowModelUnparser();
        String source = "( int a ,int b, int c  )";
        var model = parser.parse(source);
        var call = model.getRoot();
        var params = call.getParams();
        var original = List.copyOf(params);
        var insert = parser.parse("(double z)").getRoot().getParams().remove(0);
        Runnable change = () -> {
            params.remove(1);
            params.add(1, insert);
            assertSame(call, insert.root());
            assertSame(call, insert.pathToRoot().get(1));
            assertNull(original.get(1).getParent());
        };
        try (var history = UndoHistory.open(model)) {
            assertThrows(IllegalArgumentException.class, () -> model.vmf().atomicEdit(() -> {
                change.run();
                throw new IllegalArgumentException("cancel");
            }));
            sameItems(original, params);
            assertSame(call, original.get(1).getParent());
            assertNull(insert.getParent());
            assertEquals(source, printer.unparse(model));
            assertFalse(history.canUndo());

            model.vmf().atomicEdit(change);
            String edited = printer.unparseChecked(model).getText().orElseThrow();
            assertEquals(model, parser.parse(edited));
            assertEquals(UndoHistory.Result.APPLIED, history.undo());
            sameItems(original, params);
            assertSame(call, original.get(1).getParent());
            assertNull(insert.getParent());
            assertEquals(source, printer.unparse(model));
            assertEquals(UndoHistory.Result.APPLIED, history.redo());
            assertSame(insert, params.get(1));
            assertEquals(edited, printer.unparse(model));
            model.vmf().atomicEdit(() ->
                    params.add(Param.newBuilder().withType("int").withName("d").build()));
            assertEquals(model, parser.parse(printer.unparse(model)));
        }
    }

    @Test
    public void singularChildReplacementRecordsItsSeparatorWithTheOwningEdge() {
        var parser = new ListGrowModelParser();
        var printer = new ListGrowModelUnparser();
        String source = "(int a ,  int...more )";
        String edited = "(int a , long...other )";
        var model = parser.parse(source);
        var call = model.getRoot();
        var old = call.getRest();
        var next = parser.parseRestParam("long...other");
        var leading = next.getLexicalInfo().getTriviaPieces().get(0);
        assertEquals("", leading.getText());
        Runnable replace = () -> {
            call.setRest(next);
            assertNull(old.getParent());
            assertSame(call, next.getParent());
            assertEquals(" ", leading.getText());
            assertEquals(edited, printer.unparse(model));
            assertEquals(edited, printer.unparseChecked(model).getText().orElseThrow());
        };
        Runnable checkRestored = () -> {
            assertSame(old, call.getRest());
            assertSame(call, old.getParent());
            assertNull(next.getParent());
            assertEquals("", leading.getText());
            assertEquals(source, printer.unparse(model));
        };
        try (var history = UndoHistory.open(model)) {
            assertThrows(IllegalArgumentException.class, () -> model.vmf().atomicEdit(() -> {
                replace.run();
                throw new IllegalArgumentException("cancel");
            }));
            checkRestored.run();
            assertFalse(history.canUndo());

            model.vmf().edit(replace);
            assertEquals(UndoHistory.Result.APPLIED, history.undo());
            checkRestored.run();
            assertEquals(UndoHistory.Result.APPLIED, history.redo());
            assertSame(next, call.getRest());
            assertEquals(" ", leading.getText());
            assertEquals(edited, printer.unparse(model));
            assertEquals(UndoHistory.Result.APPLIED, history.undo());
            checkRestored.run();

            model.vmf().atomicEdit(replace);
            assertEquals(UndoHistory.Result.APPLIED, history.undo());
            checkRestored.run();
            assertEquals(UndoHistory.Result.APPLIED, history.redo());
            assertSame(next, call.getRest());
            assertEquals(edited, printer.unparse(model));
        }
    }

    @Test
    public void reattachingLexicalMetadataDoesNotInstallRulesTwice() {
        var model = new ArrayLangModelParser().parse("(1 ,  2.00, 3.0)");
        var root = model.getRoot();
        var info = root.getLexicalInfo();
        root.setLexicalInfo(null);
        root.setLexicalInfo(info);
        model.vmf().atomicEdit(() -> root.getValues().remove(1));
        assertEquals(2, info.getOriginalLexemes().size());
        assertEquals("(1, 3.0)", root.asString());
    }

    @Test
    public void unsupportedGrammarRejectsBeforeTheBodyAndStillSupportsOrdinaryEdits() {
        // This grammar declares NullValue.value as Object.
        var model = new JSONModelParser().parse("[1.00 , 2.0,\n 3]");
        assertThrows(UnsupportedOperationException.class, () ->
                model.vmf().atomicEdit(() -> fail("body entered")));
        var array = model.vmf().content().stream(eu.mihosoft.vmftext.tests.json.Array.class)
                .findFirst().orElseThrow();
        model.vmf().edit(() -> array.getValues().remove(1));
        assertEquals("[1.00,\n 3]", new JSONModelUnparser().unparse(model));
    }
}
