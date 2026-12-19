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

import eu.mihosoft.vmftext.tests.arraylang.Array;
import eu.mihosoft.vmftext.tests.arraylang.parser.ArrayLangModelParser;
import eu.mihosoft.vmftext.tests.arraylang.unparser.ArrayLangModelUnparser;
import eu.mihosoft.vmftext.tests.json.JSONModel;
import eu.mihosoft.vmftext.tests.json.parser.JSONModelParser;
import eu.mihosoft.vmftext.tests.json.unparser.JSONModelUnparser;
import eu.mihosoft.vmftext.tests.matchcorrectalt.parser.MatchCorrectAltTestModelParser;
import eu.mihosoft.vmftext.tests.matchcorrectalt.unparser.MatchCorrectAltTestModelUnparser;
import eu.mihosoft.vmftext.tests.skiplex.parser.SkipLexModelParser;
import eu.mihosoft.vmftext.tests.skiplex.unparser.SkipLexModelUnparser;
import org.junit.Test;

import static org.junit.Assert.*;

public class DocumentParsingTest {
    @Test
    public void documentRequiresEofWhileFragmentsAcceptAPrefix() {
        var parser = new JSONModelParser();
        parser.setConsoleOutputDisabled(true);
        var printer = new JSONModelUnparser();
        String input = "[1]\r\n  [2]";
        var error = assertThrows(JSONModelParser.SyntaxErrorException.class, () -> parser.parse(input));
        assertEquals("line 2:2 unexpected trailing input '[' expecting EOF", error.getErrors().get(0));
        JSONModel target = parser.parse("[3]");
        assertThrows(JSONModelParser.SyntaxErrorException.class, () -> parser.parse(target, input));
        assertEquals("[3]", printer.unparse(target));
        assertEquals("[1]", printer.unparse(parser.parseJson(input)));
        assertEquals("[1]", printer.unparse(parser.parseVal(input)));
        parser.setFailOnSyntaxError(false);
        assertEquals("[1]", printer.unparse(parser.parse(input)));
    }

    @Test
    public void fragmentsUseTheSameSyntaxErrorPolicy() {
        var parser = new ArrayLangModelParser();
        parser.setConsoleOutputDisabled(true);
        var printer = new ArrayLangModelUnparser();
        assertThrows(ArrayLangModelParser.SyntaxErrorException.class, () -> parser.parse("(1,2"));
        assertThrows(ArrayLangModelParser.SyntaxErrorException.class, () -> parser.parseArray("(1,2"));
        assertThrows(ArrayLangModelParser.SyntaxErrorException.class, () -> parser.parse(Array.newInstance(), "(1,2"));
        parser.setFailOnSyntaxError(false);
        assertEquals("(1,2)", printer.unparse(parser.parseArray("(1,2")));
        assertEquals("(1,2)", printer.unparse(parser.parse("(1,2")));
    }

    @Test
    public void finalTriviaBelongsToTheDocumentExactlyOnce() {
        String json = "[1]  \r\n";
        assertEquals(json, new JSONModelUnparser().unparse(new JSONModelParser().parse(json)));
        String suffix = " \t/* hidden */  // skipped\r\n ";
        String implicit = "name: abc" + suffix;
        assertEquals(implicit, new MatchCorrectAltTestModelUnparser().unparse(
                new MatchCorrectAltTestModelParser().parse(implicit)));
        for (String explicit : new String[] { "a = 1;" + suffix, suffix }) {
            assertEquals(explicit, new SkipLexModelUnparser().unparse(new SkipLexModelParser().parse(explicit)));
        }
    }

    @Test
    public void matchingPrefixDoesNotValidateADivergentBundle() {
        var parser = new JSONModelParser();
        parser.setFailOnSyntaxError(false);
        var bundle = parser.toSourceBundle(parser.parse("[1]"), "[1] [2]");
        JSONModel restored = parser.restoreFromSourceBundle(bundle);
        assertSame(bundle.getModel(), restored);
        assertNull(restored.getRoot().getLexicalInfo());
    }
}
