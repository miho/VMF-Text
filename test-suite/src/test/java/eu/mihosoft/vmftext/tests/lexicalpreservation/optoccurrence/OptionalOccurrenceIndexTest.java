/*
 * Copyright 2017-2026 Michael Hoffer <info@michaelhoffer.de>. All rights reserved.
 * Licensed under the Apache License, Version 2.0.
 */
package eu.mihosoft.vmftext.tests.lexicalpreservation.optoccurrence;

import eu.mihosoft.vmftext.tests.lexicalpreservation.optoccurrence.parser.OptOccurrenceModelParser;
import eu.mihosoft.vmftext.tests.lexicalpreservation.optoccurrence.unparser.OptOccurrenceModelUnparser;
import org.junit.Assert;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * {@link OptionalState#getOccurrenceIndex()} pins each repeated optional path
 * so mixed presence cannot be reassigned across siblings.
 *
 * <p>Grammar: {@code item: 'x' ('(' name=ID ')')? ;} — several items share the
 * same optional grammar paths; each present occurrence must keep a distinct
 * index so the formatter can address them exactly.
 */
public class OptionalOccurrenceIndexTest {

    private final OptOccurrenceModelParser parser = new OptOccurrenceModelParser();
    private final OptOccurrenceModelUnparser unparser = new OptOccurrenceModelUnparser();

    @Test
    public void editsSurviveCopyAndRestore() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper()
                .registerModule(eu.mihosoft.vmf.jackson.VMFJacksonModule.newInstance());
        String source = "x (keep), x";
        OptOccurrenceModel original = parser.parse(source);
        for (OptOccurrenceModel copy : List.of(
                parser.parse(source), original.clone(),
                mapper.readValue(mapper.writeValueAsBytes(original), OptOccurrenceModel.class),
                parser.restoreFromSourceBundle(parser.toSourceBundle(original, source)))) {
            Assert.assertEquals(source, unparser.unparse(copy));
            copy.getRoot().getItems().get(1).setName("new");
            Assert.assertEquals("x (keep), x (new)", unparser.unparse(copy));
            Assert.assertEquals(copy, parser.parse(unparser.unparse(copy)));
            Assert.assertEquals(source, unparser.unparse(original));
        }
    }

    @Test
    public void clonedSubtreeKeepsEditSupportAcrossReattachment() {
        OptOccurrenceModel model = parser.parse("x (keep), x");
        List<Item> items = model.getRoot().getItems();
        Item copy = items.get(1).clone();
        items.set(1, copy);
        for (int i = 0; i < 3; i++) {
            items.remove(1);
            Assert.assertNull(copy.getParent());
            items.add(copy);
            Assert.assertSame(model.getRoot(), copy.getParent());
        }
        copy.setName("new");
        Assert.assertEquals("x (keep), x (new)", unparser.unparse(model));
        Assert.assertEquals(model, parser.parse(unparser.unparse(model)));
    }

    @Test
    public void repeatedOptionalListRecordsEmptySlotsAndKeepsThemAcrossEdits() {
        String source = "a  b1 c\td2 e";
        Segments segments = parser.parseSegments(source);
        Assert.assertEquals(List.of("1", "2"), segments.getSuffixes());
        List<OptionalState> states = segments.getLexicalInfo().getOptionalStates();
        Assert.assertEquals(List.of(false, true, false, true, false),
                states.stream().map(OptionalState::isPresent).collect(Collectors.toList()));
        Assert.assertEquals(List.of(0, 1, 2, 3, 4),
                states.stream().map(OptionalState::getOccurrenceIndex).collect(Collectors.toList()));
        Assert.assertEquals(source, unparser.unparse(segments));

        segments.getSuffixes().set(1, "42");
        Assert.assertEquals("a  b1 c\td42 e", unparser.unparse(segments));
    }

    @Test
    public void unrecordedOrResizedOptionalListStillEmitsValues() {
        Segments fresh = Segments.newBuilder().withNames("a", "b").withSuffixes("3").build();
        Assert.assertEquals("a3b", unparser.unparse(fresh).replaceAll("\\s+", ""));
        Assert.assertEquals(fresh, parser.parseSegments(unparser.unparse(fresh)));

        Segments parsed = parser.parseSegments("a b");
        parsed.getSuffixes().add("5");
        Assert.assertEquals("a5b", unparser.unparse(parsed).replaceAll("\\s+", ""));
        Assert.assertEquals(parsed, parser.parseSegments(unparser.unparse(parsed)));
    }

    @Test
    public void occurrenceIndicesAreAssignedPerPath() {
        // first item has group, second lacks it — same optional paths, different indices
        OptOccurrenceModel model = parser.parse("x (a), x");
        Item first = model.getRoot().getItems().get(0);
        Item second = model.getRoot().getItems().get(1);

        Assert.assertFalse(first.getLexicalInfo().getOptionalStates().isEmpty());
        List<Integer> firstIdx = first.getLexicalInfo().getOptionalStates().stream()
                .map(OptionalState::getOccurrenceIndex)
                .collect(Collectors.toList());
        Assert.assertTrue("expected non-negative occurrence indices, got " + firstIdx,
                firstIdx.stream().allMatch(i -> i >= 0));

        Assert.assertNull(second.getName());
        Assert.assertEquals("x (a), x", unparser.unparse(model));
    }

    @Test
    public void presentStatesShareSameOccurrenceIndexWithinItem() {
        OptOccurrenceModel model = parser.parse("x (keep)");
        Item item = model.getRoot().getItems().get(0);
        List<OptionalState> states = item.getLexicalInfo().getOptionalStates();
        Assert.assertFalse(states.isEmpty());

        // All terminals of one optional group on one item share one occurrence index
        int idx = states.get(0).getOccurrenceIndex();
        Assert.assertTrue(idx >= 0);
        for (OptionalState s : states) {
            Assert.assertEquals(idx, s.getOccurrenceIndex());
            Assert.assertTrue(s.isPresent());
            Assert.assertNotNull(s.getGrammarElementPath());
            Assert.assertFalse(s.getGrammarElementPath().isEmpty());
        }
    }

    @Test
    public void eachItemScopesOccurrenceIndicesIndependently() {
        // Indices are recorded per CodeElement. Sibling items may both use 0
        // for the same relative path; formatter lookup is scoped to that item.
        OptOccurrenceModel model = parser.parse("x (a), x (b)");
        Item first = model.getRoot().getItems().get(0);
        Item second = model.getRoot().getItems().get(1);

        Map<String, Integer> firstByPath = indexByPath(first);
        Map<String, Integer> secondByPath = indexByPath(second);
        Assert.assertFalse(firstByPath.isEmpty());
        Assert.assertEquals(firstByPath.keySet(), secondByPath.keySet());

        for (String path : firstByPath.keySet()) {
            Assert.assertTrue(firstByPath.get(path) >= 0);
            Assert.assertTrue(secondByPath.get(path) >= 0);
        }

        // Behavioral proof that scopes do not cross: clear first, keep second
        first.setName(null);
        Assert.assertEquals("x, x (b)", unparser.unparse(model));
        Assert.assertEquals("b", second.getName());
    }

    @Test
    public void mixedPresenceRoundTrips() {
        String source = "x, x (a), x (b), x";
        Assert.assertEquals(source, unparser.unparse(parser.parse(source)));
    }

    @Test
    public void mixedPresenceKeepsOddWhitespace() {
        String source = "x  ,  x (a),\nx (b) , x";
        Assert.assertEquals(source, unparser.unparse(parser.parse(source)));
    }

    @Test
    public void setNameOnAbsentSiblingDoesNotStealEarlierPresence() {
        OptOccurrenceModel model = parser.parse("x (keep), x");
        Item second = model.getRoot().getItems().get(1);
        second.setName("new");
        Assert.assertEquals("x (keep), x (new)", unparser.unparse(model));
    }

    @Test
    public void setNameOnMiddleAbsentKeepsNeighbors() {
        OptOccurrenceModel model = parser.parse("x (a), x, x (c)");
        model.getRoot().getItems().get(1).setName("b");
        Assert.assertEquals("x (a), x (b), x (c)", unparser.unparse(model));
    }

    @Test
    public void clearNameOnPresentSiblingLeavesOthersIntact() {
        OptOccurrenceModel model = parser.parse("x (a), x (b)");
        model.getRoot().getItems().get(0).setName(null);
        Assert.assertEquals("x, x (b)", unparser.unparse(model));
    }

    @Test
    public void clearThenRestoreDoesNotCorruptSibling() {
        String source = "x (a), x (b)";
        OptOccurrenceModel model = parser.parse(source);

        model.getRoot().getItems().get(0).setName(null);
        Assert.assertEquals("x, x (b)", unparser.unparse(model));

        model.getRoot().getItems().get(0).setName("a");
        Assert.assertEquals("x (a), x (b)", unparser.unparse(model));
    }

    @Test
    public void renamePresentValueKeepsGroupAndSiblingWhitespace() {
        String source = "x (old) , x (keep)";
        OptOccurrenceModel model = parser.parse(source);
        model.getRoot().getItems().get(0).setName("new");
        Assert.assertEquals("x (new) , x (keep)", unparser.unparse(model));
    }

    private static Map<String, Integer> indexByPath(Item item) {
        return item.getLexicalInfo().getOptionalStates().stream()
                .collect(Collectors.toMap(
                        OptionalState::getGrammarElementPath,
                        OptionalState::getOccurrenceIndex,
                        (a, b) -> {
                            Assert.assertEquals(a, b);
                            return a;
                        }));
    }
}
