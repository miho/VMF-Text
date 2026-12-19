/*
 * Copyright 2017-2026 Michael Hoffer <info@michaelhoffer.de>. All rights reserved.
 * Licensed under the Apache License, Version 2.0.
 */
package eu.mihosoft.vmftext.tests.arraylang;

import eu.mihosoft.vmf.runtime.core.VObject;
import eu.mihosoft.vmf.runtime.core.internal.VObjectInternal;
import eu.mihosoft.vmftext.tests.arraylang.parser.ArrayLangModelParser;
import eu.mihosoft.vmftext.tests.arraylang.unparser.ArrayLangModelUnparser;
import org.junit.Assert;
import org.junit.Test;

import java.util.List;
import java.util.function.Consumer;

/**
 * Lexical preservation for ArrayLang list mutations: in-place set, structural
 * add/remove with surgical trivia splicing for the
 * {@code '(' item (',' item)* ')'} shape.
 */
public class ArrayLangListEditLexicalPreservationTest {

    private final ArrayLangModelParser parser = new ArrayLangModelParser();
    private final ArrayLangModelUnparser unparser = new ArrayLangModelUnparser();

    @Test
    public void editsSurviveCopyAndRestore() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper()
                .registerModule(eu.mihosoft.vmf.jackson.VMFJacksonModule.newInstance());
        String source = "(1 ,  2.00,\n 3 )";
        ArrayLangModel original = parser.parse(source);
        for (ArrayLangModel copy : List.of(
                parser.parse(source), original.clone(),
                mapper.readValue(mapper.writeValueAsBytes(original), ArrayLangModel.class),
                parser.restoreFromSourceBundle(parser.toSourceBundle(original, source)))) {
            Assert.assertEquals(source, unparser.unparse(copy));
            List<Double> values = copy.getRoot().getValues();
            values.add(1, 7.0);
            Assert.assertEquals("(1, 7.0 ,  2.00,\n 3 )", unparser.unparse(copy));
            Assert.assertEquals(copy, parser.parse(unparser.unparse(copy)));
            values.remove(1);
            Assert.assertEquals(source, unparser.unparse(copy));
            values.remove(1);
            Assert.assertEquals("(1,\n 3 )", unparser.unparse(copy));
            Assert.assertEquals(copy, parser.parse(unparser.unparse(copy)));
            Assert.assertEquals(source, unparser.unparse(original));
        }
    }

    @Test
    public void undoRedoInsertionRestoresExactSource() {
        assertHistory(values -> values.add(1, 7.0), "(1, 7.0 ,  2.00,\n 3 )");
    }

    @Test
    public void undoRedoRemovalRestoresExactSource() {
        assertHistory(values -> values.remove(1), "(1,\n 3 )");
    }

    @Test
    public void undoRedoReplacementRestoresExactSource() {
        assertHistory(values -> values.set(1, 8.0), "(1 ,  8.0,\n 3 )");
    }

    private void assertHistory(Consumer<List<Double>> edit, String edited) {
        String source = "(1 ,  2.00,\n 3 )";
        var model = parser.parse(source);
        var info = model.getRoot().getLexicalInfo();
        var originalTrivia = List.copyOf(info.getTriviaPieces());
        var originalLexemes = List.copyOf(info.getOriginalLexemes());
        var changes = model.vmf().changes();
        changes.start();
        try {
            changes.startTransaction();
            edit.accept(model.getRoot().getValues());
            changes.publishTransaction();
        } finally {
            changes.stop();
        }
        Assert.assertEquals(1, changes.transactions().size());
        var tx = changes.transactions().get(0);
        var editedTrivia = List.copyOf(info.getTriviaPieces());
        var editedLexemes = List.copyOf(info.getOriginalLexemes());
        for (int cycle = 0; cycle < 3; cycle++) {
            if (cycle > 0) tx.changes().forEach(change -> change.apply(change.object()));
            assertState(model, edited, editedTrivia, editedLexemes);
            Assert.assertTrue(tx.isUndoable());
            tx.undo();
            assertState(model, source, originalTrivia, originalLexemes);
        }

        // The listener must still maintain lexical information outside history replay.
        edit.accept(model.getRoot().getValues());
        Assert.assertEquals(edited, unparser.unparse(model));
    }

    private void assertState(ArrayLangModel model, String source,
                             List<TriviaPiece> trivia, List<OriginalLexeme> lexemes) {
        Assert.assertEquals(parser.parse(source), model);
        Assert.assertEquals(source, unparser.unparse(model));
        var root = model.getRoot();
        var info = root.getLexicalInfo();
        Assert.assertSame(model, ((VObjectInternal) root)._vmf_getContainer());
        Assert.assertSame(root, ((VObjectInternal) info)._vmf_getContainer());
        assertContained(info, trivia, info.getTriviaPieces());
        assertContained(info, lexemes, info.getOriginalLexemes());
    }

    private static void assertContained(LexicalInfo owner, List<? extends VObject> expected,
                                        List<? extends VObject> actual) {
        Assert.assertEquals(expected.size(), actual.size());
        for (int i = 0; i < expected.size(); i++) {
            Assert.assertSame(expected.get(i), actual.get(i));
            Assert.assertSame(owner, ((VObjectInternal) actual.get(i))._vmf_getContainer());
        }
    }

    @Test
    public void listSetPreservesSiblingWhitespace() {
        String source = "(1.0 ,  2.0,\n 3.0 )";
        ArrayLangModel model = parser.parse(source);
        int triviaBefore = model.getRoot().getLexicalInfo().getTriviaPieces().size();

        model.getRoot().getValues().set(1, 99.0);

        Assert.assertEquals(triviaBefore,
                model.getRoot().getLexicalInfo().getTriviaPieces().size());
        Assert.assertEquals("(1.0 ,  99.0,\n 3.0 )", unparser.unparse(model));
    }

    @Test
    public void removeMiddlePreservesSiblingWhitespace() {
        String source = "(1.0 ,  2.0,\n 3.0 )";
        ArrayLangModel model = parser.parse(source);

        model.getRoot().getValues().remove(1);

        assertTriviaSize(model, 2);
        Assert.assertEquals("(1.0,\n 3.0 )", unparser.unparse(model));
    }

    @Test
    public void removeFirstKeepsFormerSecondLeadingTrivia() {
        String source = "(1.0 ,  2.0,\n 3.0 )";
        ArrayLangModel model = parser.parse(source);

        model.getRoot().getValues().remove(0);

        assertTriviaSize(model, 2);
        Assert.assertEquals("(  2.0,\n 3.0 )", unparser.unparse(model));
    }

    @Test
    public void removeLastPreservesHeadWhitespace() {
        String source = "(1.0 ,  2.0,\n 3.0 )";
        ArrayLangModel model = parser.parse(source);

        model.getRoot().getValues().remove(2);

        assertTriviaSize(model, 2);
        Assert.assertEquals("(1.0 ,  2.0 )", unparser.unparse(model));
    }

    @Test
    public void addAtEndInsertsCommaAndSpace() {
        String source = "(1.0 ,  2.0 )";
        ArrayLangModel model = parser.parse(source);

        model.getRoot().getValues().add(3.0);

        assertTriviaSize(model, 3);
        Assert.assertEquals("(1.0 ,  2.0, 3.0 )", unparser.unparse(model));
    }

    @Test
    public void insertAtZeroPreservesFormerHead() {
        String source = "(1.0 ,  2.0 )";
        ArrayLangModel model = parser.parse(source);

        model.getRoot().getValues().add(0, 0.5);

        assertTriviaSize(model, 3);
        Assert.assertEquals("(0.5, 1.0 ,  2.0 )", unparser.unparse(model));
    }

    @Test
    public void insertAtZeroThenRemoveRestoresExact() {
        String source = "(1.0 ,  2.0 )";
        ArrayLangModel model = parser.parse(source);

        model.getRoot().getValues().add(0, 0.5);
        Assert.assertEquals("(0.5, 1.0 ,  2.0 )", unparser.unparse(model));

        model.getRoot().getValues().remove(0);
        Assert.assertEquals(source, unparser.unparse(model));
        assertTriviaSize(model, 2);
    }

    @Test
    public void insertInMiddleKeepsExistingCommaTrivia() {
        String source = "(1.0 ,  2.0 )";
        ArrayLangModel model = parser.parse(source);

        model.getRoot().getValues().add(1, 9.0);

        assertTriviaSize(model, 3);
        Assert.assertEquals("(1.0, 9.0 ,  2.0 )", unparser.unparse(model));
    }

    @Test
    public void removeOnlyElementKeepsPrefixSuffixTrivia() {
        String source = "(1.0 )";
        ArrayLangModel model = parser.parse(source);
        int before = model.getRoot().getLexicalInfo().getTriviaPieces().size();

        model.getRoot().getValues().remove(0);

        // Drop only the value slot; keep '(' / ')' / pad so add-back can splice.
        Assert.assertFalse(model.getRoot().getLexicalInfo().getTriviaPieces().isEmpty());
        Assert.assertEquals(before - 1,
                model.getRoot().getLexicalInfo().getTriviaPieces().size());
        Assert.assertTrue(model.getRoot().getValues().isEmpty());
    }

    @Test
    public void removeOnlyElementThenAddRestoresParentheses() {
        String source = "(1.0 )";
        ArrayLangModel model = parser.parse(source);
        model.getRoot().getValues().remove(0);
        model.getRoot().getValues().add(9.0);
        Assert.assertEquals("(9.0 )", unparser.unparse(model));
    }

    @Test
    public void addThenRemoveRoundTripsPreservedShape() {
        String source = "(1.0 ,  2.0,\n 3.0 )";
        ArrayLangModel model = parser.parse(source);

        model.getRoot().getValues().add(1, 8.0);
        Assert.assertEquals("(1.0, 8.0 ,  2.0,\n 3.0 )", unparser.unparse(model));

        model.getRoot().getValues().remove(1);
        Assert.assertEquals(source, unparser.unparse(model));
        assertTriviaSize(model, 3);
    }

    @Test
    public void uneditedRoundTripStillExact() {
        String source = " (1.0 ,2.0 , 3.0, 4.0\n,5.0,\n6.0,7.0,8.0, 0.0 )";
        ArrayLangModel model = parser.parse(source);
        Assert.assertEquals(source, unparser.unparse(model));
    }

    @Test
    public void bulkRemoveTwoIndicesPreservesRemainingWhitespace() {
        String source = "(1.0 ,  2.0,\n 3.0 ,  4.0 )";
        ArrayLangModel model = parser.parse(source);

        // remove indices 1 and 3 (2.0 and 4.0) via removeAll
        model.getRoot().getValues().removeAll(1, 3);

        assertTriviaSize(model, 2);
        Assert.assertEquals("(1.0,\n 3.0 )", unparser.unparse(model));
    }

    @Test
    public void bulkAppendPreservesHeadWhitespace() {
        String source = "(1.0 ,  2.0 )";
        ArrayLangModel model = parser.parse(source);

        model.getRoot().getValues().addAll(
                java.util.Arrays.asList(3.0, 4.0));

        assertTriviaSize(model, 4);
        Assert.assertEquals("(1.0 ,  2.0, 3.0, 4.0 )", unparser.unparse(model));
    }

    private static void assertTriviaSize(ArrayLangModel model, int nValues) {
        // '(' + N values + (N-1) commas + ')' + EOF + pad == 2N+3
        Assert.assertEquals(2 * nValues + 3,
                model.getRoot().getLexicalInfo().getTriviaPieces().size());
    }
}
